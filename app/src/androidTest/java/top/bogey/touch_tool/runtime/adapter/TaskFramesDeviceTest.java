package top.bogey.touch_tool.runtime.adapter;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustError;
import top.bogey.touch_tool.runtime.nativecore.RustFrames;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

import static org.junit.Assert.*;

/** T07 / T08 在隔离包跑真实任务，分支仅替换服务的提交入口。 */
public class TaskFramesDeviceTest {
    private long handles;
    private boolean enabled;

    @Before public void setup() {
        Bench.require("engine");
        handles = RustCore.activeHandles();
        assertTrue(RustCore.capabilities().supports(RustCapabilities.FRAMES));
        enabled = true;
        EngineOptions.configure(true);
    }

    @After public void teardown() {
        if (!enabled) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    private static DelayAction delay(int milliseconds) {
        DelayAction action = new DelayAction();
        action.getDelay().setValue(new PinValueArea(milliseconds, milliseconds));
        return action;
    }

    private static ExecuteTaskAction call(Task owner, Task target) {
        ExecuteTaskAction action = new ExecuteTaskAction();
        owner.addAction(action);
        action.setTask(target);
        action.sync(owner, target);
        return action;
    }

    private static TaskRunnable execute(Task root, ManualStartAction start) {
        TaskRunnable run = new TaskRunnable(root, start);
        run.setDebug(false);
        root.execute(run, start, ok -> assertTrue(ok));
        return run;
    }

    // 两层调用、第二返回出口、输入透传、父级变量写入和运行实例隔离。
    @Test public void nestedReturn() {
        Task root = new Task(), child = new Task(), leaf = new Task();
        root.addTask(child);
        child.addTask(leaf);
        ManualStartAction start = new ManualStartAction();
        root.addAction(start);
        Variable parent = new Variable(new PinInteger(1));
        root.addVariable(parent);
        CustomStartAction first = new CustomStartAction(), second = new CustomStartAction();
        CustomEndAction firstEnd = new CustomEndAction(), secondEnd = new CustomEndAction();
        Pin parameter = new Pin(new PinInteger(2), 0, true, true);
        first.addPin(parameter);
        Pin input = new Pin(new PinInteger(3), 0, true, true);
        second.addPin(input);
        Pin value = new Pin(new PinInteger(4), 0, false, true);
        Pin alternate = new Pin(new PinExecute(), 0, false, true);
        firstEnd.addPin(value);
        firstEnd.addPin(alternate);
        child.addAction(first);
        child.addAction(firstEnd);
        leaf.addAction(second);
        leaf.addAction(secondEnd);
        SetVariableAction write = new SetVariableAction(parent);
        GetVariableAction read = new GetVariableAction(parent);
        leaf.addAction(write);
        child.addAction(read);
        second.getOutPin().mutualAddLink(leaf, write.getInPin());
        input.mutualAddLink(leaf, write.getPins().get(2));
        write.getOutPin().mutualAddLink(leaf, secondEnd.getInPin());
        read.getPins().get(0).mutualAddLink(child, value);
        ExecuteTaskAction inner = call(child, leaf);
        first.getOutPin().mutualAddLink(child, inner.getPinByUid(second.getOutPin().getUid()));
        parameter.mutualAddLink(child, inner.getPinByUid(input.getUid()));
        inner.getFirstOutExecutePin().mutualAddLink(child, alternate);
        ExecuteTaskAction outer = call(root, child);
        start.getExecutePin().mutualAddLink(root, outer.getPinByUid(first.getOutPin().getUid()));
        DelayAction tail = delay(0);
        root.addAction(tail);
        outer.getPinByUid(alternate.getUid()).mutualAddLink(root, tail.getInPin());
        for (boolean nativeMode : new boolean[]{false, true}) {
            EngineOptions.configure(nativeMode);
            for (int n : new int[]{17, 21}) {
                outer.getPinByUid(parameter.getUid()).setValue(new PinInteger(n));
                var before = EngineDiagnostics.snapshot();
                TaskRunnable run = execute(root, start);
                assertEquals(EngineDiagnostics.lastFallback(), before.nativeRuns() + (nativeMode ? 1 : 0),
                        EngineDiagnostics.snapshot().nativeRuns());
                assertEquals(8, run.getProgress());
                assertEquals(root.getId(), run.getTask().getId());
                assertNotSame(root, run.getTask());
                assertEquals(n, run.getTask().getAction(outer.getId()).getPinByUid(value.getUid())
                        .getValue(PinInteger.class).intValue());
                assertEquals(1, ((PinInteger) parent.getSaveValue()).intValue());
                assertEquals(n, ((PinInteger) run.getTask().upFindVariable(parent.getId()).getSaveValue()).intValue());
            }
        }
    }

    @Test public void rejectRecursionBeforeStart() {
        Task root = new Task();
        ManualStartAction start = new ManualStartAction();
        root.addAction(start);
        ExecuteTaskAction recursive = new ExecuteTaskAction();
        recursive.setTask(root);
        root.addAction(recursive);
        TaskRunnable run = new TaskRunnable(root, start);
        try {
            TaskFrames.prepare(root, run, start);
            fail("未拒绝递归");
        } catch (IllegalArgumentException expected) {
            assertEquals(0, run.getProgress());
        }
    }

    @Test public void staleCallbacks() {
        long[] table = {0, RustFrames.PARALLEL, 2, -1, 1, 0, RustFrames.ACTION, 1, -1};
        try (RustHandle root = RustFrames.open(table, 0)) {
            long ticket = RustFrames.dispatch(root, 0, 0).ticket();
            try (RustHandle child = RustFrames.fork(root, ticket, 1)) {
                assertEquals(RustFrames.ACTION, RustFrames.dispatch(child, 0, 0).kind());
                assertEquals(RustFrames.DONE, RustFrames.dispatch(root, ticket, 0).kind());
                RustFrames.cancel(child);
                stale(() -> RustFrames.dispatch(child, 1, 0));
                stale(() -> RustFrames.fork(root, ticket, 1));
                stale(() -> RustFrames.dispatch(root, ticket, 0));
            }
        }
    }

    private static void stale(Runnable callback) {
        try {
            callback.run();
            fail("回调重放");
        } catch (RustError error) {
            assertEquals(RustError.STALE, error.code());
        }
    }

    private enum Case { ALL, REJECT, EARLY, TIMEOUT, PARENT_STOP }

    private static final class BranchService extends MainAccessibilityService {
        final ExecutorService pool = Executors.newFixedThreadPool(8);
        final List<TaskRunnable> accepted = new ArrayList<>();
        Case test;
        int submitted;

        @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
            int index = submitted++;
            assertNotNull(((InnerStartAction) start).getBranch());
            if (test == Case.REJECT && index == 0) return null;
            if (test == Case.PARENT_STOP && index == 0) parent.stop();
            TaskRunnable branch = new TaskRunnable(task, start);
            branch.setDebug(false);
            branch.setRoot(parent);
            branch.addListener(listener);
            accepted.add(branch);
            branch.setFuture(pool.submit(branch));
            return branch;
        }
    }

