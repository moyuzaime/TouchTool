package top.bogey.touch_tool.runtime.engine;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.list.ListContainAction;
import top.bogey.touch_tool.bean.action.list.ListGetAction;
import top.bogey.touch_tool.bean.action.list.ListIndexOfAction;
import top.bogey.touch_tool.bean.action.list.ListIsEmptyAction;
import top.bogey.touch_tool.bean.action.list.ListSizeAction;
import top.bogey.touch_tool.bean.action.list.ListSubListAction;
import top.bogey.touch_tool.bean.action.list.MakeListAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.map.MakeMapAction;
import top.bogey.touch_tool.bean.action.map.MapContainKeyAction;
import top.bogey.touch_tool.bean.action.map.MapContainValueAction;
import top.bogey.touch_tool.bean.action.map.MapGetAction;
import top.bogey.touch_tool.bean.action.map.MapGetKeysAction;
import top.bogey.touch_tool.bean.action.map.MapGetValuesAction;
import top.bogey.touch_tool.bean.action.map.MapIsEmptyAction;
import top.bogey.touch_tool.bean.action.map.MapSizeAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** R19 集合只读差分。输入在工作副本上构造，结果由实际写变量卡逐个接收。 */
public class CollectionReadDeviceTest {
    private long handles;
    private boolean enabled, diagnostics;

    @Before public void setup() {
        Bench.require("r19");
        handles = RustCore.activeHandles();
        diagnostics = RustCore.DIAGNOSTICS;
        RustCore.DIAGNOSTICS = true;
        enabled = true;
    }

