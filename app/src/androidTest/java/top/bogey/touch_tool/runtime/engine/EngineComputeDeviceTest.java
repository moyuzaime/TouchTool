package top.bogey.touch_tool.runtime.engine;

import android.os.Handler;
import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.NumberAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.number.NumberDivAction;
import top.bogey.touch_tool.bean.action.number.NumberModAction;
import top.bogey.touch_tool.bean.action.number.NumberMulAction;
import top.bogey.touch_tool.bean.action.number.NumberSubAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.bean.task.VariableChangeBus;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustError;
import top.bogey.touch_tool.runtime.nativecore.RustVm;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

public class EngineComputeDeviceTest {
    @Before public void enable() { Bench.require("engine"); }
    @After public void release() { EngineOptions.configure(false); }

    // 原投递与两个独立实例轮换。每条消息后在同一主队列读取值，覆盖关闭引擎后已排队的事件。
    @Test public void interleavedNotifications() throws Exception {
        Handler main = new Handler(Looper.getMainLooper());
        var a = new VariableChangeBus.Publisher("a");
        var b = new VariableChangeBus.Publisher("b");
        List<TaskInfoSummary.VariableChangeInfo> observed = new ArrayList<>(), expected = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        EngineOptions.configure(true);
        for (int i = 0; i < 300; i++) {
            String value = i == 42 ? null : "数值 " + i;
            String id = switch (i % 3) { case 0 -> "a"; case 1 -> "b"; default -> "direct"; };
            expected.add(new TaskInfoSummary.VariableChangeInfo(id, value));
            if (i % 3 == 0) a.send(value);
            else if (i % 3 == 1) b.send(value);
            else VariableChangeBus.notify(id, value);
            assertTrue(main.post(() -> observed.add(TaskInfoSummary.getInstance().getVariableChangeInfo())));
        }
        EngineOptions.configure(false);
        assertTrue(main.post(done::countDown));
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(expected, observed);
    }

    // 真实的 FOR → 写 i → 写累加值，变量分别用整数和双精度。通过真实针脚 UID 绑定。
    static Task program(int first, int end, int step, NumberAction arithmetic) {
        Task task = new Task();
        Variable i = new Variable(new PinInteger());
        Variable sum = new Variable(new PinDouble(3.0));
        task.addVariable(i);
        task.addVariable(sum);
        ManualStartAction entry = new ManualStartAction();
        ForLoopAction loop = new ForLoopAction();
        SetVariableAction setI = new SetVariableAction(i), setSum = new SetVariableAction(sum);
        GetVariableAction getI = new GetVariableAction(i), getSum = new GetVariableAction(sum);
        for (Action action : List.of(entry, loop, setI, setSum, getI, getSum, arithmetic)) task.addAction(action);
        entry.getExecutePin().mutualAddLink(task, loop.getInPin());
        loop.getOutPin().mutualAddLink(task, setI.getInPin());
        loop.getPins().get(3).setValue(new PinInteger(first));
        loop.getPins().get(4).setValue(new PinInteger(end));
        loop.getPins().get(5).setValue(new PinInteger(step));
        loop.getPins().get(6).mutualAddLink(task, setI.getPinByUid(i.getId()));
        setI.getOutPin().mutualAddLink(task, setSum.getInPin());
        getSum.getPins().get(0).mutualAddLink(task, arithmetic.getPins().get(0));
        getI.getPins().get(0).mutualAddLink(task, arithmetic.getPins().get(1));
        arithmetic.getPins().get(2).mutualAddLink(task, setSum.getPinByUid(sum.getId()));
        return task;
    }

    private record Result(int steps, int current, int i, long raw, long previous, int readI) { }

