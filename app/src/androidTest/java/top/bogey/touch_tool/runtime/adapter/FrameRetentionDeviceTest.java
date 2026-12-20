package top.bogey.touch_tool.runtime.adapter;

import android.os.SystemClock;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.ref.WeakReference;
import java.util.EnumSet;

import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.engine.EngineSession;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 仅限单独启动的隔离进程。主动回收只作存活诊断，不与正式计时、自然 GC 或原回归混采。 */
public class FrameRetentionDeviceTest {
    private static final int REQUESTS = 2;
    private static final long PAUSE_MS = 150;
    private long handles;
    private boolean started;
    private boolean diagnostics;

    @Before public void setup() {
        Bench.require("frame-retention");
        assertTrue(RustCore.capabilities().supports(RustCapabilities.FRAME_PLAN));
        handles = RustCore.activeHandles();
        diagnostics = RustCore.DIAGNOSTICS;
        RustCore.DIAGNOSTICS = true;
        started = true;
    }

    @After public void reset() {
        if (!started) return;
        try {
            EngineOptions.configure(false);
            assertReleased();
        } finally {
            RustCore.DIAGNOSTICS = diagnostics;
        }
    }

    // 两组使用相同的入口和执行量，常规开发配置不启用帧计划。
    private static void configure(boolean layout) {
        if (layout) EngineOptions.configureFrameLayout(EnumSet.allOf(EngineOptions.Feature.class));
        else EngineOptions.configure(true);
    }

