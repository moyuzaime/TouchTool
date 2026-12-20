package top.bogey.touch_tool.runtime.adapter;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.list.ListAddAction;
import top.bogey.touch_tool.bean.action.list.ListAppendAction;
import top.bogey.touch_tool.bean.action.list.ListChoiceAction;
import top.bogey.touch_tool.bean.action.list.ListClearAction;
import top.bogey.touch_tool.bean.action.list.ListForeachAction;
import top.bogey.touch_tool.bean.action.list.ListRemoveAction;
import top.bogey.touch_tool.bean.action.list.ListRemoveObjectAction;
import top.bogey.touch_tool.bean.action.list.ListReverseAction;
import top.bogey.touch_tool.bean.action.list.ListSetAction;
import top.bogey.touch_tool.bean.action.list.ListSortAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.map.MapAppendAction;
import top.bogey.touch_tool.bean.action.map.MapClearAction;
import top.bogey.touch_tool.bean.action.map.MapForeachAction;
import top.bogey.touch_tool.bean.action.map.MapRemoveAction;
import top.bogey.touch_tool.bean.action.map.MapSetAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 同一手动任务逐次运行，比较实际求值、执行及退出顺序，另外核对集合成员身份。 */
public class CollectionWriteDeviceTest {
    private long handles = -1;

    @Before public void setup() {
        Bench.require("r19");
        handles = RustCore.activeHandles();
    }

    @After public void cleanup() {
        if (handles < 0) return;
        EngineOptions.configure(false);
        assertReleased();
    }

    private void assertReleased() {
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
    }

    private static PinList list(int... items) {
        PinList list = new PinList(new PinInteger());
        for (int item : items) list.add(new PinInteger(item));
        return list;
    }

    private static PinMap map(int... pairs) {
        PinMap map = new PinMap(new PinInteger(), new PinInteger());
        for (int i = 0; i < pairs.length; i += 2) map.put(new PinInteger(pairs[i]), new PinInteger(pairs[i + 1]));
        return map;
    }

    // 通过真实连线推导动态类型。读变量可以重复使用，不能预先读取或复制。
    private static final class Graph {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final IfConditionAction guard = new IfConditionAction();
        Pin next;

        Graph() {
            task.addAction(start);
            task.addAction(guard);
            start.getExecutePin().mutualAddLink(task, guard.getInPin());
            guard.getPins().get(2).setValue(new PinBoolean(true));
            next = guard.getOutPin();
        }

        GetVariableAction read(PinObject seed) {
            Variable variable = new Variable(seed);
            task.addVariable(variable);
            GetVariableAction read = new GetVariableAction(variable);
            task.addAction(read);
            return read;
        }

        void connect(GetVariableAction read, Action action, int slot) {
            read.getPins().get(0).mutualAddLink(task, action.getPins().get(slot));
        }

        <T extends ExecuteAction> T write(T action, GetVariableAction target) {
            task.addAction(action);
            next.mutualAddLink(task, action.getInPin());
            next = action.getOutPin();
            connect(target, action, 2);
            return action;
        }
    }

    private static final class Probe extends TaskRunnable {
        final List<String> events = new ArrayList<>();

        Probe(Graph g) {
            super(g.task, g.start);
            setDebug(false);
        }

        @Override public void addDebugLog(Action action, int op) {
            events.add(getProgress() + "/" + op + "/" + action.getId());
            super.addDebugLog(action, op);
        }

        void execute(Graph g, String path) {
            g.task.execute(this, g.start, success -> {
                assertTrue(success);
                assertEquals(0, getProgress());
                assertEquals(getExecutionFallback(), path, getExecutionPath());
            });
        }

        PinObject saved(GetVariableAction source) {
            return getTask().getVariable(source.getVarId()).getSaveValue();
        }

        PinObject output(Action action, int slot) {
            return getTask().getAction(action.getId()).getPins().get(slot).getValue();
        }
    }

    private static Probe[] compare(Graph g, String candidate) {
        EngineOptions.configure(false);
        Probe java = new Probe(g);
        java.execute(g, "JAVA");
        EngineOptions.configure(true);
        Probe frames = new Probe(g);
        frames.execute(g, candidate);
        assertEquals(java.events, frames.events);
        assertEquals(java.getProgress(), frames.getProgress());
        assertFalse(frames.isCurrentInterrupt());
        return new Probe[]{java, frames};
    }

    private static void swapInputs(Action append) {
        var order = new ArrayList<>(append.getPins());
        Collections.swap(order, 2, 3);
        append.reorderPins(order);
    }

