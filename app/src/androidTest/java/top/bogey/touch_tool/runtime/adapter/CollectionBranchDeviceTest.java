package top.bogey.touch_tool.runtime.adapter;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.list.ListAddAction;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.map.MapSetAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskExecutionRegistry;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.thread.BranchLimiter;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

import static org.junit.Assert.*;

/** 两个真实分支均取得同一运行副本后，分两种顺序写入。测试不依赖无同步竞争的偶然结果。 */
public class CollectionBranchDeviceTest {
    // 只在异常样本的运行副本里注入一次失败。另一个分支仍使用原集合写操作。
    private static final class FailingList extends PinList {
        int failures;
        FailingList() { super(new PinInteger()); }
        @Override public void add(int index, PinObject value) {
            if (((PinInteger) value).intValue() == 1) {
                failures++;
                throw new IllegalStateException("R19 列表写入故障");
            }
            super.add(index, value);
        }
    }

    private static final class FailingMap extends PinMap {
        int failures;
        FailingMap() { super(new PinInteger(), new PinInteger()); }
        @Override public PinObject put(PinObject key, PinObject value) {
            if (((PinInteger) value).intValue() == 1) {
                failures++;
                throw new IllegalStateException("R19 字典写入故障");
            }
            return super.put(key, value);
        }
    }

    private static final class Host extends MainAccessibilityService {
        volatile Trial trial;
        @Override public boolean isEnabled() { return true; }

        // 保留服务提交、名额、调度器和并行卡回调，仅在读变量与写入之间设门闩。
        @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
            if (parent == null) return super.runTask(task, start, listener, null);
            Trial t = trial;
            int slot = t.submissions++;
            if (t.fail && slot == 0)
                task.getVariable(t.source.getId()).setSaveValue(t.map ? new FailingMap() : new FailingList());
            var branch = super.runTask(task, start, new ITaskListener() {
                @Override public void onStart(TaskRunnable run) { listener.onStart(run); }
                @Override public void onExecute(TaskRunnable run, Action action, int n) {
                    listener.onExecute(run, action, n);
                }
                @Override public void onCalculate(TaskRunnable run, Action action) {
                    listener.onCalculate(run, action);
                    if (!(action instanceof GetVariableAction)) return;
                    t.seen[slot] = action.getPins().get(0).getValue();
                    t.threads[slot] = Thread.currentThread();
                    t.read.countDown();
                    try {
                        if (!t.release[slot].await(10, TimeUnit.SECONDS))
                            throw new IllegalStateException("集合分支未获放行");
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                }
                @Override public void onPauseChanged(TaskRunnable run, boolean paused) {
                    listener.onPauseChanged(run, paused);
                }
                @Override public void onFinish(TaskRunnable run) { listener.onFinish(run); }
            }, parent);
            t.children[slot] = branch;
            t.submitted.countDown();
            return branch;
        }
    }

    private static final class Trial {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final ParallelExecuteAction parallel = new ParallelExecuteAction();
        final Variable source;
        final boolean map, fail;
        final CountDownLatch read = new CountDownLatch(2), submitted = new CountDownLatch(2);
        final CountDownLatch[] release = {new CountDownLatch(1), new CountDownLatch(1)};
        final TaskRunnable[] children = new TaskRunnable[2];
        final PinObject[] seen = new PinObject[2];
        final Thread[] threads = new Thread[2];
        int submissions;

        Trial(boolean map, boolean fail) {
            this.map = map;
            this.fail = fail;
            source = new Variable(map ? new PinMap(new PinInteger(), new PinInteger()) : new PinList(new PinInteger()));
            task.setDisplayMode(Task.DISPLAY_MODE_MAIN);
            task.addVariable(source);
            task.addAction(start);
            task.addAction(parallel);
            start.getExecutePin().mutualAddLink(task, parallel.getInPin());
            parallel.getPins().get(2).setValue(new PinInteger(2));
            parallel.getPins().get(3).setValue(new PinInteger(15000));
            int id = 0;
            for (Pin output : parallel.getDynamicPins()) {
                GetVariableAction read = new GetVariableAction(source);
                ExecuteAction write = map ? new MapSetAction() : new ListAddAction();
                task.addAction(read);
                task.addAction(write);
                output.mutualAddLink(task, write.getInPin());
                read.getPins().get(0).mutualAddLink(task, write.getPins().get(2));
                if (map) write.getPins().get(3).setValue(new PinInteger(9));
                write.getPins().get(map ? 4 : 3).setValue(new PinInteger(++id));
                delay(write.getOutPin());
            }
            delay(parallel.getPins().get(parallel.getPins().size() - 1));
        }

        // 后继用于识别重复执行、未完成写入或失败后继续推进。
        void delay(Pin output) {
            DelayAction delay = new DelayAction();
            task.addAction(delay);
            delay.getDelay().setValue(new PinValueArea(0, 0));
            output.mutualAddLink(task, delay.getInPin());
        }

