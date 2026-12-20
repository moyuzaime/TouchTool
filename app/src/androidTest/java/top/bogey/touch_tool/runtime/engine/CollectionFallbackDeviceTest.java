package top.bogey.touch_tool.runtime.engine;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.list.ListForeachAction;
import top.bogey.touch_tool.bean.action.list.ListRemoveAction;
import top.bogey.touch_tool.bean.action.list.ListSortAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.map.MapForeachAction;
import top.bogey.touch_tool.bean.action.map.MapRemoveAction;
import top.bogey.touch_tool.bean.action.map.MapSetAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberModAction;
import top.bogey.touch_tool.bean.action.number.NumberSubAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 排序及遍历交给 Java。逐例核实未开始任何原生执行、回退原因和运行副本的最终状态。 */
public final class CollectionFallbackDeviceTest {
    private enum Case { STABLE_SORT, LIST_REMOVE, LIST_STOP, MAP_REPLACE, MAP_STOP, MAP_REMOVE }

    private static final List<Integer> SORT = List.of(21, 12, 11, 22, 10, 21, 32, 31, 20);
    private static final List<Integer> VALUES = List.of(10, 20, 30, 40, 50);
    private static final List<Integer> KEYS = List.of(3, 1, 5, 2, 4);

    private static DelayAction marker() {
        DelayAction action = new DelayAction();
        action.getDelay().setValue(new PinValueArea(0, 0));
        return action;
    }

    private static final class Graph {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final DelayAction tick = marker(), done = marker();
        final Variable source;
        final ExecuteAction main;
        final Case test;
        final boolean map, stop;

        Graph(Case test) {
            this.test = test;
            stop = test == Case.LIST_STOP || test == Case.MAP_STOP;
            map = test == Case.MAP_REPLACE || test == Case.MAP_STOP || test == Case.MAP_REMOVE;
            if (map) {
                source = new Variable(new PinMap(new PinInteger(), new PinInteger()));
                for (int k : KEYS) ((PinMap) source.getSaveValue()).put(new PinInteger(k), new PinInteger(10 * k));
                main = new MapForeachAction();
            } else {
                source = new Variable(new PinList(new PinInteger()));
                for (int v : test == Case.STABLE_SORT ? SORT : VALUES)
                    ((PinList) source.getSaveValue()).add(new PinInteger(v));
                main = test == Case.STABLE_SORT ? new ListSortAction() : new ListForeachAction();
            }
            task.addVariable(source);
            IfConditionAction begin = new IfConditionAction();
            begin.getPins().get(2).setValue(new PinBoolean(true));
            GetVariableAction read = new GetVariableAction(source);
            for (Action a : List.of(start, begin, read, main, tick, done)) task.addAction(a);
            start.getExecutePin().mutualAddLink(task, begin.getInPin());
            begin.getOutPin().mutualAddLink(task, main.getInPin());
            Pin input = read.getPins().get(0);
            input.mutualAddLink(task, main.getPins().get(test == Case.STABLE_SORT ? 2 : 3));
            if (test == Case.STABLE_SORT) sort();
            else traverse(input);
        }

        // 通过取模和相减两种真实卡片比较个位数。排序卡的执行出口与比较出口分别计数。
        private void sort() {
            NumberSubAction compare = new NumberSubAction();
            task.addAction(compare);
            for (int i = 0; i < 2; i++) {
                NumberModAction mod = new NumberModAction();
                task.addAction(mod);
                main.getPins().get(4 + i).mutualAddLink(task, mod.getPins().get(0));
                mod.getPins().get(1).setValue(new PinDouble(10));
                mod.getPins().get(2).mutualAddLink(task, compare.getPins().get(i));
            }
            compare.getPins().get(2).mutualAddLink(task, main.getPins().get(3));
            main.getPins().get(6).mutualAddLink(task, tick.getInPin());
            main.getOutPin().mutualAddLink(task, done.getInPin());
        }