    // 下标零、负下标、越界未写入、反转、按对象删除、动态拼接与清空。拼接复制容器并保留成员。
    @Test public void listWrites() {
        Graph g = new Graph();
        var source = g.read(list(1, 2, 3));
        var add = g.write(new ListAddAction(), source);
        add.getPins().get(3).setValue(new PinInteger(7));
        add.getPins().get(5).setValue(new PinInteger(0));
        var set = g.write(new ListSetAction(), source);
        set.getPins().get(3).setValue(new PinInteger(-2));
        set.getPins().get(4).setValue(new PinInteger(8));
        var remove = g.write(new ListRemoveAction(), source);
        remove.getPins().get(3).setValue(new PinInteger(-1));
        var object = g.write(new ListRemoveObjectAction(), source);
        object.getPins().get(3).setValue(new PinInteger(1));
        g.write(new ListReverseAction(), source);
        var miss = g.write(new ListRemoveAction(), source);
        miss.getPins().get(3).setValue(new PinInteger(-3));
        var append = g.write(new ListAppendAction(), source);
        append.addPin(4, new Pin(list(), 0, false, true));
        g.connect(g.read(list(11)), append, 3);
        g.connect(source, append, 4);
        g.write(new ListClearAction(), source);
        for (boolean swapped : new boolean[]{false, true}) {
            if (swapped) swapInputs(append);
            for (Probe run : compare(g, "RUST_FRAMES")) {
                assertTrue(((PinBoolean) run.output(add, 4)).getValue());
                assertEquals(new PinInteger(2), run.output(set, 5));
                assertEquals(new PinInteger(3), run.output(remove, 5));
                assertTrue(((PinBoolean) run.output(object, 4)).getValue());
                assertFalse(((PinBoolean) run.output(miss, 4)).getValue());
                var result = (PinList) run.output(append, 6);
                var expected = swapped ? list(11, 8, 7, 8, 7) : list(8, 7, 11, 8, 7);
                assertEquals(new ArrayList<>(expected), result);
                assertSame(result.get(swapped ? 1 : 0), result.get(3));
                assertTrue(((PinList) run.saved(source)).isEmpty());
                assertSame(run.saved(source), run.output(add, 2));
            }
        }
        assertEquals(new ArrayList<>(list(1, 2, 3)), g.task.getVariable(source.getVarId()).getSaveValue());
    }

    // 字典覆盖重键保留首次插入顺序，缺键返回空值，拼接结果独立于来源的后续清空。
    @Test public void mapWrites() {
        Graph g = new Graph();
        var source = g.read(map(1, 10, 2, 20));
        var replace = g.write(new MapSetAction(), source);
        replace.getPins().get(3).setValue(new PinInteger(1));
        replace.getPins().get(4).setValue(new PinInteger(11));
        var insert = g.write(new MapSetAction(), source);
        insert.getPins().get(3).setValue(new PinInteger(3));
        insert.getPins().get(4).setValue(new PinInteger(30));
        var remove = g.write(new MapRemoveAction(), source);
        remove.getPins().get(3).setValue(new PinInteger(2));
        var missing = g.write(new MapRemoveAction(), source);
        missing.getPins().get(3).setValue(new PinInteger(99));
        var append = g.write(new MapAppendAction(), source);
        append.addPin(4, new Pin(map(), 0, false, true));
        g.connect(g.read(map(1, 99, 5, 50)), append, 3);
        g.connect(g.read(map(7, 70)), append, 4);
        g.write(new MapClearAction(), source);
        for (boolean swapped : new boolean[]{false, true}) {
            if (swapped) swapInputs(append);
            for (Probe run : compare(g, "RUST_FRAMES")) {
                assertEquals(new PinInteger(10), run.output(replace, 5));
                assertNull(run.output(insert, 5));
                assertEquals(new PinInteger(20), run.output(remove, 4));
                assertNull(run.output(missing, 4));
                var result = (PinMap) run.output(append, 6);
                var expected = swapped ? map(1, 11, 5, 50, 3, 30, 7, 70) : map(1, 99, 3, 30, 5, 50, 7, 70);
                assertEquals(new ArrayList<>(expected.entrySet()), new ArrayList<>(result.entrySet()));
                assertSame(run.saved(source), run.output(remove, 2));
                assertTrue(((PinMap) run.saved(source)).isEmpty());
            }
        }
    }

