package top.bogey.touch_tool.runtime.engine;

import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskExecutionRegistry;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.thread.BranchLimiter;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

import static org.junit.Assert.*;

/** 只在隔离包中接管服务入口。根与子运行均经过真实注册表、线程池、名额限制和暂停桥。 */
public final class BranchScheduleDeviceTest {
    private enum Case { RESUME, LIMIT, EARLY, STOP_PAUSED, TIMEOUT, FAILURE }

    private static final int TIMEOUT_MS = 1500;

    // 预检后才在运行副本中插入等待点。只改变第一步读延迟值的时序，后续动作由引擎推进。
    private static final class Gate extends PinValueArea implements ITaskListener {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch permit = new CountDownLatch(1);
        final CountDownLatch leaving = new CountDownLatch(1);
        final CountDownLatch cancelled = new CountDownLatch(1);
        final AtomicInteger finishes = new AtomicInteger();
        final AtomicInteger reads = new AtomicInteger();
        final boolean inject;
        volatile boolean expired;
        volatile boolean failed;

        Gate(boolean inject) {
            super(1, 1);
            this.inject = inject;
        }

        // 读取时保留同一等待点，不在测试值上走 Gson。
        @Override public Gate copy() { return this; }

        // 模拟一项尚未响应中断的工作。即使用例本身失败，也设最后期限以免占住工作线程。
        @Override public int getRandomValue() {
            reads.incrementAndGet();
            entered.countDown();
            long until = SystemClock.uptimeMillis() + 12_000;
            boolean interrupted = false;
            try {
                while (permit.getCount() != 0) {
                    try {
                        if (!permit.await(until - SystemClock.uptimeMillis(), TimeUnit.MILLISECONDS)) {
                            expired = true;
                            break;
                        }
                    } catch (InterruptedException ignored) {
                        interrupted = true;
                        cancelled.countDown();
                    }
                }
                if (inject) {
                    failed = true;
                    throw new IllegalStateException("R18 延迟针脚故障注入");
                }
                return 1;
            } finally {
                leaving.countDown();
                if (interrupted) Thread.currentThread().interrupt();
            }
        }

        @Override public void onFinish(TaskRunnable run) { finishes.incrementAndGet(); }
    }

    private static final class Host extends MainAccessibilityService {
        volatile Trial trial;

        @Override public boolean isEnabled() { return true; }