    @After public void cleanup() {
        if (!enabled) return;
        EngineOptions.configure(false);
        RustCore.DIAGNOSTICS = diagnostics;
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 空与非空只接预期出口。误判时无法继续执行后面的查询。
    private static final class Graph {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final IfConditionAction gate = new IfConditionAction();
        final Variable source;
        final GetVariableAction read;
        final List<String> expected = new ArrayList<>();
        Pin previous;
        int steps = 1;

        Graph(PinObject template, boolean empty) {
            source = new Variable(template);
            task.addVariable(source);
            read = new GetVariableAction(source);
            for (Action a : List.of(start, gate, read)) task.addAction(a);
            start.getExecutePin().mutualAddLink(task, gate.getInPin());
            Action check = query(template instanceof PinList ? new ListIsEmptyAction() : new MapIsEmptyAction());
            check.getPins().get(1).mutualAddLink(task, gate.getPins().get(2));
            previous = gate.getPins().get(empty ? 1 : 3);
            expected.addAll(List.of(gate.getId(), read.getId(), check.getId()));
        }

        // 第一个连接让真实动态针脚确定类型，再设置查询操作数。
        Action query(Action action, int... args) {
            task.addAction(action);
            read.getPins().get(0).mutualAddLink(task, action.getPins().get(0));
            for (int i = 0; i < args.length; i++) action.getPins().get(i + 1).setValue(new PinInteger(args[i]));
            return action;
        }

        Slot save(Action action, int index) {
            Pin out = action.getPins().get(index);
            Variable value = new Variable((PinObject) out.getValue().copy());
            task.addVariable(value);
            SetVariableAction set = new SetVariableAction(value);
            task.addAction(set);
            previous.mutualAddLink(task, set.getInPin());
            out.mutualAddLink(task, set.getPins().get(2));
            previous = set.getOutPin();
            expected.addAll(List.of(set.getId(), read.getId(), action.getId()));
            steps++;
            return new Slot(value.getId());
        }

        PinObject original(Task copy) { return copy.getVariable(source.getId()).getSaveValue(); }
    }

    private record Slot(String id) {
        PinObject value(Task copy) { return copy.getVariable(id).getSaveValue(); }
        PinList list(Task copy) { return (PinList) value(copy); }
        boolean bool(Task copy) { return ((PinBoolean) value(copy)).getValue(); }
        int number(Task copy) { return ((PinInteger) value(copy)).intValue(); }
    }

    // 只采样动作和求值边界，可见堆使用量包含夹具与通知分配，不代表进程峰值。
    private static final class Trace extends TaskRunnable {
        final Graph g;
        final Consumer<PinObject> seed;
        final List<String> events = new ArrayList<>();
        final long baseHeap = used();
        long peak = baseHeap, entered;

        Trace(Graph g, Consumer<PinObject> seed) {
            super(g.task, g.start);
            this.g = g;
            this.seed = seed;
            setDebug(false);
        }

        static long used() {
            var vm = Runtime.getRuntime();
            return vm.totalMemory() - vm.freeMemory();
        }

        @Override public void addExecuteProgress(Action action) {
            super.addExecuteProgress(action);
            if (getProgress() == 1) seed.accept(g.original(getTask()));
            entered = RustCore.jniCalls();
            events.add(action.getId());
            peak = Math.max(peak, used());
        }

        @Override public void addCalculateProgress(Action action) {
            super.addCalculateProgress(action);
            assertEquals(entered, RustCore.jniCalls());
            events.add(action.getId());
            peak = Math.max(peak, used());
        }
    }

    // 两侧复用存档和相同生成规则。每个入口、GET 和查询动作的交错顺序逐 ID 核实。
    private void replay(String name, int n, Graph g, Consumer<PinObject> seed, Consumer<Task> check) throws Exception {
        for (boolean candidate : new boolean[]{false, true}) {
            EngineOptions.configure(candidate);
            Trace run = new Trace(g, seed);
            long calls = RustCore.jniCalls(), bytes = RustCore.transferBytes();
            g.task.execute(run, g.start, ok -> assertTrue(ok));
            calls = RustCore.jniCalls() - calls;
            bytes = RustCore.transferBytes() - bytes;
            long heap = Math.max(Trace.used(), run.peak) - run.baseHeap;
            assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
            assertEquals(g.steps, run.getProgress());
            assertEquals(g.expected, run.events);
            assertNotSame(g.original(g.task), g.original(run.getTask()));
            check.accept(run.getTask());
            assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
            assertEquals(handles, RustCore.activeHandles());
            Bench.emit(new JSONObject().put("kind", "collectionRead").put("case", name).put("n", n)
                    .put("path", run.getExecutionPath()).put("steps", g.steps).put("events", run.events.size())
                    .put("jni", calls).put("bytes", bytes).put("sampledHeapGrowth", heap));
        }
    }

    private static int item(int index) { return 1 + index % 5; }

    // 一基索引，零指首项，负数从尾部倒数。输出值与存在标记分别读取，两个读取都必须重新求值。
    @Test public void listQueries() throws Exception {
        for (int n : new int[]{0, 7, 1000, 10000}) {
            Graph g = new Graph(new PinList(new PinInteger()), n == 0);
            Slot size = g.save(g.query(new ListSizeAction()), 1);
            Slot found = g.save(g.query(new ListContainAction(), 2), 2);
            Slot absent = g.save(g.query(new ListContainAction(), -1), 2);
            Slot index = g.save(g.query(new ListIndexOfAction(), 2), 2);
            Slot missing = g.save(g.query(new ListIndexOfAction(), -1), 2);
            int[] lookup = {0, 1, -1, -n, n, n + 1, -n - 1, Integer.MIN_VALUE, Integer.MAX_VALUE};
            List<Slot> values = new ArrayList<>(), flags = new ArrayList<>();
            for (int i : lookup) {
                Action get = g.query(new ListGetAction(), i);
                values.add(g.save(get, 2));
                flags.add(g.save(get, 3));
            }
            // 双端包含，逆序自动交换。第二次求值不得清空第一次交付的切片。
            Action slice = g.query(new ListSubListAction(), -1, 2);
            Slot old = g.save(slice, 3), again = g.save(slice, 3);
            Slot clipped = g.save(g.query(new ListSubListAction(), Integer.MIN_VALUE, Integer.MAX_VALUE), 3);
            replay("list", n, g, seed -> {
                for (int i = 0; i < n; i++) ((PinList) seed).add(new PinInteger(item(i)));
            }, copy -> {
                assertEquals(n, size.number(copy));
                assertEquals(n > 0, found.bool(copy));
                assertFalse(absent.bool(copy));
                assertEquals(n == 0 ? 0 : 2, index.number(copy));
                assertEquals(0, missing.number(copy));
                PinList source = (PinList) g.original(copy);
                for (int i = 0; i < lookup.length; i++) {
                    int pos = lookup[i] < 0 ? n + lookup[i] : Math.max(1, lookup[i]) - 1;
                    boolean exists = pos >= 0 && pos < n;
                    assertEquals(exists, flags.get(i).bool(copy));
                    assertEquals(exists ? item(pos) : 0, values.get(i).number(copy));
                    if (exists) assertNotSame(source.get(pos), values.get(i).value(copy));
                }
                assertEquals(n, clipped.list(copy).size());
                assertSame(source.getValueType(), clipped.list(copy).getValueType());
                assertSame(source.getValueType(), old.list(copy).getValueType());
                assertNotSame(old.list(copy), again.list(copy));
                for (Slot result : List.of(old, again)) {
                    PinList list = result.list(copy);
                    assertEquals(Math.max(n - 1, 0), list.size());
                    for (int i = 0; i < list.size(); i++) {
                        assertEquals(item(i + 1), ((PinInteger) list.get(i)).intValue());
                        assertNotSame(source.get(i + 1), list.get(i));
                    }
                }
                if (n > 0) {
                    ((PinInteger) old.list(copy).get(0)).setValue(-7);
                    assertEquals(2, ((PinInteger) again.list(copy).get(0)).intValue());
                    assertEquals(2, ((PinInteger) source.get(1)).intValue());
                }
            });
        }
    }

    private static PinMap numbers() { return new PinMap(new PinInteger(), new PinInteger()); }

    // 覆盖键的值不改变插入顺序。枚举容器每次独立，其成员仍应指向工作字典的真实对象。
    @Test public void mapQueries() throws Exception {
        for (int n : new int[]{0, 7, 1000, 10000}) {
            Graph g = new Graph(numbers(), n == 0);
            Slot size = g.save(g.query(new MapSizeAction()), 1);
            Slot key = g.save(g.query(new MapContainKeyAction(), 0), 2);
            Slot value = g.save(g.query(new MapContainValueAction(), 77), 2);
            Slot absent = g.save(g.query(new MapContainValueAction(), -1), 2);
            Action get = g.query(new MapGetAction(), 0), missing = g.query(new MapGetAction(), -1);
            Slot hit = g.save(get, 2), exists = g.save(get, 3);
            Slot miss = g.save(missing, 2), missingFlag = g.save(missing, 3);
            Action keys = g.query(new MapGetKeysAction()), values = g.query(new MapGetValuesAction());
            Slot k1 = g.save(keys, 1), k2 = g.save(keys, 1);
            Slot v1 = g.save(values, 1), v2 = g.save(values, 1);
            replay("map", n, g, seed -> {
                PinMap map = (PinMap) seed;
                for (int i = n - 1; i >= 0; i--) map.put(new PinInteger(i), new PinInteger(item(i)));
                if (n > 0) map.put(new PinInteger(0), new PinInteger(77));
            }, copy -> {
                PinMap map = (PinMap) g.original(copy);
                assertEquals(n, size.number(copy));
                assertEquals(n > 0, key.bool(copy));
                assertEquals(n > 0, value.bool(copy));
                assertFalse(absent.bool(copy));
                assertEquals(n > 0, exists.bool(copy));
                assertEquals(n > 0 ? 77 : 0, hit.number(copy));
                assertFalse(missingFlag.bool(copy));
                assertEquals(0, miss.number(copy));
                assertNotSame(k1.list(copy), k2.list(copy));
                assertNotSame(v1.list(copy), v2.list(copy));
                for (Slot slot : List.of(k1, k2, v1, v2)) assertEquals(n, slot.list(copy).size());
                int i = 0;
                for (var entry : map.entrySet()) {
                    assertEquals(n - 1 - i, ((PinInteger) entry.getKey()).intValue());
                    assertSame(entry.getKey(), k1.list(copy).get(i));
                    assertSame(entry.getKey(), k2.list(copy).get(i));
                    assertSame(entry.getValue(), v1.list(copy).get(i));
                    assertSame(entry.getValue(), v2.list(copy).get(i++));
                }
                if (n > 0) {
                    k1.list(copy).clear();
                    assertEquals(n, k2.list(copy).size());
                    assertEquals(n, map.size());
                    ((PinInteger) v1.list(copy).get(n - 1)).setValue(88);
                    assertEquals(88, ((PinInteger) map.get(new PinInteger(0))).intValue());
                    assertEquals(88, ((PinInteger) v2.list(copy).get(n - 1)).intValue());
                    assertEquals(77, hit.number(copy));
                }
            });
        }
    }

    // null 是运行时容器中的占位。GET 未命中时仍返回类型默认值；包含键和不存在键独立比较。
    @Test public void nullMembers() throws Exception {
        Graph map = new Graph(numbers(), false);
        Slot present = map.save(map.query(new MapContainKeyAction(), 1), 2);
        Slot absent = map.save(map.query(new MapContainKeyAction(), 2), 2);
        Action get = map.query(new MapGetAction(), 1);
        Slot exists = map.save(get, 3), value = map.save(get, 2);
        Slot values = map.save(map.query(new MapGetValuesAction()), 1);
        replay("null-map", 1, map, seed -> ((PinMap) seed).put(new PinInteger(1), null), copy -> {
            assertTrue(present.bool(copy));
            assertFalse(absent.bool(copy));
            assertFalse(exists.bool(copy));
            assertEquals(0, value.number(copy));
            assertEquals(1, values.list(copy).size());
            assertNull(values.list(copy).get(0));
        });
        Graph list = new Graph(new PinList(new PinInteger()), false);
        Action at = list.query(new ListGetAction(), 1);
        Slot flag = list.save(at, 3), missing = list.save(at, 2);
        Slot slice = list.save(list.query(new ListSubListAction(), 1, 2), 3);
        replay("null-list", 2, list, seed -> {
            ((PinList) seed).add(null);
            ((PinList) seed).add(new PinInteger(9));
        }, copy -> {
            assertFalse(flag.bool(copy));
            assertEquals(0, missing.number(copy));
            assertEquals(2, slice.list(copy).size());
            assertNull(slice.list(copy).get(0));
            assertEquals(9, ((PinInteger) slice.list(copy).get(1)).intValue());
        });
    }

    // 两次读取同一嵌套对象，期间再读存在标志。重置输出不得清空先前交付的引用。
    @Test public void nestedAliases() throws Exception {
        Graph list = new Graph(new PinList(numbers()), false);
        Action at = list.query(new ListGetAction(), 1);
        Slot first = list.save(at, 2), exists = list.save(at, 3), second = list.save(at, 2);
        Slot slice = list.save(list.query(new ListSubListAction(), 1, 1), 3);
        replay("list-map", 1, list, seed -> {
            PinMap member = numbers();
            member.put(new PinInteger(5), new PinInteger(9));
            ((PinList) seed).add(member);
        }, copy -> {
            PinMap member = (PinMap) ((PinList) list.original(copy)).get(0);
            assertTrue(exists.bool(copy));
            assertSame(member, first.value(copy));
            assertSame(member, second.value(copy));
            PinMap snapshot = (PinMap) slice.list(copy).get(0);
            assertNotSame(member, snapshot);
            assertEquals(1, member.size());
            ((PinMap) first.value(copy)).put(new PinInteger(5), new PinInteger(11));
            assertEquals(11, ((PinInteger) member.get(new PinInteger(5))).intValue());
            assertEquals(9, ((PinInteger) snapshot.get(new PinInteger(5))).intValue());
        });

        Graph map = new Graph(new PinMap(new PinInteger(), new PinList(new PinInteger())), false);
        Action get = map.query(new MapGetAction(), 1);
        Slot left = map.save(get, 2), hit = map.save(get, 3), right = map.save(get, 2);
        Slot values = map.save(map.query(new MapGetValuesAction()), 1);
        replay("map-list", 1, map, seed -> {
            PinList member = new PinList(new PinInteger());
            member.add(new PinInteger(7));
            ((PinMap) seed).put(new PinInteger(1), member);
        }, copy -> {
            PinList member = (PinList) ((PinMap) map.original(copy)).get(new PinInteger(1));
            assertTrue(hit.bool(copy));
            assertSame(member, left.value(copy));
            assertSame(member, right.value(copy));
            assertSame(member, values.list(copy).get(0));
            assertEquals(1, member.size());
            left.list(copy).add(new PinInteger(8));
            assertEquals(2, right.list(copy).size());
            assertEquals(8, ((PinInteger) member.get(1)).intValue());
        });
    }

    private static PinList single(int number) {
        PinList list = new PinList(new PinInteger());
        list.add(new PinInteger(number));
        return list;
    }

    // 构造两次得到不同外层容器，动态输入中同一路真实集合仍共享。重复键按最后一次赋值。
    @Test public void constructors() throws Exception {
        Graph g = new Graph(new PinList(new PinInteger()), false);
        MakeListAction list = new MakeListAction();
        MakeMapAction map = new MakeMapAction();
        g.task.addAction(list);
        g.task.addAction(map);
        g.read.getPins().get(0).mutualAddLink(g.task, list.getPins().get(0));
        list.addPin(1, new Pin(single(8), 0, false, true));
        g.read.getPins().get(0).mutualAddLink(g.task, map.getPins().get(1));
        map.getPins().get(0).setValue(new PinInteger(9));
        map.getMapPin().setValue(new PinMap(new PinInteger(), new PinList(new PinInteger())));
        for (int i = 0; i < 2; i++) {
            map.addPin(2 + i * 2, new Pin(new PinInteger(3), 0, false, true));
            map.addPin(3 + i * 2, new Pin(single(10 + i), 0, false, true));
        }
        int l = list.getPins().indexOf(list.getListPin()), m = map.getPins().indexOf(map.getMapPin());
        Slot left = g.save(list, l), right = g.save(list, l);
        Slot first = g.save(map, m), second = g.save(map, m);
        replay("make", 1, g, seed -> ((PinList) seed).add(new PinInteger(7)), copy -> {
            PinList shared = (PinList) g.original(copy);
            assertNotSame(left.list(copy), right.list(copy));
            assertNotSame(first.value(copy), second.value(copy));
            for (Slot slot : List.of(left, right)) {
                assertEquals(2, slot.list(copy).size());
                assertSame(shared, slot.list(copy).get(0));
                assertEquals(8, ((PinInteger) ((PinList) slot.list(copy).get(1)).get(0)).intValue());
            }
            for (Slot slot : List.of(first, second)) {
                PinMap result = (PinMap) slot.value(copy);
                assertEquals(List.of(new PinInteger(9), new PinInteger(3)), new ArrayList<>(result.keySet()));
                assertSame(shared, result.get(new PinInteger(9)));
                assertEquals(11, ((PinInteger) ((PinList) result.get(new PinInteger(3))).get(0)).intValue());
            }
            ((PinList) left.list(copy).get(0)).add(new PinInteger(12));
            assertEquals(2, ((PinList) ((PinMap) second.value(copy)).get(new PinInteger(9))).size());
            ((PinMap) first.value(copy)).clear();
            assertEquals(2, ((PinMap) second.value(copy)).size());
        });
    }

    // 复用已验证的双入参双返回子任务，新增一条真实查询。标量返回值与可变容器分别校验。
    @Test public void childQueries() throws Exception {
        for (boolean map : new boolean[]{false, true}) {
            Task root = EngineReplayDeviceTest.collectionTask(map, false);
            Task child = root.getTasks().get(0);
            var start = (ManualStartAction) root.getActions().get(0);
            var call = (ExecuteTaskAction) root.getActions(ExecuteTaskAction.class).get(0);
            var first = (CustomStartAction) child.getActions(CustomStartAction.class).get(0);
            var end = (CustomEndAction) child.getActions(CustomEndAction.class).get(0);
            Pin input = first.getDynamicPins().stream().filter(p -> !p.isVertical()).findFirst().orElseThrow();
            Pin result = new Pin(new PinInteger(), 0, false, true);
            Pin flag = new Pin(new PinBoolean(), 0, false, true);
            end.addPins(result, flag);
            Action lookup = map ? new MapGetAction() : new ListGetAction();
            child.addAction(lookup);
            input.mutualAddLink(child, lookup.getPins().get(0));
            lookup.getPins().get(1).setValue(map ? new PinString("k") : new PinInteger(1));
            lookup.getPins().get(2).mutualAddLink(child, result);
            lookup.getPins().get(3).mutualAddLink(child, flag);
            call.sync(root, child);
            for (boolean candidate : new boolean[]{false, true}) {
                EngineOptions.configure(candidate);
                List<String> reads = new ArrayList<>();
                TaskRunnable run = new TaskRunnable(root, start) {
                    @Override public void addCalculateProgress(Action action) {
                        super.addCalculateProgress(action);
                        reads.add(action.getId());
                    }
                };
                run.setDebug(false);
                long calls = RustCore.jniCalls(), bytes = RustCore.transferBytes();
                root.execute(run, start, ok -> assertTrue(ok));
                calls = RustCore.jniCalls() - calls;
                bytes = RustCore.transferBytes() - bytes;
                assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                assertEquals(4, run.getProgress());
                String read = root.getActions(GetVariableAction.class).get(0).getId();
                String from = first.getId();
                assertEquals(List.of(read, read, from, from, from, lookup.getId(), from, lookup.getId()), reads);
                PinObject source = run.getTask().getVariables().get(0).getSaveValue();
                var returned = (ExecuteTaskAction) run.getTask().getAction(call.getId());
                assertTrue(returned.getPinByUid(flag.getUid()).getValue(PinBoolean.class).getValue());
                var scalar = returned.getPinByUid(result.getUid()).getValue(PinInteger.class);
                assertEquals(7, scalar.intValue());
                int aliases = 0;
                for (Pin p : returned.getDynamicPins()) {
                    if (p.getValue() instanceof PinMap || p.getValue() instanceof PinList) {
                        assertSame(source, p.getValue());
                        aliases++;
                    }
                }
                assertEquals(4, aliases);
                PinInteger member = (PinInteger) (map ? ((PinMap) source).get(new PinString("k"))
                        : ((PinList) source).get(0));
                member.setValue(8);
                assertEquals(7, scalar.intValue());
                EngineReplayDeviceTest.contents(root.getVariables().get(0).getSaveValue(), false);
                assertEquals(handles, RustCore.activeHandles());
                Bench.emit(new JSONObject().put("kind", "collectionChild").put("map", map)
                        .put("path", run.getExecutionPath()).put("aliases", aliases).put("steps", run.getProgress())
                        .put("reads", reads.size()).put("jni", calls).put("bytes", bytes));
            }
        }
    }
}