    // 同一列表或字典分别放入外层列表和字典，再经原变量清空。两处必须即时可见且只影响本次副本。
    @Test public void nestedMembers() {
        for (boolean isMap : new boolean[]{false, true}) {
            Graph g = new Graph();
            var member = g.read(isMap ? map(1, 7) : list(7));
            var outerList = g.read(new PinList(isMap ? map() : list()));
            var outerMap = g.read(new PinMap(new PinInteger(), isMap ? map() : list()));
            var add = g.write(new ListAddAction(), outerList);
            g.connect(member, add, 3);
            var set = g.write(new MapSetAction(), outerMap);
            set.getPins().get(3).setValue(new PinInteger(1));
            g.connect(member, set, 4);
            if (isMap) g.write(new MapClearAction(), member);
            else g.write(new ListClearAction(), member);
            Probe[] runs = compare(g, "RUST_FRAMES");
            assertNotSame(runs[0].saved(member), runs[1].saved(member));
            for (Probe run : runs) {
                PinObject value = run.saved(member);
                assertSame(value, ((PinList) run.saved(outerList)).get(0));
                assertSame(value, ((PinMap) run.saved(outerMap)).get(new PinInteger(1)));
                assertTrue(isMap ? ((PinMap) value).isEmpty() : ((PinList) value).isEmpty());
                PinObject original = g.task.getVariable(member.getVarId()).getSaveValue();
                assertEquals(1, isMap ? ((PinMap) original).size() : ((PinList) original).size());
            }
        }
    }

    // 正常单步监听器在取值时可查询当前卡出口。此时停止仍完成已进入的写操作，不能再执行后面的清空。
    @Test public void stopDuringRead() throws Exception {
        Graph g = new Graph();
        var source = g.read(list(1));
        var add = g.write(new ListAddAction(), source);
        add.getPins().get(3).setValue(new PinInteger(2));
        var clear = g.write(new ListClearAction(), source);
        List<String> baseline = null;
        for (String path : List.of("JAVA", "RUST_FRAMES")) {
            EngineOptions.configure(path.equals("RUST_FRAMES"));
            Probe run = new Probe(g);
            run.setDebug(true);
            CountDownLatch paused = new CountDownLatch(1);
            run.addListener(new ITaskListener() {
                @Override public void onCalculate(TaskRunnable runnable, Action action) {
                    assertEquals(source.getId(), action.getId());
                    var current = (ListAddAction) run.getTask().getAction(add.getId());
                    var next = (ListClearAction) run.getTask().getAction(clear.getId());
                    assertSame(next.getInPin(), run.resolveLink(current.getOutPin()));
                    run.forcePause();
                    paused.countDown();
                }
            });
            FutureTask<Void> job = new FutureTask<>(() -> run.execute(g, path), null);
            Thread worker = new Thread(job, "collection-step-test");
            worker.start();
            try {
                assertTrue(paused.await(5, TimeUnit.SECONDS));
                assertTrue(run.isForcePaused());
                assertEquals(new ArrayList<>(list(1)), run.saved(source));
                run.stop();
                job.get(5, TimeUnit.SECONDS);
                assertTrue(run.isCurrentInterrupt());
                assertEquals(2, run.getProgress());
                assertEquals(new ArrayList<>(list(1, 2)), run.saved(source));
                assertEquals("2/-1/" + add.getId(), run.events.get(run.events.size() - 1));
                if (baseline == null) baseline = run.events;
                else assertEquals(baseline, run.events);
                assertReleased();
            } finally {
                if (!job.isDone()) run.stop();
                worker.join(1000);
                LogSaver.getInstance().clearLog(g.task.getId());
                assertFalse(worker.isAlive());
            }
        }
    }

    // 假分支不求值。未适配的排序、选择和遍历即使不可达，也须在启动前整图回退。
    @Test public void noPrefetchOrUnsupportedWrites() {
        Graph g = new Graph();
        g.guard.getPins().get(2).setValue(new PinBoolean(false));
        var read = g.read(list(7));
        g.write(new ListClearAction(), read);
        for (Probe run : compare(g, "RUST_FRAMES")) {
            assertEquals(1, run.getProgress());
            assertFalse(run.events.stream().anyMatch(e -> e.endsWith("/" + read.getId())));
            assertEquals(new ArrayList<>(list(7)), run.saved(read));
        }
        for (Action unsupported : List.of(new ListSortAction(), new ListChoiceAction(),
                new ListForeachAction(), new MapForeachAction())) {
            Graph rejected = new Graph();
            rejected.task.addAction(unsupported);
            compare(rejected, "JAVA_FALLBACK");
        }
        Graph invalid = new Graph();
        var clear = invalid.write(new ListClearAction(), invalid.read(list(7)));
        var order = new ArrayList<>(clear.getPins());
        Collections.swap(order, 0, 1);
        clear.reorderPins(order);
        assertThrows(IllegalArgumentException.class, () -> FramePlan.checkTree(invalid.task));
    }
}
