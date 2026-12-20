package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.NumberToIntegerAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ExecutionTrace;
import top.bogey.touch_tool.service.TaskRunnable;

/** 同一组 ID 连续编辑，保留 Java 原选择对象，与生产快照分开验证。 */
public final class RoundingModeDeviceTest {
    private long handles;

    @Before public void setup() {
        Bench.require("r17");
        EngineOptions.configure(false);
        handles = RustCore.activeHandles();
    }

    @After public void cleanup() {
        EngineOptions.configure(false);
        assertEquals(handles, RustCore.activeHandles());
    }

    private static final class Graph {
        final Task task = new Task();
        final Variable output = new Variable(new PinInteger());
        final ManualStartAction start = new ManualStartAction();
        final NumberToIntegerAction round = new NumberToIntegerAction();
        final PinSingleSelect mode = round.getPins().get(1).getValue(PinSingleSelect.class);

        Graph() {
            var loop = new ForLoopAction();
            var write = new SetVariableAction(output);
            task.addVariable(output);
            for (Action a : List.of(start, loop, round, write)) task.addAction(a);
            start.getExecutePin().mutualAddLink(task, loop.getInPin());
            loop.getPins().get(4).setValue(new PinInteger(1));
            loop.getOutPin().mutualAddLink(task, write.getInPin());
            round.getPins().get(0).setValue(new PinDouble(-1.75));
            round.getPins().get(2).mutualAddLink(task, write.getPinByUid(output.getId()));
        }

        // 本次求值的可见结果、输入选择和写入通知源都要来自本次副本。
        void check(String path, int index, int expected, boolean hit) throws Exception {
            var run = new TaskRunnable(task, start);
            run.setDebug(false);
            var trace = run.enableExecutionTrace(32);
            var before = EngineDiagnostics.snapshot();
            task.execute(run, start, ok -> assertTrue(ok));
            var after = EngineDiagnostics.snapshot();
            assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
            assertEquals(2, run.getProgress());
            assertFalse(run.isStopped());
            assertEquals(hit ? 1 : 0, after.planHits() - before.planHits());
            assertEquals(path.equals("RUST_COMPUTE") && !hit ? 1 : 0, after.compiles() - before.compiles());
            assertEquals(expected, ((PinInteger) run.getTask().getVariable(output.getId()).getSaveValue()).intValue());
            var pins = run.getTask().getAction(round.getId()).getPins();
            assertEquals(expected, pins.get(2).getValue(PinInteger.class).intValue());
            assertEquals(index, pins.get(1).getValue(PinSingleSelect.class).getIndex());
            assertNotSame(mode, pins.get(1).getValue());
            assertEquals(0, trace.dropped());
            assertEquals(1, trace.snapshot().stream().filter(e -> e.kind() == ExecutionTrace.Kind.WRITE).count());
            long evaluations = trace.snapshot().stream().filter(e -> e.kind() == ExecutionTrace.Kind.EVALUATE).count();
            assertEquals(round.getPins().get(1).isLinked() ? 2 : 1, evaluations);
            Bench.emit(new JSONObject().put("kind", "roundMode").put("index", index).put("path", path)
                    .put("value", expected).put("hit", hit).put("evaluations", evaluations));
        }
    }

    @Test public void modeChangesInvalidateSameTask() throws Exception {
        var graph = new Graph();
        for (int i = 0; i < 3; i++) {
            graph.mode.setIndex(i);
            graph.check("JAVA", i, i == 1 ? -1 : -2, false);
        }
        EngineOptions.configure(true);
        for (int i : new int[]{0, 1, 2, 0}) {
            graph.mode.setIndex(i);
            graph.check("RUST_COMPUTE", i, i == 1 ? -1 : -2, false);
            graph.check("RUST_COMPUTE", i, i == 1 ? -1 : -2, true);
            assertEquals(i, graph.mode.getIndex());
        }
    }

    @Test public void linkedModeEvaluatesBeforeWriteOnJava() throws Exception {
        var graph = new Graph();
        var variable = new Variable(new PinSingleSelect(R.array.to_int_type, 1));
        graph.task.addVariable(variable);
        var read = new GetVariableAction(variable);
        graph.task.addAction(read);
        read.getPins().get(0).mutualAddLink(graph.task, graph.round.getPins().get(1));
        assertTrue(graph.round.getPins().get(1).isLinked());
        graph.check("JAVA", 1, -1, false);
        EngineOptions.configure(true);
        graph.check("JAVA_FALLBACK", 1, -1, false);
    }
}
