package top.bogey.touch_tool.runtime.engine;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.bool.BooleanAndAction;
import top.bogey.touch_tool.bean.action.bool.BooleanNotAction;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.CheckNumberInValueArea;
import top.bogey.touch_tool.bean.action.number.NumberGreaterAction;
import top.bogey.touch_tool.bean.action.number.NumberToValueArea;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.TaskFrames;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 无 IF 的条件值直写。仅使用隔离任务局部变量，保存和非本地情形仅预检。 */
public class ConditionWriteDeviceTest {
    private LogSaver saver;
    private boolean javaLog, rustLog, diagnostics;
    private long handles;

    @Before public void setup() {
        Bench.require("conditions");
        javaLog = LogSaver.FAST_DETAIL_LOG;
        rustLog = LogSaver.FAST_RUST_DETAIL_LOG;
        handles = RustCore.activeHandles();
        diagnostics = RustCore.DIAGNOSTICS;
        saver = LogSaver.getInstance();
        RustCore.DIAGNOSTICS = true;
    }

    @After public void cleanup() {
        if (saver == null) return;
        EngineOptions.configure(false);
        RustCore.DIAGNOSTICS = diagnostics;
        saver.configureFastDetail(javaLog, rustLog);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 同一范围判断依次供两个写动作取值，最后一个写动作从工作副本读第一个布尔结果并反转。
    private static final class Graph {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final Variable range = new Variable(new PinValueArea()), first = new Variable(new PinBoolean());
        final Variable second = new Variable(new PinBoolean()), inverse = new Variable(new PinBoolean(true));
        final SetVariableAction a = new SetVariableAction(range), b = new SetVariableAction(first);
        final SetVariableAction c = new SetVariableAction(second), d = new SetVariableAction(inverse);
        final GetVariableAction read = new GetVariableAction(range), flag = new GetVariableAction(first);
        final NumberToValueArea area = new NumberToValueArea();
        final CheckNumberInValueArea check = new CheckNumberInValueArea();
        final BooleanNotAction not = new BooleanNotAction();

        Graph() {
            for (Variable v : List.of(range, first, second, inverse)) task.addVariable(v);
            for (Action action : List.of(start, a, b, c, d, read, flag, area, check, not)) task.addAction(action);
            Pin previous = start.getExecutePin();
            for (SetVariableAction set : List.of(a, b, c, d)) {
                previous.mutualAddLink(task, set.getInPin());
                previous = set.getOutPin();
            }
            area.getPins().get(0).setValue(new PinDouble(7));
            area.getPins().get(1).setValue(new PinDouble(-2));
            check.getPins().get(1).setValue(new PinDouble(7));
            area.getPins().get(2).mutualAddLink(task, a.getPins().get(2));
            read.getPins().get(0).mutualAddLink(task, check.getPins().get(0));
            check.getPins().get(2).mutualAddLink(task, b.getPins().get(2));
            check.getPins().get(2).mutualAddLink(task, c.getPins().get(2));
            flag.getPins().get(0).mutualAddLink(task, not.getPins().get(0));
            not.getPins().get(1).mutualAddLink(task, d.getPins().get(2));
        }
    }

    // 核对完整动作树和所有可见求值子节点，停止时只允许看到已交付的两项写入。
    private static void logs(Graph g, LogSave save, boolean stopped) {
        save.drain();
        assertTrue(save.livePath().isEmpty());
        assertEquals(0, save.detailStats()[7]);
        assertEquals(stopped ? 3 : 5, save.getLogCount());
        List<Action> roots = List.of(g.start, g.a, g.b, g.c, g.d);
        List<List<Action>> children = List.of(List.of(), List.of(g.area), List.of(g.read, g.check),
                List.of(g.read, g.check), List.of(g.flag, g.not));
        for (int i = 0; i < save.getLogCount(); i++) {
            var log = save.getLog(Integer.toString(i + 1));
            assertEquals(roots.get(i).getId(), ((ActionLog) log.getLogObject()).getActionId());
            var rows = log.childrenFrom(0);
            assertEquals(children.get(i).size(), rows.size());
            for (int j = 0; j < rows.size(); j++) {
                var value = (ActionLog) save.getLog(rows.get(j)).getLogObject();
                assertEquals(children.get(i).get(j).getId(), value.getActionId());
            }
        }
    }

    @Test public void writesAndStop() throws Exception {
        Graph g = new Graph();
        for (boolean stopped : new boolean[]{false, true}) {
            for (boolean debug : new boolean[]{false, true}) {
                List<String> expected = null;
                for (boolean candidate : new boolean[]{false, true}) {
                    EngineOptions.configure(candidate);
                    saver.configureFastDetail(false, candidate);
                    saver.clearLog(g.task.getId());
                    try {
                        TaskRunnable run = new TaskRunnable(g.task, g.start) {
                            @Override public void traceWrite(Action action) {
                                super.traceWrite(action);
                                if (stopped && action.getId().equals(g.b.getId())) stop();
                            }
                        };
                        run.setDebug(debug);
                        var trace = run.enableExecutionTrace(64);
                        long before = RustCore.jniCalls();
                        g.task.execute(run, g.start, ok -> assertTrue(ok));
                        long jni = RustCore.jniCalls() - before;
                        assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                        assertEquals(stopped, run.isCurrentInterrupt());
                        assertEquals(stopped ? 2 : 4, run.getProgress());
                        assertEquals(0, trace.dropped());
                        List<String> events = new ArrayList<>();
                        for (var event : trace.snapshot()) events.add(event.kind() + "/" + event.action());
                        if (!candidate) expected = events;
                        else assertEquals(expected, events);
                        assertEquals(2 + 3 * run.getProgress() + (stopped ? 3 : 7), events.size());
                        Task copy = run.getTask();
                        var range = (PinValueArea) copy.getVariable(g.range.getId()).getSaveValue();
                        assertEquals(-2, range.getMin());
                        assertEquals(7, range.getMax());
                        var first = (PinBoolean) copy.getVariable(g.first.getId()).getSaveValue();
                        var second = (PinBoolean) copy.getVariable(g.second.getId()).getSaveValue();
                        assertNotSame(first, second);
                        assertTrue(first.getValue());
                        assertEquals(!stopped, second.getValue());
                        assertEquals(stopped, ((PinBoolean) copy.getVariable(g.inverse.getId()).getSaveValue()).getValue());
                        assertFalse(((PinBoolean) g.first.getSaveValue()).getValue());
                        assertEquals(0, ((PinValueArea) g.range.getSaveValue()).packedEndpoints());
                        if (debug) logs(g, saver.getLogSave(g.task.getId()), stopped);
                        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
                        assertEquals(handles, RustCore.activeHandles());
                        Bench.emit(new JSONObject().put("kind", "conditionWrites").put("path", run.getExecutionPath())
                                .put("stopped", stopped).put("debug", debug).put("steps", run.getProgress())
                                .put("events", events.size()).put("jni", jni));
                    } finally {
                        saver.clearLog(g.task.getId());
                    }
                }
            }
        }
    }

    // 单层判断和组合也可直接写入。第二项指向同一个取值源，通过短路次数核实未提前计算。
    @Test public void comparisonAndGate() {
        Task task = new Task();
        ManualStartAction start = new ManualStartAction();
        Variable first = new Variable(new PinBoolean()), second = new Variable(new PinBoolean());
        task.addVariable(first);
        task.addVariable(second);
        NumberGreaterAction compare = new NumberGreaterAction();
        BooleanAndAction gate = new BooleanAndAction();
        SetVariableAction a = new SetVariableAction(first), b = new SetVariableAction(second);
        for (Action action : List.of(start, compare, gate, a, b)) task.addAction(action);
        start.getExecutePin().mutualAddLink(task, a.getInPin());
        a.getOutPin().mutualAddLink(task, b.getInPin());
        compare.getPins().get(0).setValue(new PinDouble(1));
        compare.getPins().get(3).mutualAddLink(task, a.getPins().get(2));
        compare.getPins().get(3).mutualAddLink(task, gate.getPins().get(1));
        gate.getPins().get(5).mutualAddLink(task, b.getPins().get(2));
        for (boolean stop : new boolean[]{false, true}) {
            gate.getPins().get(4).setValue(new PinBoolean(stop));
            for (boolean candidate : new boolean[]{false, true}) {
                EngineOptions.configure(candidate);
                List<String> read = new ArrayList<>();
                TaskRunnable run = new TaskRunnable(task, start) {
                    @Override public void addCalculateProgress(Action action) {
                        super.addCalculateProgress(action);
                        read.add(action.getId());
                    }
                };
                run.setDebug(false);
                task.execute(run, start, ok -> assertTrue(ok));
                assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                assertEquals(stop ? List.of(compare.getId(), gate.getId())
                        : List.of(compare.getId(), compare.getId(), gate.getId()), read);
                assertTrue(((PinBoolean) run.getTask().getVariable(first.getId()).getSaveValue()).getValue());
                assertFalse(((PinBoolean) run.getTask().getVariable(second.getId()).getSaveValue()).getValue());
            }
        }
    }

    // 仅调用入口预检，拒绝样本绝不执行、查询全局变量或触发持久化。
    private static void reject(Consumer<Graph> edit) {
        Graph g = new Graph();
        edit.accept(g);
        TaskRunnable run = new TaskRunnable(g.task, g.start);
        assertNull(TaskFrames.prepare(g.task, run, g.start, (copy, id, table, first) -> {
            throw new AssertionError("不支持的图进入原生编译");
        }));
        assertEquals(0, run.getProgress());
    }

    @Test public void rejectedBeforeEffects() {
        reject(g -> g.task.removeVariable(g.inverse.getId()));
        reject(g -> g.read.getPins().get(0).setUid("unknown"));
        reject(g -> g.d.getPins().get(2).setUid("unknown"));
        reject(g -> g.d.getPins().get(3).setValue(new PinBoolean(true)));
        reject(g -> g.first.setSaveValue(null));
        reject(g -> g.d.getPins().get(2).setValue(null));
        reject(g -> g.d.getPins().get(3).setValue(null));
        reject(g -> g.start.getExecutePin().clearLinks(g.task));
        reject(g -> g.b.getOutPin().clearLinks(g.task));
        // 断开后同型常量允许本地直写，异型常量必须在第一笔写入前拒绝。
        reject(g -> {
            Pin value = g.c.getPins().get(2);
            value.clearLinks(g.task);
            value.setValue(new PinDouble(1));
        });
        reject(g -> g.task.addAction(new ForLoopAction()));
        reject(g -> g.task.addAction(new GetVariableAction(new Variable(new PinBoolean()))));
        reject(g -> g.task.addAction(new BooleanNotAction() {}));
        reject(g -> g.d.getOutPin().mutualAddLink(g.task, g.a.getInPin()));
    }
}