    private Result run(Task task, boolean nativePath) {
        EngineOptions.configure(nativePath);
        ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
        TaskRunnable run = new TaskRunnable(task, entry);
        run.setDebug(false);
        long before = EngineDiagnostics.snapshot().nativeRuns();
        task.execute(run, entry, success -> assertTrue(success));
        assertEquals(EngineDiagnostics.lastFallback(), before + (nativePath ? 1 : 0), EngineDiagnostics.snapshot().nativeRuns());
        Task copy = run.getTask();
        assertEquals(3.0, ((PinDouble) task.getVariables().get(1).getSaveValue()).doubleValue(), 0);
        return new Result(run.getProgress(),
                copy.getActions().get(1).getPins().get(6).getValue(PinInteger.class).intValue(),
                ((PinInteger) copy.getVariables().get(0).getSaveValue()).intValue(),
                Double.doubleToRawLongBits(((PinDouble) copy.getVariables().get(1).getSaveValue()).doubleValue()),
                Double.doubleToRawLongBits(copy.getActions().get(5).getPins().get(0).getValue(PinDouble.class).doubleValue()),
                copy.getActions().get(4).getPins().get(0).getValue(PinInteger.class).intValue());
    }

    // 逐项对照当前设备设置下的原格式，交替传入整数及不同数量级的浮点值。
    @Test public void notificationText() {
        NotificationText text = new NotificationText();
        for (int pass = 0; pass < 3; pass++) {
            for (double number : new double[]{0, -0.0, .00005, -.00005, 4.99999, 0.12345, -0.12345,
                    Double.MIN_VALUE, Double.MAX_VALUE, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
                PinDouble value = new PinDouble(number);
                assertEquals(value.toString(), text.format(value));
                PinInteger whole = new PinInteger((int) number);
                assertEquals(whole.toString(), text.format(whole));
            }
        }
    }

    // 两个运行借用同一计划。相同长度可复用，公开副本、嵌套运行和缩短的末批均不可互相覆盖。
    @Test public void traceOwnership() {
        EngineOptions.configure(true);
        long handles = RustCore.activeHandles();
        Task task = program(1, 4, 1, new NumberAddAction());
        try (var plan = TaskSnapshot.capture(task).program().compile();
             var run = RustVm.start(plan, 0);
             var peer = RustVm.start(plan, 0)) {
            long[][] first = new long[2][];
            List<Integer> lengths = new ArrayList<>(), peerStatuses = new ArrayList<>();
            var other = new RustVm.TraceReader(peer, (event, batch) -> {
                peerStatuses.add(event.status());
                assertNotSame(first[0], batch);
                if (event.status() == RustVm.YIELD) assertArrayEquals(first[1], batch);
                else {
                    assertEquals(RustVm.STOPPED, event.status());
                    assertEquals(0, batch.length);
                }
            });
            RustVm.TraceReader[] reader = new RustVm.TraceReader[1];
            reader[0] = new RustVm.TraceReader(run, (event, batch) -> {
                assertThrows(IllegalStateException.class, () -> reader[0].advance(4));
                lengths.add(batch.length);
                if (event.steps() == 4) {
                    first[0] = batch; // 仅记录数组身份，跨批读取用独立副本。
                    first[1] = RustVm.trace(run);
                    assertNotSame(first[0], first[1]);
                    assertArrayEquals(first[1], batch);
                } else if (event.steps() == 8) {
                    assertSame(first[0], batch);
                    assertEquals(3, batch[0]);
                    other.advance(4);
                    assertArrayEquals(RustVm.trace(run), batch);
                    assertEquals(1, first[1][0]);
                } else {
                    assertNotSame(first[0], batch);
                    assertEquals(RustVm.END, event.status());
                    assertEquals(9, event.steps());
                    assertArrayEquals(new long[]{3, 1, Double.doubleToRawLongBits(13), 4}, batch);
                }
            });
            for (int i = 0; i < 3; i++) reader[0].advance(4);
            assertEquals(List.of(16, 16, 4), lengths);
            assertThrows(IllegalStateException.class, () -> reader[0].advance(4));
            RustVm.signal(peer, RustVm.STOP);
            other.advance(4);
            assertEquals(List.of(RustVm.YIELD, RustVm.STOPPED), peerStatuses);
            assertThrows(IllegalStateException.class, () -> other.advance(4));
        }
        assertEquals(handles, RustCore.activeHandles());
    }

    // 业务提交抛错或运行已被关闭时，禁止跳过失败批次或把上一次的轨迹重新投递。
    @Test public void traceFailure() {
        EngineOptions.configure(true);
        long handles = RustCore.activeHandles();
        Task task = program(1, 4, 1, new NumberAddAction());
        List<Long> steps = new ArrayList<>();
        RustVm.TraceReader stale;
        try (var plan = TaskSnapshot.capture(task).program().compile();
             var run = RustVm.start(plan, 0);
             var peer = RustVm.start(plan, 0)) {
            var reader = new RustVm.TraceReader(run, (event, batch) -> {
                steps.add(event.steps());
                if (event.steps() == 4) throw new IllegalArgumentException("提交失败");
            });
            reader.advance(2);
            assertThrows(IllegalArgumentException.class, () -> reader.advance(2));
            assertThrows(IllegalStateException.class, () -> reader.advance(2));
            stale = new RustVm.TraceReader(peer, (event, batch) -> steps.add(event.steps()));
            stale.advance(2);
        }
        assertEquals(RustError.STALE, assertThrows(RustError.class, () -> stale.advance(2)).code());
        assertEquals(List.of(2L, 4L, 2L), steps);
        assertEquals(handles, RustCore.activeHandles());
    }

    @Test public void mixedLoop() {
        for (int[] range : new int[][]{{1, 100, 1}, {7, -3, -2}, {-3, 5, 0}}) {
            Task task = program(range[0], range[1], range[2], new NumberAddAction());
            Result expected = run(task, false);
            assertEquals(expected, run(task, true));
        }
    }

    // 额外动态输入紧跟结果针脚，顺序改变会影响大数抵消时的浮点舍入。
    @Test public void dynamicInputOrder() {
        NumberAddAction add = new NumberAddAction();
        Task task = program(1, 1, 1, add);
        add.addPin(3, new Pin(new PinDouble(1e20), 0, false, true));
        add.addPin(4, new Pin(new PinDouble(-1e20), 0, false, true));
        add.addPin(5, new Pin(new PinDouble(2.5), 0, false, true));
        Result first = run(task, false);
        assertEquals(first, run(task, true));
        var order = new java.util.ArrayList<>(add.getPins());
        java.util.Collections.swap(order, 4, 5);
        add.reorderPins(order);
        Result second = run(task, false);
        assertNotEquals(first.raw(), second.raw());
        assertEquals(second, run(task, true));
    }

    // 有限输入相乘溢出。Java 在结果复制时拒绝无穷值，已发布的输出和此前赋值必须保留。
    @Test public void nonFiniteResults() {
        NumberMulAction mul = new NumberMulAction();
        Task task = program(2, 4, 1, mul);
        mul.addPin(3, new Pin(new PinDouble(Double.MAX_VALUE), 0, false, true));
        ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
        for (boolean nativePath : new boolean[]{false, true}) {
            EngineOptions.configure(nativePath);
            TaskRunnable run = new TaskRunnable(task, entry);
            run.setDebug(false);
            try {
                task.execute(run, entry, success -> assertTrue(success));
                fail("无穷结果不应成功写回");
            } catch (RuntimeException failure) {
                assertEquals(nativePath ? "RUST_COMPUTE" : "JAVA", run.getExecutionPath());
                if (nativePath) {
                    assertTrue(failure.getMessage().contains("module=touch-runtime"));
                    assertTrue(failure.getMessage().contains("task=" + task.getId()));
                    assertTrue(failure.getMessage().contains(mul.getId()));
                    assertTrue(failure.getMessage().contains(mul.getPins().get(2).getId()));
                }
                assertTrue((nativePath ? failure.getCause() : failure) instanceof IllegalArgumentException);
                assertEquals(3, run.getProgress());
                assertEquals(3, saved(run.getTask()), 0);
                assertEquals(2, ((PinInteger) run.getTask().getVariables().get(0).getSaveValue()).intValue());
                Pin result = run.getTask().getAction(mul.getId()).getPins().get(2);
                assertEquals(Double.POSITIVE_INFINITY, result.getValue(PinDouble.class).doubleValue(), 0);
            }
        }
    }

    // 首批 Rust 已经算好，Java 仍须逐步响应暂停和停止，不能把未交付的轨迹写回工作副本。
    @Test public void isolatedMidBatchPauseEditAndStop() throws Exception {
        EngineOptions.configure(true);
        long handles = RustCore.activeHandles();
        Task task = program(1, 1000, 1, new NumberAddAction());
        ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
        CountDownLatch first = new CountDownLatch(1), second = new CountDownLatch(1);
        TaskRunnable paused = new TaskRunnable(task, entry) {
            @Override public void addExecuteProgress(Action action) {
                if (getProgress() == 2 || getProgress() == 10) {
                    forcePause();
                    (getProgress() == 2 ? first : second).countDown();
                }
                super.addExecuteProgress(action);
            }
        };
        paused.setDebug(false);
        var before = EngineDiagnostics.snapshot();
        Thread worker = new Thread(paused);
        worker.start();
        try {
            assertTrue(first.await(5, TimeUnit.SECONDS));
            assertEquals("RUST_COMPUTE", paused.getExecutionPath());
            assertFalse(second.await(100, TimeUnit.MILLISECONDS));
            TaskRunnable peer = new TaskRunnable(task, entry);
            peer.setDebug(false);
            peer.run();
            assertEquals("RUST_COMPUTE", peer.getExecutionPath());
            assertEquals(2001, peer.getProgress());
            assertEquals(before.planHits() + 1, EngineDiagnostics.snapshot().planHits());
            assertNotSame(peer.getTask(), paused.getTask());
            assertEquals(500503, saved(peer.getTask()), 0);
            assertEquals(3, saved(paused.getTask()), 0);
            assertEquals(3, saved(task), 0);
            task.getActions().get(1).getPins().get(4).setValue(new PinInteger(2));
            TaskRunnable edited = new TaskRunnable(task, entry);
            edited.setDebug(false);
            edited.run();
            assertEquals("RUST_COMPUTE", edited.getExecutionPath());
            assertEquals(5, edited.getProgress());
            assertEquals(6, saved(edited.getTask()), 0);
            assertEquals(before.compiles() + 2, EngineDiagnostics.snapshot().compiles());
            EngineOptions.trim();
            EngineOptions.configure(false);
            paused.forceResume();
            assertTrue(second.await(5, TimeUnit.SECONDS));
            paused.stop();
            worker.join(3000);
            assertFalse(worker.isAlive());
            assertTrue(paused.isStopped());
            assertEquals(11, paused.getProgress());
            assertEquals(18, saved(paused.getTask()), 0);
            assertEquals(3, saved(task), 0);
            assertEquals(handles, RustCore.activeHandles());
            assertEquals(before.activeRuns(), EngineDiagnostics.snapshot().activeRuns());
            assertEquals(before.errors(), EngineDiagnostics.snapshot().errors());
        } finally {
            if (worker.isAlive()) {
                paused.stop();
                worker.interrupt();
                worker.join(3000);
            }
        }
    }

    // 只读本次运行的局部结果，避免把存档默认值当作计算结果。
    private static double saved(Task task) {
        return ((PinDouble) task.getVariables().get(1).getSaveValue()).doubleValue();
    }

    @Test public void arithmeticBoundaries() {
        for (NumberAction op : List.of(new NumberSubAction(), new NumberMulAction(), new NumberModAction(),
                new NumberDivAction())) {
            Task task = program(-3, 0, 1, op);
            assertEquals(run(task, false), run(task, true));
        }
    }
}
