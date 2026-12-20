package top.bogey.touch_tool.runtime.engine;

import android.content.ComponentCallbacks2;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.point.TouchAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.ScreenStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.AdapterRequest;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskInfoSummary.PhoneState;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 隔离包内注入屏幕状态、权限失效和内存回调。不锁屏、不授权、不注入手势。 */
public final class SystemBoundaryDeviceTest {
    private Long baseline;

    @Before public void setup() {
        Bench.require("r22");
        baseline = RustCore.activeHandles();
    }

    @After public void cleanup() {
        if (baseline == null) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(baseline.longValue(), RustCore.activeHandles());
    }

    // 将业务调用限制在读取目标屏幕之前，真实 TOUCH 动作提交后触发权限异常。
    private static final class Revoked extends TaskRunnable {
        boolean allowed = true;
        int checks;
        String failure;

        Revoked(Task task) { super(task, (ManualStartAction) task.getActions().get(0)); }

        @Override public synchronized <T> AdapterRequest<T> beginBusiness(Action action, long frame, long step,
                Consumer<T> release, long timeoutNanos, LongSupplier clock) {
            var request = super.beginBusiness(action, frame, step, release, timeoutNanos, clock);
            if (request != null) allowed = false;
            return request;
        }

        @Override public int requireDisplay() {
            checks++;
            if (allowed) throw new AssertionError("登记前访问屏幕");
            throw new SecurityException("r22-private-revoked");
        }

        @Override public void addLog(String text) { failure = text; }
    }

    @Test public void revokeAfterRegistration() throws Exception {
        for (String path : List.of("JAVA", "RUST_VM", "RUST_FRAMES")) {
            EngineOptions.configure(!path.equals("JAVA"), false, true);
            Task task = Bench.chain(0, false);
            task.setDisplayMode(Task.DISPLAY_MODE_MAIN);
            Pin out = ((ManualStartAction) task.getActions().get(0)).getExecutePin();
            if (path.equals("RUST_FRAMES")) {
                var gate = new IfConditionAction();
                gate.getPins().get(2).setValue(new PinBoolean(true));
                task.addAction(gate);
                out.mutualAddLink(task, gate.getInPin());
                out = gate.getOutPin();
            }
            var touch = new TouchAction();
            var done = new DelayAction();
            task.addAction(touch);
            task.addAction(done);
            out.mutualAddLink(task, touch.getInPin());
            touch.getOutPin().mutualAddLink(task, done.getInPin());
            Revoked run = new Revoked(task);
            assertTrue(run.allowed);
            run.run();
            assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
            assertFalse(run.allowed);
            assertTrue(run.isFinished() && run.isStopped());
            assertEquals(1, run.checks);
            assertEquals(1, run.getBusinessCalls());
            assertEquals(1, run.getUnknownResults());
            assertEquals(0, run.getConsumedResults());
            assertEquals(path.equals("RUST_FRAMES") ? 2 : 1, run.getProgress());
            assertNotNull(run.failure);
            assertTrue(run.failure.contains("action=" + touch.getId()));
            assertTrue(run.failure.contains("code=UNKNOWN"));
            assertTrue(run.failure.contains("pending=0"));
            assertFalse(run.failure.contains("r22-private-revoked"));
            assertEquals(baseline.longValue(), RustCore.activeHandles());
            Bench.emit(new JSONObject().put("kind", "controlledRevoke").put("path", path)
                    .put("calls", run.getBusinessCalls()).put("checks", run.checks)
                    .put("unknown", run.getUnknownResults()).put("progress", run.getProgress())
                    .put("stopped", run.isStopped()).put("consumed", run.getConsumedResults()));
        }
    }