        // 列表按实时下标删除，字典分别覆盖已有值、删除当前键。第二次写入结束后可触发停止。
        private void traverse(Pin input) {
            ExecuteAction change = !map ? new ListRemoveAction()
                    : test == Case.MAP_REMOVE ? new MapRemoveAction() : new MapSetAction();
            task.addAction(change);
            main.getOutPin().mutualAddLink(task, change.getInPin());
            input.mutualAddLink(task, change.getPins().get(2));
            Pin key = main.getPins().get(map ? 4 : 5);
            key.mutualAddLink(task, change.getPins().get(3));
            if (change instanceof MapSetAction) key.mutualAddLink(task, change.getPins().get(4));
            change.getOutPin().mutualAddLink(task, tick.getInPin());
            main.getPins().get(6).mutualAddLink(task, done.getInPin());
        }
    }

    private static final class Trace implements ITaskListener {
        final Graph graph;
        final List<Integer> visited = new ArrayList<>();
        final List<PinObject> original = new ArrayList<>();
        int ticks, completed, finishes, decisions;

        Trace(Graph graph) { this.graph = graph; }

        // 记录实际访问到的元素，不从最终内容倒推遍历次数。
        @Override public void onExecute(TaskRunnable run, Action action, int progress) {
            if (action instanceof ListSortAction)
                original.addAll((PinList) run.getTask().getVariable(graph.source.getId()).getSaveValue());
            if (action.getId().equals(graph.done.getId())) completed++;
            if (!action.getId().equals(graph.tick.getId())) return;
            ticks++;
            if (graph.test != Case.STABLE_SORT) {
                Pin pin = run.getTask().getAction(graph.main.getId()).getPins().get(graph.map ? 5 : 4);
                visited.add(pin.getValue(PinInteger.class).intValue());
            }
            if (graph.stop && ticks == 2) run.stop();
        }

        @Override public void onCalculate(TaskRunnable run, Action action) {
            if (action instanceof NumberSubAction) decisions++;
        }

        @Override public void onFinish(TaskRunnable run) { finishes++; }

        // 同一个比较键包含值不同的元素和两个值完全相同的元素，按排序前引用验证稳定性。
        List<Integer> verify(TaskRunnable run) {
            PinObject value = run.getTask().getVariable(graph.source.getId()).getSaveValue();
            assertNotSame(graph.source.getSaveValue(), value);
            List<Integer> actual = new ArrayList<>();
            if (graph.map) {
                PinMap entries = (PinMap) value;
                List<Integer> keys = new ArrayList<>();
                for (var e : entries.entrySet()) {
                    keys.add(((PinInteger) e.getKey()).intValue());
                    actual.add(((PinInteger) e.getValue()).intValue());
                }
                assertEquals(graph.test == Case.MAP_REMOVE ? KEYS.subList(1, KEYS.size()) : KEYS, keys);
                assertEquals(graph.stop ? 2 : graph.test == Case.MAP_REMOVE ? 1 : 5, ticks);
                assertEquals(List.of(30, 10, 50, 20, 40).subList(0, ticks), visited);
                assertEquals(switch (graph.test) {
                    case MAP_REPLACE -> KEYS;
                    case MAP_STOP -> List.of(3, 1, 50, 20, 40);
                    case MAP_REMOVE -> List.of(10, 50, 20, 40);
                    default -> throw new AssertionError();
                }, actual);
                PinMap source = (PinMap) graph.source.getSaveValue();
                assertEquals(KEYS.size(), source.size());
                for (int k : KEYS) assertEquals(10 * k, ((PinInteger) source.get(new PinInteger(k))).intValue());
            } else {
                PinList list = (PinList) value;
                for (PinObject item : list) actual.add(((PinInteger) item).intValue());
                if (graph.test == Case.STABLE_SORT) {
                    assertTrue(ticks > 0);
                    assertEquals(ticks, decisions);
                    assertEquals(List.of(10, 20, 21, 11, 21, 31, 12, 22, 32), actual);
                    int[] order = {4, 8, 0, 2, 5, 7, 1, 3, 6};
                    for (int i = 0; i < order.length; i++) assertSame(original.get(order[i]), list.get(i));
                } else {
                    assertEquals(graph.stop ? List.of(10, 30) : List.of(10, 30, 50), visited);
                    assertEquals(graph.stop ? List.of(20, 40, 50) : List.of(20, 40), actual);
                }
                List<Integer> unchanged = new ArrayList<>();
                for (PinObject item : (PinList) graph.source.getSaveValue()) unchanged.add(((PinInteger) item).intValue());
                assertEquals(graph.test == Case.STABLE_SORT ? SORT : VALUES, unchanged);
            }
            assertEquals(graph.stop, run.isStopped());
            assertEquals(graph.stop || graph.test == Case.MAP_REMOVE ? 0 : 1, completed);
            assertEquals(2 + ticks * (graph.test == Case.STABLE_SORT ? 1 : 2) + completed, run.getProgress());
            assertEquals(1, finishes);
            assertFalse(run.hasListeners());
            assertTrue(run.isFinished());
            return actual;
        }
    }

