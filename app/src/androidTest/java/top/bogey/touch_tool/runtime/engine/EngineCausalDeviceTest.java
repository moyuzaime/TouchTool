package top.bogey.touch_tool.runtime.engine;

import android.os.Looper;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.log.LogSaveListener;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.DetailBranchService;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.ExecutionTrace;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 固定图按动作槽位、分支内序号及因果边比较。观测只装入隔离测试 APK。 */
public final class EngineCausalDeviceTest {
    private boolean active, javaLog, rustLog;
    private long handles;
    private LogSaver saver;
    private String key;

    @Before public void setup() {
        Bench.require("causal");
        saver = LogSaver.getInstance();
        javaLog = LogSaver.FAST_DETAIL_LOG;
        rustLog = LogSaver.FAST_RUST_DETAIL_LOG;
        EngineOptions.configure(false);
        handles = RustCore.activeHandles();
        active = true;
    }

    @After public void cleanup() {
        if (!active) return;
        if (key != null) saver.clearLog(key);
        saver.configureFastDetail(javaLog, rustLog);
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 仅把已知样本中的动作和变量映射为槽号，诊断中不输出实际标识或任务内容。
    private static final class Trace extends TaskRunnable {
        ExecutionTrace capture;
        final JSONObject evidence = new JSONObject();
        final List<String> events = new ArrayList<>();
        final List<String> writes = new ArrayList<>();
        final Map<String, Integer> slots = new HashMap<>();
        final StartAction start;
        final Task source;
        final int lane;
        final Race race;
        private SetVariableAction pending;

        Trace(Task task, StartAction start, boolean debug, Race race, int lane) {
            super(task, start);
            this.start = start;
            this.source = task;
            this.lane = lane;
            this.race = race;
            for (Action action : task.getActions()) slots.put(action.getId(), slots.size());
            setDebug(debug);
        }

        // 每个分支只由它的任务线程记序号，互不相关的兄弟分支不共享计数器。
        void event(String kind, int slot) {
            events.add((events.size() + 1) + "/" + getProgress() + "/" + kind + "/" + slot);
        }

        // 不注册会改变计算路径选择的调试监听器，直接观察进度与真实求值入口。
        @Override public void addExecuteProgress(Action action) {
            commitPrevious();
            super.addExecuteProgress(action);
            event("step", slots.get(action.getId()));
            if (action instanceof SetVariableAction set) pending = set;
        }

        @Override public void addCalculateProgress(Action action) {
            super.addCalculateProgress(action);
            event("eval", slots.get(action.getId()));
        }

        // 在下一步或结束边界核对此次可见赋值，独立比较主线程收到的每一条通知。
        void commitPrevious() {
            if (pending == null) return;
            String id = pending.getVarId();
            int variable = source.getVariables().get(0).getId().equals(id) ? 0 : 1;
            assertEquals(source.getVariables().get(variable).getId(), id);
            writes.add(variable + "=" + getTask().getVariable(id).getSaveValue());
            event("write", variable);
            pending = null;
        }

        @Override public void addDebugLog(Action action, int operation) {
            super.addDebugLog(action, operation);
            if (!isDebug() || action instanceof InnerStartAction) return;
            event(switch (operation) {
                case 1 -> "enter";
                case 0 -> "value";
                case -1 -> "exit";
                default -> throw new AssertionError(operation);
            }, slots.get(action.getId()));
            if (operation != -1 || race == null) return;
            if (lane != 0) race.exits.add(lane);
            if (action instanceof ParallelExecuteAction) {
                assertEquals(2, race.exits.size());
                event("join", 2);
            }
        }

        // 等待请求和返回均来自真实动作。用门闩反转独立分支返回顺序。
        @Override public void sleep(long ms) {
            event("wait", Math.toIntExact(ms));
            if (lane != 0) race.arrive(lane);
            super.sleep(ms);
            event("reply", Math.toIntExact(ms));
        }

        @Override public void run() {
            try {
                super.run();
            } finally {
                if (lane != 0 && lane == race.first) race.firstDone.countDown();
            }
        }

        // 根任务与原有回放共用 task.execute，异常必须原样传播到测试线程。
        void execute() {
            source.execute(this, start, ok -> {
                assertTrue(ok);
                assertEquals(0, getProgress());
                event("start", 0);
            });
            commitPrevious();
            assertFalse(isStopped());
            assertFalse(isCurrentInterrupt());
        }
    }

    private Trace root(Task task, boolean candidate, boolean debug, Race race) {
        EngineOptions.configure(candidate);
        saver.configureFastDetail(false, candidate);
        key = task.getId();
        saver.clearLog(key);
        Trace run = new Trace(task, (ManualStartAction) task.getActions().get(0), debug, race, 0);
        run.capture = run.enableExecutionTrace(512);
        return run;
    }

    // 可执行路径与结果都要一致，候选路径回退到 Java 时禁止把结果算为原生通过。
    private static void compare(String name, String expected, Trace baseline, Trace run) throws Exception {
        assertEquals(run.getExecutionFallback(), baseline == null ? "JAVA" : expected, run.getExecutionPath());
        if (baseline != null) {
            assertEquals(baseline.events, run.events);
            assertEquals(baseline.writes, run.writes);
            assertEquals(baseline.getProgress(), run.getProgress());
        }
        if (run.capture != null) {
            assertEquals(0, run.capture.dropped());
            var events = run.capture.snapshot();
            Map<Long, List<String>> branches = new HashMap<>();
            Map<ExecutionTrace.Node, String> nodes = new HashMap<>();
            long root = events.get(0).root();
            for (var e : events) {
                assertEquals(root, e.root());
                var lane = branches.computeIfAbsent(e.position().branch(), k -> new ArrayList<>());
                assertEquals(lane.size() + 1, e.position().sequence());
                if (e.parent() != null) assertTrue(nodes.containsKey(e.parent()));
                if (e.kind() == ExecutionTrace.Kind.ENTER) {
                    nodes.put(e.position(), e.action());
                    if (lane.isEmpty() && e.position().branch() != root) {
                        assertEquals(root, e.parent().branch());
                        assertTrue(run.source.getAction(nodes.get(e.parent())) instanceof ParallelExecuteAction);
                    }
                }
                assertNotEquals(ExecutionTrace.Kind.ABORT, e.kind());
                if (e.kind() == ExecutionTrace.Kind.EXIT) assertEquals(e.action(), nodes.remove(e.parent()));
                lane.add(e.kind() + "/" + run.slots.get(e.action()) + "/"
                        + (e.parent() == null ? "-" : e.parent().sequence()));
            }
            assertTrue(nodes.toString(), nodes.isEmpty());
            assertEquals(run.race == null ? 1 : 3, branches.size());
            var normalized = new ArrayList<String>();
            for (var lane : branches.values()) normalized.add(lane.toString());
            java.util.Collections.sort(normalized);
            run.evidence.put("runtime", new JSONArray(normalized));
            if (baseline != null) assertEquals(baseline.evidence.getString("runtime"),
                    run.evidence.getString("runtime"));
        }
        Bench.emit(new JSONObject().put("kind", "causal").put("case", name).put("lane", run.lane)
                .put("path", run.getExecutionPath()).put("progress", run.getProgress())
                .put("events", new JSONArray(run.events)).put("writes", new JSONArray(run.writes))
                .put("evidence", run.evidence));
    }

    // 只在独立测试进程的本轮回放期间观察主队列，按对象身份识别相同值的重复投递。
    @Test public void computeAndNotifications() throws Exception {
        Task task = EngineReplayDeviceTest.reload(EngineComputeDeviceTest.program(1, 3, 1, new NumberAddAction()));
        var inst = InstrumentationRegistry.getInstrumentation();
        var summary = TaskInfoSummary.getInstance();
        var previous = new AtomicReference<TaskInfoSummary.VariableChangeInfo>();
        Trace baseline = null;
        for (boolean candidate : new boolean[]{false, true}) {
            Trace run = root(task, candidate, false, null);
            List<String> received = new ArrayList<>();
            inst.runOnMainSync(() -> {
                previous.set(summary.getVariableChangeInfo());
                Looper.getMainLooper().setMessageLogging(ignored -> {
                    var now = summary.getVariableChangeInfo();
                    if (now == null || previous.getAndSet(now) == now) return;
                    for (int i = 0; i < task.getVariables().size(); i++) {
                        if (task.getVariables().get(i).getId().equals(now.varId())) received.add(i + "=" + now.value());
                    }
                });
            });
            try {
                run.execute();
            } finally {
                // 同一主队列的尾部屏障，前面已经发出的消息必须全部分发完。
                inst.runOnMainSync(() -> Looper.getMainLooper().setMessageLogging(null));
            }
            assertEquals(7, run.getProgress());
            assertEquals(List.of("0=1", "1=4", "0=2", "1=6", "0=3", "1=9"), run.writes);
            assertEquals(run.writes, received);
            assertEquals(6, run.capture.snapshot().stream()
                    .filter(e -> e.kind() == ExecutionTrace.Kind.WRITE).count());
            run.evidence.put("received", new JSONArray(received));
            compare("compute", "RUST_COMPUTE", baseline, run);
            baseline = run;
        }
    }

    // 在第二步的真实监听回调中暂停，读取已完成的第一步及恢复后全部日志。
    private void step(Task task, boolean failObserver) throws Exception {
        Trace baseline = null;
        for (boolean candidate : new boolean[]{false, true}) {
            Trace run = root(task, candidate, true, null);
            var paused = new CountDownLatch(1);
            List<Boolean> changes = new CopyOnWriteArrayList<>();
            List<Integer> steps = new ArrayList<>();
            run.addListener(new ITaskListener() {
                @Override public void onExecute(TaskRunnable current, Action action, int progress) {
                    steps.add(progress);
                    if (progress == 2) {
                        current.forcePause();
                        paused.countDown();
                    }
                }
                @Override public void onPauseChanged(TaskRunnable current, boolean stopped) {
                    changes.add(stopped);
                }
            });
            LogSave save = saver.getLogSave(key);
            var delivered = new AtomicInteger();
            var rejected = new AtomicInteger();
            LogSaveListener healthy = current -> { if (current == save) delivered.incrementAndGet(); };
            LogSaveListener broken = current -> {
                if (current == save && failObserver) {
                    rejected.incrementAndGet();
                    throw new IllegalStateException("fixture");
                }
            };
            saver.addListener(healthy);
            saver.addListener(broken);
            var result = new FutureTask<Void>(run::execute, null);
            Thread worker = new Thread(result, "r16-debug");
            try {
                worker.start();
                assertTrue(paused.await(5, TimeUnit.SECONDS));
                assertTrue(run.isForcePaused());
                assertEquals(2, run.getProgress());
                assertEquals(2, save.getLogCount());
                assertEquals(4, delivered.get());
                checkDelay(save, "2", (DelayAction) task.getActions().get(1));
                run.forceResume();
                result.get(5, TimeUnit.SECONDS);
            } finally {
                if (!result.isDone()) {
                    run.stop();
                    run.forceResume();
                    worker.interrupt();
                }
                worker.join(5000);
                saver.removeListener(healthy);
                saver.removeListener(broken);
                assertFalse(worker.isAlive());
            }
            assertEquals(List.of(true, false), changes);
            assertEquals(List.of(1, 2, 3), steps);
            assertEquals(8, delivered.get());
            assertEquals(failObserver ? 8 : 0, rejected.get());
            assertEquals(4, save.getLogCount());
            for (int i = 1; i <= 3; i++) checkDelay(save, Integer.toString(i + 1), (DelayAction) task.getActions().get(i));
            assertDrained(save);
            run.evidence.put("pauses", new JSONArray(changes)).put("steps", new JSONArray(steps))
                    .put("delivered", delivered.get()).put("rejected", rejected.get())
                    .put("roots", save.getLogCount()).put("lost", save.detailStats()[7]);
            compare(failObserver ? "observer" : "debug", "RUST_VM", baseline, run);
            baseline = run;
        }
    }

    private static void checkDelay(LogSave save, String uid, DelayAction action) {
        var snapshot = (ActionLog) save.getLog(uid).getLogObject();
        assertEquals(action.getId(), snapshot.getActionId());
        var value = (PinValueArea) snapshot.getValues().get(action.getDelay().getId());
        assertEquals(action.getDelay().getValue(PinValueArea.class).packedEndpoints(), value.packedEndpoints());
    }

    private static void assertDrained(LogSave save) {
        assertTrue(save.livePath().isEmpty());
        assertEquals(0, save.detailStats()[0]);
        assertEquals(0, save.detailStats()[1]);
        assertEquals(0, save.detailStats()[7]);
    }

    @Test public void debugAndObserverFailure() throws Exception {
        Task task = EngineReplayDeviceTest.reload(Bench.chain(3, false));
        step(task, false);
        step(task, true);
    }

    // 两支都必须先发出请求。Java 固定第一支先完成，候选固定第二支先完成。
    private static final class Race {
        final int first;
        final CountDownLatch ready = new CountDownLatch(2), firstDone = new CountDownLatch(1);
        final List<Integer> exits = new CopyOnWriteArrayList<>();

        Race(int first) { this.first = first; }

        void arrive(int lane) {
            ready.countDown();
            try {
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                if (lane != first) assertTrue(firstDone.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new AssertionError(failure);
            }
        }
    }

    // 复用分支宿主和原生产日志挂载点，按提交顺序关联子节点及各自的动作。
    @Test public void oppositeSiblingCompletion() throws Exception {
        Task source = Bench.chain(0, false);
        var parallel = new ParallelExecuteAction();
        source.addAction(parallel);
        ((ManualStartAction) source.getActions().get(0)).getExecutePin().mutualAddLink(source, parallel.getInPin());
        parallel.getPins().get(2).setValue(new PinInteger(2));
        parallel.getPins().get(3).setValue(new PinInteger(15000));
        int ms = 0;
        for (Pin output : parallel.getDynamicPins()) link(source, output, ++ms);
        link(source, parallel.getPins().get(parallel.getPins().size() - 1), 3);
        Task task = EngineReplayDeviceTest.reload(source);
        var app = MainApplication.getInstance();
        assertNull(app.getService());
        List<Trace> baseline = null;
        for (boolean candidate : new boolean[]{false, true}) {
            var race = new Race(candidate ? 2 : 1);
            Trace run = root(task, candidate, true, race);
            var lanes = new ArrayList<Trace>();
            lanes.add(run);
            var host = new AtomicReference<DetailBranchService>();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> host.set(new DetailBranchService((copy, start) -> {
                int lane = lanes.size();
                run.event("fork", lane);
                var child = new Trace(copy, start, true, race, lane);
                lanes.add(child);
                return child;
            })));
            try (var service = host.get()) {
                app.setService(service);
                run.execute();
            } finally {
                app.setService(null);
            }
            assertEquals(3, lanes.size());
            assertEquals(List.of(race.first, 3 - race.first), race.exits);
            assertEquals(2, run.getProgress());
            var pins = run.getTask().getAction(parallel.getId()).getPins();
            assertTrue(pins.get(pins.size() - 2).getValue(PinBoolean.class).getValue());
            LogSave save = saver.getLogSave(key);
            assertDrained(save);
            assertEquals(3, save.getLogCount());
            var children = save.getLog("2").childrenFrom(0);
            assertEquals(2, children.size());
            for (int i = 0; i < 2; i++) {
                var rows = save.getLog(children.get(i)).childrenFrom(0);
                assertEquals(1, rows.size());
                assertEquals(1, lanes.get(i + 1).getProgress());
                checkDelay(save, rows.get(0), (DelayAction) task.getActions().get(i + 2));
            }
            checkDelay(save, "3", (DelayAction) task.getActions().get(4));
            run.evidence.put("exits", new JSONArray(race.exits)).put("branches", children.size())
                    .put("roots", save.getLogCount()).put("lost", save.detailStats()[7]);
            for (Trace lane : lanes) compare("parallel", "RUST_FRAMES",
                    baseline == null ? null : baseline.get(lane.lane), lane);
            baseline = lanes;
        }
    }

    // 固定延时区分三个出口，即使卡片类型相同也能发现错分支。
    private static void link(Task task, Pin out, int ms) {
        var delay = new DelayAction();
        delay.getDelay().setValue(new PinValueArea(ms, ms));
        task.addAction(delay);
        out.mutualAddLink(task, delay.getInPin());
    }
}
