package top.bogey.touch_tool.runtime.engine;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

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
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

public class EngineComputeDeviceTest {
    @Before public void enable() { Bench.require("engine"); }
    @After public void release() { EngineOptions.configure(false); }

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

    @Test public void arithmeticBoundaries() {
        for (NumberAction op : List.of(new NumberSubAction(), new NumberMulAction(), new NumberModAction(),
                new NumberDivAction())) {
            Task task = program(-3, 0, 1, op);
            assertEquals(run(task, false), run(task, true));
        }
    }
}