    // 提交失败与提前完成分别核对。只在隔离构建使用测试服务，不改设备设置。
    @Test public void branchMatrix() throws Exception {
        MainApplication app = MainApplication.getInstance();
        assertNull(app.getService());
        BranchService[] slot = new BranchService[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> slot[0] = new BranchService());
        BranchService service = slot[0];
        app.setService(service);
        try {
            for (int n : new int[]{2, 4, 8}) {
                for (Case test : Case.values()) {
                    service.test = test;
                    service.accepted.clear();
                    service.submitted = 0;
                    Task root = new Task();
                    ManualStartAction start = new ManualStartAction();
                    ParallelExecuteAction parallel = new ParallelExecuteAction();
                    root.addAction(start);
                    root.addAction(parallel);
                    start.getExecutePin().mutualAddLink(root, parallel.getInPin());
                    parallel.getPins().get(2).setValue(new PinInteger(test == Case.EARLY ? 1 : n));
                    parallel.getPins().get(3).setValue(new PinInteger(test == Case.TIMEOUT ? 10 : 5000));
                    for (int i = 2; i < n; i++) parallel.addPin(4, new Pin(new PinExecute(), 0, true, true));
                    int index = 0;
                    for (Pin output : parallel.getDynamicPins()) {
                        boolean slow = test == Case.TIMEOUT || test == Case.EARLY && index > 0;
                        DelayAction delay = delay(slow ? 1000 : 1);
                        root.addAction(delay);
                        output.mutualAddLink(root, delay.getInPin());
                        index++;
                    }
                    var before = EngineDiagnostics.snapshot();
                    TaskRunnable run = execute(root, start);
                    assertEquals(n, service.submitted);
                    assertEquals(test == Case.REJECT ? n - 1 : n, service.accepted.size());
                    int stopped = 0;
                    for (TaskRunnable branch : service.accepted) {
                        branch.getDone().get(5, TimeUnit.SECONDS);
                        if (branch.isStopped()) stopped++;
                        else assertEquals(1, branch.getProgress());
                    }
                    var after = EngineDiagnostics.snapshot();
                    assertEquals(before.errors(), after.errors());
                    assertEquals(before.javaRuns(), after.javaRuns());
                    assertEquals(0, BranchMonitor.getRunning(parallel.getId()));
                    assertEquals(0, after.activeRuns());
                    assertEquals(handles, RustCore.activeHandles());
                    List<Pin> pins = run.getTask().getAction(parallel.getId()).getPins();
                    boolean result = pins.get(pins.size() - 2).getValue(PinBoolean.class).getValue();
                    assertEquals(test.name(), test == Case.ALL || test == Case.EARLY, result);
                    assertEquals(test == Case.PARENT_STOP, run.isStopped());
                    assertEquals(test.name(), switch (test) {
                        case ALL, REJECT -> 0;
                        case TIMEOUT, PARENT_STOP -> n;
                        case EARLY -> n - 1;
                    }, stopped);
                }
            }
        } finally {
            app.setService(null);
            service.pool.shutdownNow();
            assertTrue(service.pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }
}
