package top.bogey.touch_tool.runtime.engine;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.TaskFramesDeviceTest;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.ui.blueprint.undo.PinValueCommand;

import static org.junit.Assert.*;

/** R16 只验证手动入口、控制帧与快照边界，任务仅含本包对象，时钟用受控等待代替。 */
public class EnginePreflightDeviceTest {
    private long handles;
    private boolean enabled;

    @Before public void setup() {
        Bench.require("engine");
        assertTrue(RustCore.capabilities().supports(RustCapabilities.FRAME_PLAN));
        handles = RustCore.activeHandles();
        EngineOptions.configure(EnumSet.allOf(EngineOptions.Feature.class));
        enabled = true;
    }

    @After public void teardown() {
        if (!enabled) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 将实际等待参数作为执行轨迹，不依赖墙钟或系统睡眠。
    private static class Probe extends TaskRunnable {
        final List<Long> waits = new ArrayList<>();
        int callbacks;
        Probe(Task root, ManualStartAction entry) {
            super(root, entry);
            setDebug(false);
        }
        @Override public void sleep(long ms) { waits.add(ms); }

        void play(Task root, String expected, Long... values) {
            root.execute(this, getStartAction(), ok -> {
                assertTrue(ok);
                callbacks++;
            });
            assertEquals(1, callbacks);
            assertEquals(getExecutionFallback(), expected, getExecutionPath());
            assertEquals(Arrays.asList(values), waits);
        }
    }

    // 记录实际入口及等待参数，不输出任务正文。
    private static void verify(JSONArray events, String phase, Task root, ManualStartAction entry,
                               String path, Long... expected) throws Exception {
        var before = EngineDiagnostics.snapshot();
        Probe run = new Probe(root, entry);
        run.play(root, path, expected);
        var after = EngineDiagnostics.snapshot();
        events.put(new JSONObject().put("phase", phase).put("path", run.getExecutionPath())
                .put("expected", new JSONArray(expected)).put("actual", new JSONArray(run.waits))
                .put("hits", after.planHits() - before.planHits()).put("compiles", after.compiles() - before.compiles())
                .put("cachedBytes", after.cachedBytes()).put("leasedBytes", EngineOptions.leasedBytes()));
    }

    // A6 必须已开始执行旧计划，编辑和撤销发生在第一次等待期间。
    @Test public void editUndoWhileRunning() throws Exception {
        Task root = TaskFramesDeviceTest.frameProbe();
        var start = (ManualStartAction) root.getActions().get(0);
        var first = (DelayAction) root.getActions().get(2);
        first.getDelay().setValue(new PinValueArea(1, 1));
        var last = new DelayAction();
        var second = new ManualStartAction();
        var alternate = new DelayAction();
        last.getDelay().setValue(new PinValueArea(2, 2));
        alternate.getDelay().setValue(new PinValueArea(8, 8));
        root.addAction(last);
        root.addAction(second);
        root.addAction(alternate);
        first.getOutPin().mutualAddLink(root, last.getInPin());
        second.getExecutePin().mutualAddLink(root, alternate.getInPin());
        var parked = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        Probe old = new Probe(root, start) {
            @Override public void sleep(long millis) {
                super.sleep(millis);
                if (waits.size() == 1) {
                    parked.countDown();
                    try {
                        assertTrue(resume.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                }
            }
        };
        var before = EngineDiagnostics.snapshot();
        var history = new BlueprintUndoManager();
        JSONArray events = new JSONArray();
        var worker = Executors.newSingleThreadExecutor();
        String path = "RUST_FRAMES";
        long weight;
        try {
            var complete = worker.submit(() -> old.play(root, path, 1L, 2L));
            try {
                assertTrue(parked.await(5, TimeUnit.SECONDS));
                assertEquals(1, EngineDiagnostics.snapshot().activeRuns());
                weight = EngineDiagnostics.snapshot().cachedBytes();
                assertTrue(weight > 0);
                verify(events, "unchanged", root, start, path, 1L, 2L);
                last.getDelay().setValue(new PinValueArea(5, 5));
                history.record(new PinValueCommand(root, last.getDelay(), new PinValueArea(2, 2), new PinValueArea(5, 5)));
                verify(events, "edit", root, start, path, 1L, 5L);
                assertEquals(weight, EngineOptions.leasedBytes());
                assertTrue(history.undo());
                verify(events, "undo", root, start, path, 1L, 2L);
                assertTrue(history.redo());
                verify(events, "redo", root, start, path, 1L, 5L);
                verify(events, "secondEntry", root, second, path, 8L);
                verify(events, "sameEntry", root, second, path, 8L);
                EngineOptions.trim();
                assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
                assertEquals(weight, EngineOptions.leasedBytes());
                verify(events, "afterTrim", root, start, path, 1L, 5L);
                EngineOptions.configure(false);
                verify(events, "disabled", root, start, "JAVA", 1L, 5L);
                assertEquals(weight, EngineOptions.leasedBytes());
            } finally {
                resume.countDown();
            }
            complete.get(5, TimeUnit.SECONDS);
        } finally {
            worker.shutdownNow();
            assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
        }
        var after = EngineDiagnostics.snapshot();
        assertEquals(before.compiles() + 6, after.compiles());
        assertEquals(before.planHits() + 2, after.planHits());
        assertEquals(before.fallbacks(), after.fallbacks());
        assertEquals(0, after.activeRuns());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
        Bench.emit(new JSONObject().put("kind", "r16A6").put("events", events)
                .put("oldPath", old.getExecutionPath()).put("oldExpected", new JSONArray(new long[]{1, 2}))
                .put("oldActual", new JSONArray(old.waits)).put("oldCallbacks", old.callbacks)
                .put("oldBytes", weight).put("leasedAfter", EngineOptions.leasedBytes())
                .put("handlesBefore", handles).put("handlesAfter", RustCore.activeHandles()));
    }

    // 只打开会话。拒绝时从未调用业务启动回调，原有缓存与句柄保持不变。
    private static void rejected(JSONArray cases, String name, Task root, ManualStartAction request,
                                 ManualStartAction entry, String reason) throws Exception {
        Probe run = new Probe(root, request);
        var before = EngineDiagnostics.snapshot();
        long active = RustCore.activeHandles();
        try (var session = EngineSession.open(root, run, entry)) {
            assertEquals("JAVA_FALLBACK", run.getExecutionPath());
            assertTrue(run.getExecutionFallback(), run.getExecutionFallback().contains(reason));
            assertFalse(session.execute(ok -> fail("预检拒绝后不能调用业务")));
        }
        var after = EngineDiagnostics.snapshot();
        assertEquals(before.planHits(), after.planHits());
        assertEquals(before.compiles(), after.compiles());
        assertEquals(before.cachedBytes(), after.cachedBytes());
        assertEquals(before.activeRuns(), after.activeRuns());
        assertEquals(before.fallbacks() + 1, after.fallbacks());
        assertEquals(active, RustCore.activeHandles());
        cases.put(new JSONObject().put("case", name).put("expected", reason)
                .put("path", run.getExecutionPath()).put("reason", run.getExecutionFallback())
                .put("callbacks", run.callbacks).put("handles", active));
    }

    // 同一任务在缓存开关两侧均须拒绝错误入口与断裂连接，不能被之前的完整计划掩盖。
    @Test public void rejectBeforeBusiness() throws Exception {
        JSONArray cases = new JSONArray();
        for (boolean cache : new boolean[]{true, false}) {
            if (!cache) EngineOptions.configure(true);
            Task frames = TaskFramesDeviceTest.frameProbe();
            var first = (ManualStartAction) frames.getActions().get(0);
            new Probe(frames, first).play(frames, "RUST_FRAMES", 0L);
            var unknown = new ManualStartAction();
            rejected(cases, "missingEntry/" + cache, frames, unknown, unknown, "手动入口无效");
            rejected(cases, "otherEntry/" + cache, frames, unknown, first, "手动入口无效");
            var tail = (DelayAction) frames.getActions().get(2);
            var output = tail.getOutPin();
            output.getLinks().put("missing", tail.getId());
            rejected(cases, "danglingFrame/" + cache, frames, first, first, "pin=" + output.getId());
            output.getLinks().clear();
            output.getLinks().put(first.getExecutePin().getId(), first.getId());
            rejected(cases, "wrongDirection/" + cache, frames, first, first, "pin=" + output.getId());
            output.getLinks().clear();
            new Probe(frames, first).play(frames, "RUST_FRAMES", 0L);
            Task next = frames;
            for (int i = 0; i < 64; i++) {
                Task child = new Task();
                next.addTask(child);
                next = child;
            }
            rejected(cases, "depth65/" + cache, frames, first, first, "子任务层级过深");
        }
        Task chain = Bench.chain(2, false);
        var entry = (ManualStartAction) chain.getActions().get(0);
        var tail = (DelayAction) chain.getActions().get(2);
        tail.getOutPin().getLinks().put("missing", tail.getId());
        rejected(cases, "danglingChain", chain, entry, entry, "pin=" + tail.getOutPin().getId());
        tail.getOutPin().getLinks().clear();
        var unsupported = new NumberAddAction();
        chain.addAction(unsupported);
        rejected(cases, "unsupportedAction", chain, entry, entry, unsupported.getId());
        Bench.emit(new JSONObject().put("kind", "r16Preflight").put("cases", cases));
    }

    // 即使 TTD1 完全相同，入口、帧表、执行语义、协议版本及原生能力仍逐项参与比较。
    @Test public void exactVersionKey() throws Exception {
        var payload = TaskSnapshot.capture(Bench.chain(1, false)).program();
        var caps = RustCore.capabilities();
        var version = new EngineOptions.Version(payload, "A", new long[]{0, 0, 1, -1}, 0);
        long[] table = {0, 0, 1, -1};
        assertTrue(version.same(new EngineOptions.Version(payload, "A", table, 0)));
        assertFalse(version.same(new EngineOptions.Version(payload, "B", table, 0)));
        assertFalse(version.same(new EngineOptions.Version(payload, "A", table, -1)));
        assertFalse(version.same(new EngineOptions.Version(payload, "A", new long[]{0, 0, 1, 0}, 0)));
        assertFalse(version.same(new EngineOptions.Version(payload, "A", table, 0, version.semantics() + 1, caps)));
        assertFalse(version.same(new EngineOptions.Version(payload, "A", table, 0, version.semantics(),
                new RustCapabilities(caps.version() + 1, caps.features()))));
        assertFalse(version.same(new EngineOptions.Version(payload, "A", table, 0, version.semantics(),
                new RustCapabilities(caps.version(), caps.features() ^ RustCapabilities.FRAME_PLAN))));
    }
}