        void check(PinObject value, List<PinInteger> order) {
            if (map) {
                PinMap entries = (PinMap) value;
                assertEquals(order.isEmpty() ? 0 : 1, entries.size());
                if (!order.isEmpty()) assertEquals(order.get(order.size() - 1), entries.get(new PinInteger(9)));
            } else assertEquals(order, value);
        }

        void run(Host host, boolean rust, int first) throws Exception {
            EngineOptions.configure(rust);
            host.trial = this;
            long handles = RustCore.activeHandles();
            var before = EngineDiagnostics.snapshot();
            String path = rust ? "RUST_FRAMES" : "JAVA";
            TaskRunnable root = host.runTask(task, start, null, null);
            assertNotNull(root);
            try {
                assertTrue(submitted.await(5, TimeUnit.SECONDS));
                assertTrue(read.await(5, TimeUnit.SECONDS));
                assertNotSame(threads[0], threads[1]);
                assertEquals(3, TaskExecutionRegistry.activeCount());
                assertEquals(2, BranchLimiter.used(root));
                assertEquals(2, BranchMonitor.getRunning(parallel.getId()));
                PinObject shared = root.getTask().getVariable(source.getId()).getSaveValue();
                assertNotSame(source.getSaveValue(), shared);
                assertSame(shared, seen[0]);
                assertSame(shared, seen[1]);
                List<PinInteger> order = new ArrayList<>();
                check(shared, order);
                for (int slot : new int[]{first, 1 - first}) {
                    TaskRunnable child = children[slot];
                    release[slot].countDown();
                    child.getDone().get(5, TimeUnit.SECONDS);
                    boolean failure = fail && slot == 0;
                    assertEquals(child.getExecutionFallback(), path, child.getExecutionPath());
                    assertEquals(failure, child.isStopped());
                    assertEquals(failure ? 1 : 2, child.getProgress());
                    assertFalse(child.hasListeners());
                    if (!failure) order.add(new PinInteger(slot + 1));
                    check(shared, order);
                }
                root.getDone().get(5, TimeUnit.SECONDS);
                assertFalse(root.isStopped());
                assertEquals(root.getExecutionFallback(), path, root.getExecutionPath());
                assertEquals(2, root.getProgress());
                var pins = root.getTask().getAction(parallel.getId()).getPins();
                assertEquals(!fail, pins.get(pins.size() - 2).getValue(PinBoolean.class).getValue());
                if (fail) assertEquals(1, map ? ((FailingMap) shared).failures : ((FailingList) shared).failures);
                check(source.getSaveValue(), List.of());
                var after = EngineDiagnostics.snapshot();
                assertEquals(before.fallbacks(), after.fallbacks());
                assertEquals(rust && fail ? 1 : 0, after.errors() - before.errors());
                assertEquals(rust ? 3 : 0, after.nativeRuns() - before.nativeRuns());
                assertEquals(before.activeRuns(), after.activeRuns());
                assertEquals(0, TaskExecutionRegistry.activeCount());
                assertEquals(0, BranchLimiter.used(root));
                assertEquals(0, BranchLimiter.runningTaskCount());
                assertEquals(0, BranchMonitor.getRunning(parallel.getId()));
                assertEquals(0, EngineOptions.leasedBytes());
                assertEquals(handles, RustCore.activeHandles());
            } finally {
                for (var gate : release) gate.countDown();
                if (!root.isFinished()) root.stop();
                root.getDone().get(5, TimeUnit.SECONDS);
                for (var child : children) if (child != null) {
                    if (!child.isFinished()) child.stop();
                    child.getDone().get(5, TimeUnit.SECONDS);
                }
                LogSaver.getInstance().clearLog(task.getId());
            }
        }
    }

    // 仅隔离包临时替换服务入口，各路径分别启动新任务，不复用分支运行对象。
    private static void compare(boolean fail) throws Exception {
        Bench.require("r19");
        MainApplication app = MainApplication.getInstance();
        assertNull(app.getService());
        int previous = SettingSaver.TASK_BRANCH_LIMIT.get();
        Host[] slot = new Host[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> slot[0] = new Host());
        app.setService(slot[0]);
        try {
            SettingSaver.TASK_BRANCH_LIMIT.set(0);
            for (boolean map : new boolean[]{false, true})
                for (int first : fail ? new int[]{0} : new int[]{0, 1})
                    for (boolean rust : new boolean[]{false, true})
                        new Trial(map, fail).run(slot[0], rust, first);
        } finally {
            app.setService(null);
            SettingSaver.TASK_BRANCH_LIMIT.set(previous);
            EngineOptions.configure(false);
        }
    }

    @Test public void sharedWrites() throws Exception { compare(false); }
    @Test public void failedWriteReleasesBranch() throws Exception { compare(true); }
}