    private void assertReleased() {
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 位 0 到 4 依次为存档任务、可写副本、运行实例、延时针脚、手动入口写入的应用值。
    private record Watch(WeakReference<?> source, WeakReference<?> work, WeakReference<?> run,
                         WeakReference<?> pin, WeakReference<?> app) {
        static Watch of(Task task, TaskRunnable run) {
            Task copy = run.getTask();
            assertNotSame(task, copy);
            var duration = ((DelayAction) copy.getActions().get(2)).getDelay();
            Object application = copy.getActions().get(0).getPins().get(12).getValue();
            assertNotNull(application);
            return new Watch(new WeakReference<>(task), new WeakReference<>(copy), new WeakReference<>(run),
                    new WeakReference<>(duration), new WeakReference<>(application));
        }

        int mask() {
            return (source.get() == null ? 0 : 1) | (work.get() == null ? 0 : 2)
                    | (run.get() == null ? 0 : 4) | (pin.get() == null ? 0 : 8) | (app.get() == null ? 0 : 16);
        }
    }

    // 资源快照放在计量外。比对时同时观察实际 GC 次数，不能把请求次数当作回收成功。
    private JSONObject sample() throws Exception {
        var stats = EngineDiagnostics.snapshot();
        return Bench.resources().put("cachedBytes", stats.cachedBytes()).put("leasedBytes", EngineOptions.leasedBytes())
                .put("activeRuns", stats.activeRuns()).put("handleDelta", RustCore.activeHandles() - handles);
    }

    private JSONObject collected() throws Exception {
        long before = Bench.art("gc-count");
        for (int i = 0; i < REQUESTS; i++) {
            Runtime.getRuntime().gc();
            SystemClock.sleep(PAUSE_MS);
        }
        JSONObject result = sample();
        return result.put("requests", REQUESTS).put("pauseMs", PAUSE_MS)
                .put("observed", before < 0 ? -1 : result.getLong("gc") - before);
    }

    private static TaskRunnable execute(Task root, ManualStartAction start) {
        TaskRunnable run = new TaskRunnable(root, start);
        run.setDebug(false);
        root.execute(run, start, ok -> assertTrue(ok));
        assertEquals(run.getExecutionFallback(), "RUST_FRAMES", run.getExecutionPath());
        assertEquals(2, run.getProgress());
        return run;
    }

    // 预热离开方法后不保留任务和运行对象，避免测试本身持有被测图。
    private static void warm(boolean layout) {
        configure(layout);
        Task root = TaskFramesDeviceTest.frameProbe();
        var start = (ManualStartAction) root.getActions().get(0);
        for (int i = 0; i < 25; i++) execute(root, start);
    }

    // 一次冷启动后连续热执行，区间不请求回收。只将标量和最后一次运行的弱引用交给外层。
    private Watch hot(JSONObject row, boolean layout) throws Exception {
        Task root = TaskFramesDeviceTest.frameProbe();
        var start = (ManualStartAction) root.getActions().get(0);
        execute(root, start);
        var cold = EngineDiagnostics.snapshot();
        long before = EngineOptions.layoutHits();
        row.put("start", sample());
        TaskRunnable last = null;
        for (int i = 0; i < 100; i++) last = execute(root, start);
        row.put("natural", sample());
        var end = EngineDiagnostics.snapshot();
        long hits = end.planHits() - cold.planHits();
        long compiles = end.compiles() - cold.compiles();
        long layouts = EngineOptions.layoutHits() - before;
        row.put("runs", 100).put("hits", hits).put("compiles", compiles).put("layoutHits", layouts);
        assertEquals(layout ? 100 : 0, hits);
        assertEquals(hits, layouts);
        assertEquals(100, hits + compiles);
        assertEquals(handles + (layout ? 1 : 0), RustCore.activeHandles());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(0, end.activeRuns());
        return Watch.of(root, last);
    }

    // 先记录自然状态和等时静置，再对两组施加相同回收请求。持有缓存及清空后分别检查。
    @Test public void compareRetainedMemory() throws Exception {
        warm(false);
        warm(true);
        boolean[] order = {false, true, true, false};
        boolean complete = true;
        for (int i = 0; i < order.length; i++) {
            boolean layout = order[i];
            configure(layout);
            assertReleased();
            JSONObject clean = collected();
            JSONObject row = new JSONObject().put("kind", "frameRetention").put("block", i)
                    .put("layout", layout).put("clean", clean);
            Watch watch = hot(row, layout);
            SystemClock.sleep(REQUESTS * PAUSE_MS);
            row.put("idleMs", REQUESTS * PAUSE_MS).put("idle", sample().put("alive", watch.mask()));
            JSONObject held = collected().put("alive", watch.mask());
            EngineOptions.trim();
            assertReleased();
            JSONObject released = collected().put("alive", watch.mask());
            Bench.emit(row.put("held", held).put("released", released));
            complete &= clean.getLong("observed") > 0 && held.getLong("observed") > 0
                    && released.getLong("observed") > 0 && held.getInt("alive") == 0 && released.getInt("alive") == 0;
        }
        assertTrue("未观察到回收，或计划仍持有运行对象，详见各段 alive 和 observed", complete);
    }

    // 在一次未执行的会话上清表。缓存组计划转为退租等待，常规组只持有本次运行句柄。
    private Watch releaseInFlight(JSONObject row, boolean layout) throws Exception {
        Task root = TaskFramesDeviceTest.frameProbe();
        var start = (ManualStartAction) root.getActions().get(0);
        execute(root, start);
        TaskRunnable old = new TaskRunnable(root, start);
        old.setDebug(false);
        try (EngineSession session = EngineSession.open(root, old, start)) {
            assertEquals(old.getExecutionFallback(), "RUST_FRAMES", old.getExecutionPath());
            long weight = EngineDiagnostics.snapshot().cachedBytes();
            assertEquals(layout, weight > 0);
            assertEquals(0, EngineOptions.leasedBytes());
            row.put("active", sample());
            EngineOptions.trim();
            row.put("trimmed", sample());
            assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
            assertEquals(weight, EngineOptions.leasedBytes());
            assertEquals(handles + (layout ? 2 : 1), RustCore.activeHandles());
            assertTrue(session.execute(ok -> assertTrue(ok)));
            assertEquals(2, old.getProgress());
        }
        assertReleased();
        row.put("closed", sample());
        return Watch.of(root, old);
    }

    @Test public void compareActiveLease() throws Exception {
        boolean complete = true;
        for (boolean layout : new boolean[]{false, true}) {
            configure(layout);
            assertReleased();
            JSONObject row = new JSONObject().put("kind", "frameRetentionLease").put("layout", layout);
            Watch watch = releaseInFlight(row, layout);
            JSONObject released = collected().put("alive", watch.mask());
            Bench.emit(row.put("released", released));
            complete &= released.getLong("observed") > 0 && released.getInt("alive") == 0;
        }
        assertTrue("未观察到回收或退租后仍有引用", complete);
    }
}
