package top.bogey.touch_tool.bean.save.log;

import static org.junit.Assert.*;

import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.CyclicBarrier;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineOptions;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.GsonUtil;

/** 使用同一时间戳和同一对象校验新旧完整 JSON，以及正在运行时切换路径的收尾。 */
public final class DetailLogDeviceTest {
    @Test public void jsonRoundTripAndRawBounds() {
        Task task = new Task();
        DelayAction action = new DelayAction();
        action.setDescription("测试\"\\\n\t\u0000\u2028😀");
        PinValueArea range = new PinValueArea(99, -17);
        action.getDelay().setValue(range);
        action.addPin(new Pin(new PinInteger(Integer.MIN_VALUE), 0));
        task.addAction(action);
        LogInfo row = new LogInfo(new ActionLog(89, task, action, true), true);
        row.setUid("5");
        new LogInfo(new NormalLog("子记录")).attachTo(row);
        checkJson(row);
        assertEquals(99, range.rawMin());
        assertEquals(-17, range.rawMax());
        checkJson(new LogInfo(new ActionLog(1, task, new ManualStartAction(), true)));
        checkJson(new LogInfo(new NormalLog("ordinary")));
    }

    private static void checkJson(LogInfo row) {
        String json = DetailCodec.record(row, DetailCodec.freeze(row));
        assertEquals(JsonParser.parseString(GsonUtil.toJson(row)), JsonParser.parseString(json));
        LogInfo read = GsonUtil.getAsObject(json, LogInfo.class, null);
        assertNotNull(read);
        assertEquals(row.getUid(), read.getUid());
        assertEquals(row.getChildrenFlags(), read.getChildrenFlags());
        assertEquals(row.getLog(), read.getLog());
    }

    // 长时间等待中的旧节点不能在清空后覆盖相同根编号的新节点。
    @Test public void clearWhilePendingAndSwitch() {
        var saver = LogSaver.getInstance();
        boolean java = LogSaver.FAST_DETAIL_LOG, rust = LogSaver.FAST_RUST_DETAIL_LOG;
        Task task = new Task();
        String key = task.getId();
        var save = saver.getLogSave(key);
        var delay = new DelayAction();
        task.addAction(delay);
        try {
            saver.configureFastDetail(true, false);
            var run = new TaskRunnable(task, new ManualStartAction());
            run.setDebug(true);
            run.addDebugLog(delay, 1);
            assertTrue(save.isRunning("1"));
            assertEquals(1, save.getLogCount());
            run.addLog("child");
            assertEquals(1, save.getLog("1").getChildrenFlags().size());
            saver.configureFastDetail(false, false);
            delay.getDelay().setValue(new PinValueArea(7, 9));
            run.addDebugLog(delay, -1);
            var log = (ActionLog) save.getLog("1").getLogObject();
            assertEquals(7, ((PinValueArea) log.getValues().get(delay.getDelay().getId())).getMin());
            assertEquals(1, save.getLog("1").getChildrenFlags().size());
            saver.clearLog(key);
            saver.configureFastDetail(true, true);
            run.addDebugLog(delay, 1);
            saver.clearLog(key);
            var next = new LogInfo(new NormalLog("new"), true);
            saver.append(key, next, null, true);
            run.addDebugLog(delay, -1);
            assertTrue(save.isRunning("1"));
            assertEquals("new", save.getLog("1").getLog());
            saver.finish(key, next);
            assertTrue(save.livePath().isEmpty());
            assertEquals(0, save.detailStats()[7]);
        } finally {
            saver.configureFastDetail(java, rust);
            saver.clearLog(key);
        }
    }

