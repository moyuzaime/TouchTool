package top.bogey.touch_tool.runtime.engine;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

public class EngineSequenceDeviceTest {
    private long handles;
    private boolean enabled;

    @Before public void enable() {
        Bench.require("engine");
        assertTrue(RustCore.capabilities().supports(RustCapabilities.COMPILER | RustCapabilities.VM));
        handles = RustCore.activeHandles();
        EngineOptions.configure(true);
        enabled = true;
    }

    @After public void release() {
        if (!enabled) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    private static class Observed extends TaskRunnable {
        int calls, last, logs;
        Observed(Task task) { super(task, (ManualStartAction) task.getActions().get(0)); }
        @Override public void sleep(long ms) { calls++; last = (int) ms; }
        @Override public void addDebugLog(Action action, int option) { logs++; }
    }

    private Observed execute(Task task, int expected) {
        var before = EngineDiagnostics.snapshot();
        Observed run = new Observed(task);
        task.execute(run, run.getStartAction(), success -> assertTrue(success));
        assertEquals(EngineDiagnostics.lastFallback(), before.nativeRuns() + 1, EngineDiagnostics.snapshot().nativeRuns());
        assertEquals(expected, run.calls);
        assertEquals(expected, run.getProgress());
        assertEquals(2 * (expected + 1), run.logs);
        return run;
    }

    // 新版本不可覆盖活动版本。解绑、更新参数、清表和关闭复用都要触发重编。
    @Test public void versionsAndLeases() throws Exception {
        Task task = Bench.chain(3, false);
        DelayAction last = (DelayAction) task.getActions().get(3);
        var before = EngineDiagnostics.snapshot();
        Observed old = new Observed(task);
        try (EngineSession session = EngineSession.open(task, old, old.getStartAction())) {
            last.setPos(10, 20);
            execute(task, 3);
            assertEquals(before.planHits() + 1, EngineDiagnostics.snapshot().planHits());
            last.getDelay().setValue(new PinValueArea(7, 7));
            assertEquals(7, execute(task, 3).last);
            last.getInPin().clearLinks(task);
            execute(task, 2);
            EngineOptions.trim();
            assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
            assertTrue(session.execute(success -> assertTrue(success)));
            assertEquals(3, old.calls);
            assertEquals(0, old.last);
            execute(task, 2);
        }
        assertEquals(before.compiles() + 4, EngineDiagnostics.snapshot().compiles());
        EngineOptions.configure(true, false, false);
        execute(task, 2);
        assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
    }

    @Test public void neverReplayAfterSideEffects() throws Exception {
        Task task = Bench.chain(3, false);
        AtomicInteger starts = new AtomicInteger();
        Observed run = new Observed(task) {
            @Override public void sleep(long ms) {
                super.sleep(ms);
                throw new IllegalStateException("测试异常");
            }
        };
        var error = assertThrows(IllegalStateException.class, () ->
                task.execute(run, run.getStartAction(), success -> starts.incrementAndGet()));
        assertTrue(error.getMessage().contains(task.getActions().get(1).getId()));
        assertEquals(1, starts.get());
        assertEquals(1, run.calls);
    }

    @Test public void wholeTaskFallback() throws Exception {
        Task task = Bench.chain(3, false);
        DelayAction last = (DelayAction) task.getActions().get(3);
        last.getDelay().setValue(new PinValueArea(1, 4));
        var before = EngineDiagnostics.snapshot();
        Observed run = new Observed(task);
        task.execute(run, run.getStartAction(), success -> assertTrue(success));
        assertEquals(before.fallbacks() + 1, EngineDiagnostics.snapshot().fallbacks());
        assertEquals(before.javaRuns() + 1, EngineDiagnostics.snapshot().javaRuns());
        assertEquals(3, run.calls);
        assertTrue(EngineDiagnostics.lastFallback().contains(last.getDelay().getId()));
    }

    @Test public void longChainAndLimit() throws Exception {
        for (int n : new int[]{1000, 3000, 10000}) {
            execute(Bench.chain(n, false), n);
            EngineOptions.trim();
        }
        Task loop = Bench.chain(1, false);
        DelayAction first = (DelayAction) loop.getActions().get(1);
        first.getOutPin().getLinks().put(first.getInPin().getId(), first.getId());
        assertTrue(execute(loop, 200001).isStopped());
    }
}