        // 不改实际提交结果，不替换并行卡的完成回调。只在子动作开始之前接入计时针脚。
        @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
            if (parent == null) return super.runTask(task, start, listener, null);
            Trial t = trial;
            int slot = t.attempts.getAndIncrement();
            Gate gate = t.gates.get(slot);
            ((DelayAction) task.getAction(t.first.get(slot))).getDelay().setValue(gate);
            TaskRunnable branch = super.runTask(task, start, listener, parent);
            if (branch != null) {
                branch.addListener(gate);
                t.children.add(branch);
            }
            t.submitted.countDown();
            return branch;
        }
    }

    private static final class Trial {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final ParallelExecuteAction parallel = new ParallelExecuteAction();
        final List<String> first = new ArrayList<>();
        final List<Gate> gates = new ArrayList<>();
        final List<TaskRunnable> children = new CopyOnWriteArrayList<>();
        final AtomicInteger attempts = new AtomicInteger();
        final CountDownLatch submitted;
        final Case test;
        final int width, expected;

        // 每条分支的第二步用于证明停止不会继续。父卡完成出口另接一步，验证失败不误停父任务。
        Trial(Case test, int n) {
            this.test = test;
            width = n;
            expected = test == Case.LIMIT ? n / 2 : n;
            submitted = new CountDownLatch(n);
            task.setDisplayMode(Task.DISPLAY_MODE_MAIN);
            task.addAction(start);
            task.addAction(parallel);
            start.getExecutePin().mutualAddLink(task, parallel.getInPin());
            List<Pin> pins = parallel.getPins();
            pins.get(2).setValue(new PinInteger(test == Case.EARLY ? 1 : n));
            pins.get(3).setValue(new PinInteger(test == Case.TIMEOUT ? TIMEOUT_MS : 0));
            for (int i = 2; i < n; ++i) parallel.addPin(4, new Pin(new PinExecute(), 0, true, true));
            for (Pin output : parallel.getDynamicPins()) {
                DelayAction head = delayAfter(output);
                first.add(head.getId());
                gates.add(new Gate(test == Case.FAILURE && gates.isEmpty()));
                delayAfter(head.getOutPin());
            }
            delayAfter(pins.get(pins.size() - 1));
        }

        private DelayAction delayAfter(Pin output) {
            DelayAction delay = new DelayAction();
            task.addAction(delay);
            delay.getDelay().setValue(new PinValueArea(1, 1));
            output.mutualAddLink(task, delay.getInPin());
            return delay;
        }

        // 读取工作副本上的结果，保留源任务供编辑。
        private boolean result(TaskRunnable root) {
            List<Pin> pins = root.getTask().getAction(parallel.getId()).getPins();
            return pins.get(pins.size() - 2).getValue(PinBoolean.class).getValue();
        }

        private void release() {
            for (Gate gate : gates) gate.permit.countDown();
        }

        // 父运行结束后仍被阻塞的分支必须继续占用自己的名额和实例，直到自身回调结束。
        private void checkLive(TaskRunnable root, boolean parentAlive) {
            int count = expected + (parentAlive ? 1 : 0);
            assertEquals(count, TaskExecutionRegistry.activeCount());
            assertEquals(count, EngineDiagnostics.snapshot().activeRuns());
            assertEquals(1, BranchLimiter.runningTaskCount());
            assertEquals(expected, BranchLimiter.used(root));
            assertEquals(expected, BranchMonitor.getRunning(parallel.getId()));
            assertEquals(parentAlive, TaskExecutionRegistry.get(root.getRunId()) != null);
            for (TaskRunnable child : children) {
                assertSame(root, child.getRoot());
                assertSame(child, TaskExecutionRegistry.get(child.getRunId()).getRunnable());
                assertFalse(child.isFinished());
                assertEquals(1, child.getProgress());
            }
        }

        // 逐案控制释放时机，不依赖工作线程的启动顺序。
        private int exercise(TaskRunnable root) throws Exception {
            assertTrue("分支提交未结束", submitted.await(5, TimeUnit.SECONDS));
            assertEquals(width, attempts.get());
            assertEquals(expected, children.size());
            for (int i = 0; i < expected; ++i)
                assertTrue("未到达延迟动作 " + i, gates.get(i).entered.await(5, TimeUnit.SECONDS));
            // runTask 返回 null 后由调用方撤销监控登记，提交信号先于撤销。此时已接收分支仍在门闩等待。
            if (test == Case.LIMIT) {
                long deadline = SystemClock.uptimeMillis() + 1000;
                while (BranchMonitor.getRunning(parallel.getId()) == expected + 1
                        && SystemClock.uptimeMillis() < deadline) Thread.sleep(1);
            }
            checkLive(root, true);
            if (test == Case.RESUME || test == Case.STOP_PAUSED) {
                root.forcePause();
                for (TaskRunnable child : children) assertTrue(child.isForcePaused());
            }
            if (test == Case.RESUME) {
                release();
                for (Gate gate : gates) assertTrue(gate.leaving.await(2, TimeUnit.SECONDS));
                // 延迟值已返回；在继续前观察一个短窗口，父任务和每个分支都不得前进。
                Thread.sleep(80);
                checkLive(root, true);
                root.forceResume();
                for (TaskRunnable child : children) assertFalse(child.isForcePaused());
            } else if (test == Case.EARLY) {
                gates.get(0).permit.countDown();
                for (int i = 1; i < expected; ++i)
                    assertTrue("完成数未触发取消", gates.get(i).cancelled.await(2, TimeUnit.SECONDS));
            } else if (test == Case.TIMEOUT || test == Case.STOP_PAUSED) {
                if (test == Case.STOP_PAUSED) root.stop();
                root.getDone().get(6, TimeUnit.SECONDS);
                assertFalse(result(root));
                checkLive(root, false);
                for (int i = 0; i < expected; ++i) {
                    assertTrue(children.get(i).isStopped());
                    assertTrue(gates.get(i).cancelled.await(2, TimeUnit.SECONDS));
                    assertEquals(0, gates.get(i).finishes.get());
                }
                return expected;
            }
            return 0;
        }

        // 完成后追加监听，核对每项只补发一次且不遗留引用。
        private void checkFinished(TaskRunnable run, String path, int progress, boolean stopped) {
            assertTrue(run.isFinished());
            assertFalse(run.hasListeners());
            assertNull(TaskExecutionRegistry.get(run.getRunId()));
            assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
            assertEquals(progress, run.getProgress());
            assertEquals(stopped, run.isStopped());
            AtomicInteger late = new AtomicInteger();
            run.addListener(new ITaskListener() {
                @Override public void onFinish(TaskRunnable ignored) { late.incrementAndGet(); }
            });
            assertEquals(1, late.get());
            assertFalse(run.hasListeners());
        }

        private void run(Host host, boolean rust) throws Exception {
            SettingSaver.TASK_BRANCH_LIMIT.set(test == Case.LIMIT ? expected : 0);
            EngineOptions.configure(rust);
            host.trial = this;
            String path = rust ? "RUST_FRAMES" : "JAVA";
            long handles = RustCore.activeHandles();
            var before = EngineDiagnostics.snapshot();
            assertEquals(0, before.activeRuns());
            assertEquals(0, TaskExecutionRegistry.activeCount());
            assertEquals(0, BranchLimiter.runningTaskCount());
            long begin = SystemClock.uptimeMillis();
            TaskRunnable root = host.runTask(task, start, null, null);
            assertNotNull(root);
            try {
                int late = exercise(root);
                release();
                root.getDone().get(6, TimeUnit.SECONDS);
                for (TaskRunnable child : children) child.getDone().get(6, TimeUnit.SECONDS);
                long elapsed = SystemClock.uptimeMillis() - begin;
                if (test == Case.TIMEOUT) assertTrue(elapsed >= TIMEOUT_MS);
                boolean stopParent = test == Case.STOP_PAUSED;
                checkFinished(root, path, stopParent ? 1 : 2, stopParent);
                int stopped = 0;
                for (int i = 0; i < width; ++i) {
                    Gate gate = gates.get(i);
                    assertFalse(gate.expired);
                    assertEquals(i < expected ? 1 : 0, gate.reads.get());
                    assertEquals(i < expected ? 1 : 0, gate.finishes.get());
                    assertEquals(gate.inject, gate.failed);
                    if (i >= expected) continue;
                    boolean stopChild = switch (test) {
                        case EARLY -> i > 0;
                        case FAILURE -> i == 0;
                        case TIMEOUT, STOP_PAUSED -> true;
                        default -> false;
                    };
                    checkFinished(children.get(i), path, stopChild ? 1 : 2, stopChild);
                    if (children.get(i).isStopped()) stopped++;
                }
                var after = EngineDiagnostics.snapshot();
                assertEquals(before.fallbacks(), after.fallbacks());
                assertEquals(rust && test == Case.FAILURE ? 1 : 0, after.errors() - before.errors());
                assertEquals(rust ? expected + 1 : 0, after.nativeRuns() - before.nativeRuns());
                assertEquals(rust ? 0 : expected + 1, after.javaRuns() - before.javaRuns());
                assertEquals(before.activeRuns(), after.activeRuns());
                assertEquals(handles, RustCore.activeHandles());
                assertEquals(0, BranchLimiter.used(root));
                assertEquals(0, BranchLimiter.runningTaskCount());
                assertEquals(0, BranchMonitor.getRunning(parallel.getId()));
                assertEquals(0, TaskExecutionRegistry.activeCount());
                assertEquals(test == Case.RESUME || test == Case.EARLY, result(root));
                Bench.emit(new JSONObject().put("kind", "r18Branches").put("path", path)
                        .put("case", test.name()).put("branches", width).put("accepted", children.size())
                        .put("rejected", width - children.size()).put("stopped", stopped)
                        .put("late", late).put("rootStopped", root.isStopped()).put("rootSteps", root.getProgress())
                        .put("result", result(root)).put("errors", after.errors() - before.errors())
                        .put("registry", TaskExecutionRegistry.activeCount()).put("active", after.activeRuns())
                        .put("permits", BranchLimiter.used(root)).put("monitor", BranchMonitor.getRunning(parallel.getId()))
                        .put("handleDelta", RustCore.activeHandles() - handles).put("ms", elapsed));
            } finally {
                release();
                if (!root.isFinished()) root.stop();
                root.getDone().get(6, TimeUnit.SECONDS);
                for (TaskRunnable child : children) {
                    if (!child.isFinished()) child.stop();
                    child.getDone().get(6, TimeUnit.SECONDS);
                }
            }
        }
    }

    // 各案独立上报测试结果，任何失败均恢复隔离包原有分支上限并释放服务入口。
    private void compare(Case... cases) throws Exception {
        Bench.require("r18");
        MainApplication app = MainApplication.getInstance();
        assertNull(app.getService());
        int previous = SettingSaver.TASK_BRANCH_LIMIT.get();
        Host[] slot = new Host[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> slot[0] = new Host());
        Host host = slot[0];
        app.setService(host);
        try {
            for (Case test : cases)
                for (int n : new int[]{2, 4, 8})
                    for (boolean rust : new boolean[]{false, true})
                        new Trial(test, n).run(host, rust);
        } finally {
            app.setService(null);
            SettingSaver.TASK_BRANCH_LIMIT.set(previous);
            EngineOptions.configure(false);
        }
    }

    @Test public void admissionAndPause() throws Exception { compare(Case.RESUME, Case.LIMIT, Case.EARLY); }

    @Test public void parentEndsBeforeChildren() throws Exception { compare(Case.STOP_PAUSED, Case.TIMEOUT); }

    @Test public void failedBranchDoesNotCompleteParent() throws Exception { compare(Case.FAILURE); }
}