    // 父卡结束后异步分支的增量子节点仍可查询，不改写已收尾的父卡。
    @Test public void lateBranch() {
        var saver = LogSaver.getInstance();
        Task task = new Task();
        String key = task.getId();
        var save = saver.getLogSave(key);
        try {
            var parent = new LogInfo(new NormalLog("parent"), true);
            var branch = new LogInfo(new NormalLog("branch"), true);
            saver.append(key, parent, null, true);
            saver.append(key, branch, parent, true);
            saver.finish(key, parent);
            assertEquals(Boolean.FALSE, save.livePath().get("1"));
            for (int i = 0; i < 500; i++) {
                saver.append(key, new LogInfo(new NormalLog("child-" + i), true), branch, false);
            }
            assertEquals(500, save.runningChildren(branch.getUid(), 0).size());
            saver.finish(key, branch);
            assertTrue(save.livePath().isEmpty());
            assertEquals(1, save.getLog("1").childrenFrom(0).size());
            var ids = save.getLog(branch.getUid()).childrenFrom(0);
            assertEquals(500, ids.size());
            for (int i = 0; i < 500; i++) assertEquals("child-" + i, save.getLog(ids.get(i)).getLog());
        } finally {
            saver.clearLog(key);
        }
    }

    // 实际进入长等待后观察两种引擎的暂停与停止，日志必须先于等待可读。
    @Test public void duringWaitAndPause() throws Exception {
        Bench.require("detailWait");
        Bench.foreground(true);
        LogSaver saver = LogSaver.getInstance();
        try {
            for (boolean rust : new boolean[]{false, true}) {
                EngineOptions.configure(rust);
                for (boolean fast : new boolean[]{false, true}) {
                    saver.configureFastDetail(!rust && fast, rust && fast);
                    checkWait(saver, rust);
                }
            }
        } finally {
            saver.configureFastDetail(false, false);
            EngineOptions.configure(false);
        }
    }