    // 仅替换状态来源，仍从真实屏幕触发卡和任务工作副本读取输出，覆盖返回已解锁状态。
    @Test public void screenStateTransitions() throws Exception {
        Task task = new Task();
        task.setDisplayMode(Task.DISPLAY_MODE_MAIN);
        var start = new ScreenStartAction();
        var delay = new DelayAction();
        delay.getDelay().setValue(new PinValueArea(0, 0));
        task.addAction(start);
        task.addAction(delay);
        start.getExecutePin().mutualAddLink(task, delay.getInPin());
        PinSingleSelect saved = start.getPins().get(5).getValue(PinSingleSelect.class);
        int index = saved.getIndex();
        Field singleton = TaskInfoSummary.class.getDeclaredField("instance");
        singleton.setAccessible(true);
        for (boolean rust : new boolean[]{false, true}) {
            EngineOptions.configure(rust);
            for (PhoneState state : List.of(PhoneState.ON, PhoneState.OFF, PhoneState.LOCKED, PhoneState.ON)) {
                var run = new TaskRunnable(task, start);
                TaskInfoSummary sandbox = new TaskInfoSummary() {
                    @Override public PhoneState getPhoneState() { return state; }
                };
                synchronized (TaskInfoSummary.class) {
                    Object previous = singleton.get(null);
                    try {
                        singleton.set(null, sandbox);
                        run.run();
                    } finally {
                        singleton.set(null, previous);
                    }
                }
                assertEquals(rust ? "JAVA_FALLBACK" : "JAVA", run.getExecutionPath());
                assertTrue(run.isFinished() && !run.isStopped());
                assertEquals(1, run.getProgress());
                assertEquals(index, saved.getIndex());
                var output = run.getTask().getAction(start.getId()).getPins().get(5).getValue(PinSingleSelect.class);
                assertNotSame(saved, output);
                assertEquals(state.ordinal(), output.getIndex());
                Bench.emit(new JSONObject().put("kind", "controlledScreen").put("path", run.getExecutionPath())
                        .put("state", state.name()).put("pin", output.getIndex()).put("progress", run.getProgress()));
            }
        }
    }

    // 在已绑定的计划上派发应用的内存回调，验证旧计划只由活动租约持有，下一次必须重新编译。
    @SuppressWarnings("deprecation")
    @Test public void trimDuringLease() throws Exception {
        EngineOptions.configure(true);
        Task task = Bench.chain(5, false);
        task.setDisplayMode(Task.DISPLAY_MODE_MAIN);
        var start = (ManualStartAction) task.getActions().get(0);
        for (int level : new int[]{ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
                ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, ComponentCallbacks2.TRIM_MEMORY_COMPLETE}) {
            var run = new TaskRunnable(task, start);
            long before = EngineDiagnostics.snapshot().compiles();
            long bytes;
            try (var session = EngineSession.open(task, run, start)) {
                assertEquals("RUST_VM", run.getExecutionPath());
                bytes = EngineDiagnostics.snapshot().cachedBytes();
                assertTrue(bytes > 0);
                assertEquals(0, EngineOptions.leasedBytes());
                InstrumentationRegistry.getInstrumentation().runOnMainSync(
                        () -> MainApplication.getInstance().onTrimMemory(level));
                assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
                assertEquals(bytes, EngineOptions.leasedBytes());
                assertTrue(session.execute(success -> assertTrue(success)));
                assertEquals(5, run.getProgress());
                assertFalse(run.isStopped());
            }
            assertEquals(0, EngineOptions.leasedBytes());
            assertEquals(baseline.longValue(), RustCore.activeHandles());
            var next = new TaskRunnable(task, start);
            next.run();
            assertEquals("RUST_VM", next.getExecutionPath());
            assertTrue(next.isFinished() && !next.isStopped());
            assertEquals(5, next.getProgress());
            long compiles = EngineDiagnostics.snapshot().compiles() - before;
            assertEquals(2, compiles);
            EngineOptions.trim();
            assertEquals(baseline.longValue(), RustCore.activeHandles());
            Bench.emit(new JSONObject().put("kind", "injectedTrim").put("level", level)
                    .put("path", next.getExecutionPath()).put("evictedBytes", bytes)
                    .put("leasedAfter", EngineOptions.leasedBytes()).put("compiles", compiles)
                    .put("steps", run.getProgress() + next.getProgress()));
        }
    }
}
