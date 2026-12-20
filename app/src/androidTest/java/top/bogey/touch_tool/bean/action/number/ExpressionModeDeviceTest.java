package top.bogey.touch_tool.bean.action.number;

import static org.junit.Assert.*;

import net.objecthunter.exp4j.Expression;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinAutoPinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ExecutionTrace;
import top.bogey.touch_tool.service.TaskRunnable;

/** 真实动作差分和解析成本分别采集，不能用局部解析收益替代任务耗时。 */
public final class ExpressionModeDeviceTest {
    private static final String FORMULA = "sqrt(a^2+b^2)";
    private long handles;

    @Before public void setup() {
        Bench.require("r17");
        EngineOptions.configure(false);
        handles = RustCore.activeHandles();
    }

    @After public void close() {
        EngineOptions.configure(false);
        assertEquals(handles, RustCore.activeHandles());
    }

    private MathExpressionAction formula(Task task) {
        var action = new MathExpressionAction();
        task.addAction(action);
        action.getPins().get(0).getValue(PinAutoPinString.class).setValue(FORMULA);
        action.resetDynamicPins(task);
        assertEquals(2, action.getDynamicPins().size());
        return action;
    }

    // 成功、失败与变量改名都不能污染先前借出的表达式。
    @Test public void bindingAndInvalidation() {
        var f = formula(new Task());
        List<Pin> pins = f.getDynamicPins();
        var a = f.expression(FORMULA, pins, true).setVariable("a", 3).setVariable("b", 4);
        var b = f.expression(FORMULA, pins, true).setVariable("a", 5).setVariable("b", 12);
        assertEquals(13, b.evaluate(), 0);
        assertEquals(5, a.evaluate(), 0);
        assertEquals(-1, f.expression("a-b", pins, true).setVariable("a", 3).setVariable("b", 4).evaluate(), 0);
        assertThrows(IllegalArgumentException.class, () -> f.expression("a+(", pins, true));
        var text = f.getPins().get(0).getValue(PinAutoPinString.class);
        text.setValue(" \t\n");
        assertThrows(IllegalArgumentException.class, () -> f.calculate(null, f.getPins().get(1)));
        text.setValue("");
        f.calculate(null, f.getPins().get(1));
        pins.get(0).setTitle("c");
        assertThrows(IllegalArgumentException.class, () -> f.expression("a-b", pins, true));
        assertEquals(5, a.evaluate(), 0);
    }

    // 每轮重新绑定不同变量值，按双方完整输入校验总和及解析耗时。
    @Test public void parseCost() throws Exception {
        var f = formula(new Task());
        List<Pin> pins = f.getDynamicPins();
        for (int block = -2; block < 4; block++) {
            boolean cached = block == -1 || block == 1 || block == 2;
            double checksum = 0;
            int n = block < 0 ? 200 : 10000;
            long alloc = Bench.art("bytes-allocated");
            long begin = System.nanoTime();
            for (int i = 0; i < n; i++) {
                Expression expression = f.expression(FORMULA, pins, cached);
                checksum += expression.setVariable("a", 3 * i).setVariable("b", 4 * i).evaluate();
            }
            long elapsed = System.nanoTime() - begin;
            alloc = Bench.art("bytes-allocated") - alloc;
            assertEquals(5.0 * n * (n - 1) / 2, checksum, 0);
            if (block >= 0) Bench.emit(new JSONObject().put("kind", "expParse").put("block", block)
                    .put("reuse", cached).put("count", n).put("result", checksum)
                    .put("elapsedNs", elapsed).put("alloc", alloc));
        }
    }