    private static void checkWait(LogSaver saver, boolean rust) throws Exception {
        Task task = Bench.chain(3, false);
        DelayAction action = (DelayAction) task.getActions().get(2);
        action.getDelay().setValue(new PinValueArea(30000, 30000));
        CountDownLatch waiting = new CountDownLatch(1);
        TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getActions().get(0)) {
            @Override public void sleep(long ms) {
                if (ms == 30000) waiting.countDown();
                super.sleep(ms);
            }
        };
        run.setDebug(true);
        Thread worker = new Thread(run);
        worker.start();
        try {
            assertTrue(waiting.await(5, TimeUnit.SECONDS));
            assertEquals(rust ? "RUST_VM" : "JAVA", run.getExecutionPath());
            LogSave save = saver.getLogSave(task.getId());
            for (int i = 0; i < 2; i++) {
                if (i == 1) run.forcePause();
                var path = save.livePath();
                assertFalse(path.isEmpty());
                boolean found = false;
                for (String key : path.keySet()) {
                    var node = save.getLog(key);
                    assertNotNull(node);
                    if (node.getLogObject() instanceof ActionLog item && item.getActionId().equals(action.getId())) {
                        assertTrue(save.isRunning(key));
                        assertTrue(path.get(key));
                        found = true;
                    }
                }
                assertTrue(found);
            }
            assertTrue(run.isForcePaused());
            run.forceResume();
            run.stop();
            worker.join(3000);
            assertFalse(worker.isAlive());
            assertTrue(save.livePath().isEmpty());
            assertEquals(2, run.getProgress());
            assertEquals(0, save.detailStats()[7]);
        } finally {
            run.stop();
            worker.interrupt();
            worker.join(3000);
            saver.clearLog(task.getId());
        }
    }

    // 同一隔离包使用两个独立 instrumentation 进程，读取端不共享任何 Java 对象。
    @Test public void acrossProcesses() throws Exception {
        Bench.require("detailDisk");
        String nonce = Bench.args.getString("token", "");
        assertTrue(nonce.matches("[0-9a-f]{32}"));
        String key = "detail-test-" + nonce;
        LogSaver saver = LogSaver.getInstance();
        LogSave save = saver.getLogSave(key);
        int pid = android.os.Process.myPid();
        if ("write".equals(Bench.args.getString("phase"))) {
            assertEquals(0, save.getLogCount());
            Task task = new Task();
            DelayAction delay = new DelayAction();
            task.addAction(delay);
            for (int i = 1; i <= 100; i++) {
                delay.getDelay().setValue(new PinValueArea(0, 0));
                ActionLog log = new ActionLog(i, task, delay, true);
                LogInfo parent = new LogInfo(log, true);
                saver.append(key, parent, null, true);
                saver.append(key, new LogInfo(new NormalLog(pid + "/" + i), true), parent, false);
                delay.getDelay().setValue(new PinValueArea(i, i + 1));
                log.finishValues(task, delay);
                saver.finish(key, parent);
            }
            assertEquals(100, save.getLogCount());
            assertEquals(0, save.detailStats()[0]);
            assertEquals(0, save.detailStats()[6]);
            return;
        }
        assertEquals("read", Bench.args.getString("phase"));
        assertEquals(100, save.getLogCount());
        assertTrue(save.livePath().isEmpty());
        java.util.Set<String> unique = new java.util.HashSet<>();
        for (int i = 1; i <= 100; i++) {
            String id = Integer.toString(i);
            LogInfo entry = save.getLog(id);
            assertEquals(id, entry.getUid());
            var log = (ActionLog) entry.getLogObject();
            assertEquals(i, log.getIndex());
            assertTrue(log.getValues().values().stream().anyMatch(value ->
                    value instanceof PinValueArea area && area.rawMin() == log.getIndex()
                            && area.rawMax() == log.getIndex() + 1));
            var children = entry.childrenFrom(0);
            assertEquals(1, children.size());
            assertTrue(unique.add(children.get(0)));
            String[] payload = save.getLog(children.get(0)).getLog().split("/");
            assertNotEquals(pid, Integer.parseInt(payload[0]));
            assertEquals(id, payload[1]);
        }
        saver.clearLog(key);
    }

    // 两个独立运行副本共享根日志，字典内容按入栈与结束点冻结。
    @Test public void concurrentMapSnapshots() throws Exception {
        Bench.require("detailWait");
        LogSaver saver = LogSaver.getInstance();
        Task source = new Task();
        source.addAction(new DelayAction());
        Task first = source.copy(), second = source.copy();
        assertEquals(source.getId(), first.getId());
        assertEquals(source.getId(), second.getId());
        var save = saver.getLogSave(source.getId());
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (boolean fast : new boolean[]{false, true}) {
                saver.clearLog(source.getId());
                saver.configureFastDetail(fast, fast);
                var fence = new CyclicBarrier(3);
                var a = pool.submit(() -> writeMap(first, 11, false, fence));
                var b = pool.submit(() -> writeMap(second, 22, true, fence));
                fence.await(5, TimeUnit.SECONDS);
                assertEquals(2, save.livePath().size());
                checkMap(save, 11, 22);
                fence.await(5, TimeUnit.SECONDS);
                a.get(5, TimeUnit.SECONDS);
                b.get(5, TimeUnit.SECONDS);
                assertTrue(save.livePath().isEmpty());
                checkMap(save, 12, 23);
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
            saver.clearLog(source.getId());
            saver.configureFastDetail(false, false);
        }
    }

    private static Void writeMap(Task task, int value, boolean rustSource, CyclicBarrier fence) throws Exception {
        var action = (DelayAction) task.getActions().get(0);
        var map = new PinMap(new PinInteger(), new PinInteger());
        var number = new PinInteger(value);
        map.put(new PinInteger(0), number);
        Pin pin = new Pin(map, 0);
        action.addPin(pin);
        var run = new TaskRunnable(task, new ManualStartAction());
        run.setRustLogSource(rustSource);
        run.setDebug(true);
        run.addDebugLog(action, 1);
        number.setValue(value + 1);
        fence.await(5, TimeUnit.SECONDS);
        fence.await(5, TimeUnit.SECONDS);
        run.addDebugLog(action, -1);
        number.setValue(-1);
        action.getPins().remove(pin);
        return null;
    }

    private static void checkMap(LogSave save, int a, int b) {
        assertEquals(2, save.getLogCount());
        var values = new java.util.HashSet<Integer>();
        for (String key : new String[]{"1", "2"}) {
            var log = (ActionLog) save.getLog(key).getLogObject();
            for (var value : log.getValues().values()) {
                if (value instanceof PinMap map) values.add(((PinInteger) map.get(new PinInteger(0))).intValue());
            }
        }
        assertEquals(java.util.Set.of(a, b), values);
    }
}