    // TaskRunnable.run 会记录异常并兜底收尾。先在独立副本调用 Task.execute 核实异常本身。
    private static void assertFailFast(Graph graph, boolean candidate) {
        TaskRunnable probe = new TaskRunnable(graph.task, graph.start);
        try {
            graph.task.execute(probe, graph.start, ok -> assertTrue(ok));
            fail("删除字典当前键后继续执行");
        } catch (ConcurrentModificationException expected) {
            assertEquals(candidate ? "JAVA_FALLBACK" : "JAVA", probe.getExecutionPath());
            assertEquals(4, probe.getProgress());
            assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
            assertEquals(0, RustCore.activeHandles());
        }
    }

    // 两侧均运行原有动作，候选路径只允许在入口预检时回退一次。
    private static List<Integer> check(Graph graph, boolean candidate) throws Exception {
        EngineOptions.configure(candidate, false, true);
        if (graph.test == Case.MAP_REMOVE) assertFailFast(graph, candidate);
        var before = EngineDiagnostics.snapshot();
        Trace trace = new Trace(graph);
        TaskRunnable run = new TaskRunnable(graph.task, graph.start);
        run.addListener(trace);
        run.run();
        var after = EngineDiagnostics.snapshot();
        List<Integer> result = trace.verify(run);
        String reason = graph.main.getType().name();
        assertEquals(run.getExecutionFallback(), candidate ? "JAVA_FALLBACK" : "JAVA", run.getExecutionPath());
        if (candidate) assertTrue(run.getExecutionFallback(), run.getExecutionFallback().contains(reason));
        assertEquals(candidate ? 1 : 0, after.fallbacks() - before.fallbacks());
        assertEquals(1, after.javaRuns() - before.javaRuns());
        assertEquals(before.errors(), after.errors());
        assertEquals(before.nativeRuns(), after.nativeRuns());
        assertEquals(before.compiles(), after.compiles());
        assertEquals(0, after.activeRuns());
        assertEquals(0, RustCore.activeHandles());
        Bench.emit(new JSONObject().put("kind", "collectionFallback").put("case", graph.test.name())
                .put("path", run.getExecutionPath()).put("reason", candidate ? reason : "")
                .put("steps", run.getProgress()).put("ticks", trace.ticks)
                .put("stopped", run.isStopped()).put("completed", trace.completed)
                .put("error", graph.test == Case.MAP_REMOVE ? "ConcurrentModificationException" : "")
                .put("visited", new JSONArray(trace.visited)).put("values", new JSONArray(result))
                .put("active", after.activeRuns()).put("handles", RustCore.activeHandles()));
        return result;
    }

    @Test public void javaOnlyCollections() throws Exception {
        Bench.require("r19");
        EngineOptions.configure(false);
        assertTrue(RustCore.isAvailable());
        try {
            for (Case test : Case.values()) {
                Graph graph = new Graph(test);
                assertEquals(check(graph, false), check(graph, true));
            }
        } finally {
            EngineOptions.configure(false);
        }
    }
}