    // 整任务包含建图后的运行副本、执行、回写与退出，预热后交错测量两条路径。
    @Test public void completeCost() throws Exception {
        int n = 500;
        Task task = new Task();
        var result = new Variable(new PinDouble());
        task.addVariable(result);
        var start = new ManualStartAction();
        var loop = new ForLoopAction();
        var condition = new IfConditionAction();
        var write = new SetVariableAction(result);
        for (Action a : List.of(start, loop, condition, write)) task.addAction(a);
        var f = formula(task);
        start.getExecutePin().mutualAddLink(task, loop.getInPin());
        loop.getPins().get(4).setValue(new PinInteger(n));
        loop.getOutPin().mutualAddLink(task, condition.getInPin());
        condition.getPins().get(2).setValue(new PinBoolean(true));
        condition.getOutPin().mutualAddLink(task, write.getInPin());
        loop.getPins().get(6).mutualAddLink(task, f.getDynamicPins().get(0));
        f.getDynamicPins().get(1).setValue(new PinDouble(4));
        f.getPins().get(1).mutualAddLink(task, write.getPinByUid(result.getId()));
        for (int block = -2; block < 10; block++) {
            for (int slot = 0; slot < 2; slot++) {
                boolean candidate = (block & 1) == slot;
                EngineOptions.configure(candidate);
                long alloc = Bench.art("bytes-allocated");
                long begin = System.nanoTime();
                var run = new TaskRunnable(task, start);
                run.setDebug(false);
                task.execute(run, start, ok -> assertTrue(ok));
                long elapsed = System.nanoTime() - begin;
                alloc = Bench.art("bytes-allocated") - alloc;
                assertFalse(run.isStopped());
                assertEquals(candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                assertEquals(1 + 2 * n, run.getProgress());
                double actual = ((PinDouble) run.getTask().getVariable(result.getId()).getSaveValue()).doubleValue();
                assertEquals(Math.sqrt(n * n + 16), actual, 1e-10);
                if (block >= 0) Bench.emit(new JSONObject().put("kind", "expComplete").put("block", block)
                        .put("path", run.getExecutionPath()).put("result", actual).put("steps", run.getProgress())
                        .put("elapsedNs", elapsed).put("alloc", alloc));
            }
        }
    }

    // 控制帧按原顺序每次向 Java 请求实际输入，公式文本与值在相同任务 ID 上分别变化。
    @Test public void taskAndVariableChanges() throws Exception {
        Task task = new Task();
        var result = new Variable(new PinDouble());
        task.addVariable(result);
        var start = new ManualStartAction();
        var loop = new ForLoopAction();
        var condition = new IfConditionAction();
        var write = new SetVariableAction(result);
        for (Action a : List.of(start, loop, condition, write)) task.addAction(a);
        var f = formula(task);
        start.getExecutePin().mutualAddLink(task, loop.getInPin());
        loop.getPins().get(4).setValue(new PinInteger(3));
        loop.getOutPin().mutualAddLink(task, condition.getInPin());
        condition.getPins().get(2).setValue(new PinBoolean(true));
        condition.getOutPin().mutualAddLink(task, write.getInPin());
        loop.getPins().get(6).mutualAddLink(task, f.getDynamicPins().get(0));
        f.getDynamicPins().get(1).setValue(new PinDouble(4));
        f.getPins().get(1).mutualAddLink(task, write.getPinByUid(result.getId()));
        for (String formula : List.of(FORMULA, "a-b", "a+(", FORMULA)) {
            f.getPins().get(0).getValue(PinAutoPinString.class).setValue(formula);
            boolean invalid = formula.equals("a+(");
            double expected = invalid ? 0 : formula.equals(FORMULA) ? 5 : -1;
            for (boolean candidate : new boolean[]{false, true}) {
                EngineOptions.configure(candidate);
                var run = new TaskRunnable(task, start);
                run.setDebug(false);
                var trace = run.enableExecutionTrace(64);
                task.execute(run, start, ok -> assertTrue(ok));
                assertFalse(run.isStopped());
                assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                assertEquals(7, run.getProgress());
                assertEquals(0, trace.dropped());
                assertEquals(invalid ? 3 : 6, trace.snapshot().stream()
                        .filter(e -> e.kind() == ExecutionTrace.Kind.EVALUATE).count());
                double actual = ((PinDouble) run.getTask().getVariable(result.getId()).getSaveValue()).doubleValue();
                assertEquals(expected, actual, 0);
                Bench.emit(new JSONObject().put("kind", "expTask").put("path", run.getExecutionPath())
                        .put("invalid", invalid).put("steps", run.getProgress()).put("result", actual));
            }
        }
    }
}
