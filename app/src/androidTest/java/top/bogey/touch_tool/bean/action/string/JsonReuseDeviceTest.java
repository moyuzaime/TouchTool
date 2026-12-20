package top.bogey.touch_tool.bean.action.string;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.map.MapGetAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinFileContentString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 通过真实 JSON 和字典卡核对默认 Gson 语义、按需求值、可变结果隔离及单字段与批读开销。 */
public final class JsonReuseDeviceTest {
    private static final String OBJECT = "{\"a\":1.25,\"b\":-2.5,\"c\":3.75,\"d\":4.5,"
            + "\"nested\":{\"list\":[null,true,\"中文🚀\",1.25e-6]},\"int\":9007199254740993,\"zero\":-0.0}";
    private static final int ROUNDS = 6;
    private boolean active, previous;

    @Before public void prepare() {
        Bench.require("r21");
        previous = ParseJsonAction.REUSE_JSON_TREE;
        active = true;
    }

    @After public void restore() {
        if (active) ParseJsonAction.REUSE_JSON_TREE = previous;
    }

    // 三组共用修正后的针脚转换，仅比较每次新建解析器、复用解析器、复用私有解析树。
    private enum Mode { FRESH, SHARED, TREE }

    private static final class Counted extends ParseJsonAction {
        final Mode mode;
        int parses;

        Counted(Mode mode) { this.mode = mode; }

        @Override Object decode(String text) {
            parses++;
            if (mode != Mode.FRESH) return super.decode(text);
            if (text.startsWith("{"))
                return new Gson().fromJson(text, new TypeToken<Map<String, Object>>() {}.getType());
            return new Gson().fromJson(text, new TypeToken<List<Object>>() {}.getType());
        }
    }

    private static final class Input {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final Counted parse;
        final TaskRunnable run;

        Input(Mode mode) {
            ParseJsonAction.REUSE_JSON_TREE = mode == Mode.TREE;
            parse = new Counted(mode);
            task.addAction(start);
            task.addAction(parse);
            run = newRun();
        }

        TaskRunnable newRun() {
            TaskRunnable current = new TaskRunnable(task, start);
            current.pushStack(task, start);
            return current;
        }

        void set(String text) {
            parse.getPins().get(0).setValue(new PinFileContentString(text));
        }

        PinObject read(TaskRunnable current) {
            return parse.getPinValue(current, parse.getPins().get(1));
        }

        PinObject read(String text) {
            set(text);
            return read(run);
        }
    }

    private static PinObject field(PinMap map, String key) {
        PinObject value = map.get(new PinString(key));
        assertNotNull(key, value);
        return value;
    }

    private static void malformed(Input input, String text) {
        try {
            input.read(text);
            fail("动态对象应上报格式错误");
        } catch (JsonSyntaxException expected) {
            assertEquals(1, input.parse.parses);
        }
    }

    // 根 Map 按默认 TypeAdapter 拒绝重复键。嵌套 Object 后键覆盖前键，null 转为空字符串针脚。
    @Test public void precisionDuplicatesAndFailures() throws Exception {
        for (Mode mode : Mode.values()) {
            Input input = new Input(mode);
            PinMap map = (PinMap) input.read(OBJECT);
            PinList list = (PinList) field((PinMap) field(map, "nested"), "list");
            assertNull(((PinString) list.get(0)).getValue());
            assertTrue(((PinBoolean) list.get(1)).getValue());
            assertEquals("中文🚀", list.get(2).toString());
            assertEquals(1.25e-6, ((PinDouble) list.get(3)).doubleValue(), 0);
            assertEquals(9007199254740992d, ((PinDouble) field(map, "int")).doubleValue(), 0);
            assertEquals(Long.MIN_VALUE, Double.doubleToRawLongBits(((PinDouble) field(map, "zero")).doubleValue()));
            PinMap duplicate = (PinMap) input.read("{\"v\":{\"x\":1,\"x\":2}}");
            assertEquals(2, ((PinDouble) field((PinMap) field(duplicate, "v"), "x")).doubleValue(), 0);
            malformed(new Input(mode), "{\"k\":1,\"k\":2}");
            malformed(new Input(mode), "{\"k\":null,\"k\":2}");
            malformed(new Input(mode), "{\"k\":");
            assertTrue(((PinMap) input.read("{\"k\":")).isEmpty());
            assertTrue(((PinMap) input.read(" " + OBJECT)).isEmpty());
            assertTrue(((PinMap) input.read("")).isEmpty());
            Input array = new Input(mode);
            assertTrue(((PinMap) array.read("[1,2]")).isEmpty());
            assertEquals(0, array.parse.parses);
            array.parse.sync(array.task);
            assertEquals(2, ((PinList) array.read(array.run)).size());
            assertTrue(((PinList) array.read("[")).isEmpty());
            Bench.emit(new JSONObject().put("kind", "jsonContract").put("mode", mode.name())
                    .put("rootRejected", 3).put("nestedLast", 2).put("numeric", 3).put("arraySize", 2));
        }
    }

    // 先验证通用转换每个叶子只处理一次，再验证实际依赖允许和拒绝的相邻深度。
    @Test public void depthAndSingleConversion() throws Exception {
        AtomicInteger visits = new AtomicInteger();
        Object nested = new Number() {
            @Override public int intValue() { return 1; }
            @Override public long longValue() { return 1; }
            @Override public float floatValue() { return 1; }
            @Override public double doubleValue() { visits.incrementAndGet(); return 1; }
        };
        for (int i = 0; i < 12; i++) nested = Map.of("x", nested);
        PinBase.parseValue(nested);
        assertEquals(1, visits.get());
        for (Mode mode : Mode.values()) {
            String text = "{\"x\":".repeat(255) + "1" + "}".repeat(255);
            PinObject leaf = new Input(mode).read(text);
            for (int i = 0; i < 255; i++) leaf = field((PinMap) leaf, "x");
            assertEquals(1d, ((PinDouble) leaf).doubleValue(), 0);
            malformed(new Input(mode), "{\"x\":" + text + "}");
            String payload = "中文🚀".repeat(65536);
            Input big = new Input(mode);
            String large = "{\"text\":\"" + payload + "\"}";
            for (int i = 0; i < 2; i++) assertEquals(payload, field((PinMap) big.read(large), "text").toString());
            assertEquals(2, big.parse.parses);
            Bench.emit(new JSONObject().put("kind", "jsonDepth").put("mode", mode.name())
                    .put("depth", 255).put("rejected", 256).put("visits", visits.get())
                    .put("largeChars", large.length()).put("largeParses", big.parse.parses));
        }
    }

    // 同一动作动态读取，缓存命中也要重新求上游针脚，不能返回已被下游修改的集合。
    @Test public void linkedValuesAndIsolation() throws Exception {
        for (Mode mode : Mode.values()) {
            Input in = new Input(mode);
            Variable text = new Variable(new PinFileContentString(OBJECT));
            in.task.addVariable(text);
            GetVariableAction get = new GetVariableAction(text);
            in.task.addAction(get);
            get.getPins().get(0).mutualAddLink(in.task, in.parse.getPins().get(0));
            AtomicInteger reads = new AtomicInteger();
            TaskRunnable run = new TaskRunnable(in.task, in.start) {
                @Override public void addCalculateProgress(Action action) {
                    if (action == get) reads.incrementAndGet();
                    super.addCalculateProgress(action);
                }
            };
            run.pushStack(in.task, in.start);
            PinMap first = (PinMap) in.read(run);
            PinMap nested = (PinMap) field(first, "nested");
            PinList changed = (PinList) field(nested, "list");
            changed.clear();
            first.remove(new PinString("a"));
            PinMap second = (PinMap) in.read(run);
            assertNotSame(first, second);
            assertSame(nested, field(first, "nested"));
            assertFalse(first.containsKey(new PinString("a")));
            assertEquals(1.25, ((PinDouble) field(second, "a")).doubleValue(), 0);
            assertNotSame(nested, field(second, "nested"));
            PinList fresh = (PinList) field((PinMap) field(second, "nested"), "list");
            assertNotSame(changed, fresh);
            assertTrue(changed.isEmpty());
            assertEquals(4, fresh.size());
            assertEquals(mode == Mode.TREE ? 1 : 2, in.parse.parses);
            // 字符串哈希相同也必须重新解析。
            for (String key : List.of("Aa", "BB")) {
                text.setSaveValue(new PinFileContentString("{\"k\":\"" + key + "\"}"));
                assertEquals(key, field((PinMap) in.read(run), "k").toString());
            }
            assertEquals(4, reads.get());
            in.read(in.newRun());
            assertEquals(mode == Mode.TREE ? 4 : 5, in.parse.parses);
            Bench.emit(new JSONObject().put("kind", "jsonIsolation").put("mode", mode.name())
                    .put("linkedReads", reads.get()).put("parses", in.parse.parses).put("freshItems", fresh.size()));
        }
        Input bound = new Input(Mode.TREE);
        String full = "{\"x\":\"" + "a".repeat(ParseJsonAction.CACHE_CHARS - 8) + "\"}";
        assertEquals(ParseJsonAction.CACHE_CHARS, full.length());
        bound.read(full);
        bound.read(new String(full));
        assertEquals(1, bound.parse.parses);
        bound.read("not json");
        bound.read(full);
        assertEquals(2, bound.parse.parses);
        String over = full.replace("x", "xx");
        bound.read(over);
        bound.read(over);
        assertEquals(4, bound.parse.parses);
        bound.read(full);
        assertEquals(5, bound.parse.parses);
    }

    // 单读、单次四字段、同运行密集查询和超出缓存范围的大输入分别计时。
    private record Scene(String name, int runs, int fields, String json) { }

    private static long used() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    // 在计时外建图，每次从真实字典取值卡输出端发起查询，包含输入求值与全部针脚转换。
    private static void measure(Scene scene, Mode mode, int round) throws Exception {
        Input in = new Input(mode);
        in.set(scene.json);
        MapGetAction[] getters = new MapGetAction[4];
        for (int i = 0; i < getters.length; i++) {
            MapGetAction get = new MapGetAction();
            in.task.addAction(get);
            in.parse.getPins().get(1).mutualAddLink(in.task, get.getPins().get(0));
            get.getPins().get(1).setValue(new PinString("abcd".substring(i, i + 1)));
            getters[i] = get;
        }
        List<TaskRunnable> runs = new java.util.ArrayList<>();
        for (int i = 0; i < scene.runs; i++) runs.add(in.newRun());
        double sum = 0;
        long before = used(), gc = Bench.art("gc-count"), gcMs = Bench.art("gc-time");
        long allocated = Bench.art("bytes-allocated");
        assertTrue(gc >= 0 && gcMs >= 0 && allocated >= 0);
        long begin = System.nanoTime();
        for (TaskRunnable current : runs) {
            for (int field = 0; field < scene.fields; field++) {
                MapGetAction get = getters[field & 3];
                PinDouble number = get.getPinValue(current, get.getPins().get(2));
                sum += number.doubleValue();
            }
        }
        long ns = System.nanoTime() - begin;
        long after = used(), bytes = Bench.art("bytes-allocated") - allocated;
        long collections = Bench.art("gc-count") - gc, time = Bench.art("gc-time") - gcMs;
        assertEquals(scene.runs * (scene.fields == 1 ? 1.25 : 7.0 * scene.fields / 4), sum, 0);
        boolean reuse = mode == Mode.TREE && scene.json.length() <= ParseJsonAction.CACHE_CHARS;
        assertEquals(scene.runs * (reuse ? 1 : scene.fields), in.parse.parses);
        Bench.emit(new JSONObject().put("kind", "jsonRead").put("case", scene.name)
                .put("mode", mode.name()).put("round", round).put("chars", scene.json.length())
                .put("runs", scene.runs).put("fields", scene.fields).put("parses", in.parse.parses)
                .put("result", sum).put("ns", ns).put("alloc", bytes).put("gc", collections).put("gcMs", time)
                .put("heapBefore", before).put("heapAfter", after));
    }

    @Test public void compareFieldReads() throws Exception {
        String large = OBJECT.replace("中文🚀", "中文🚀".repeat(16384));
        int count = 0;
        for (Scene scene : List.of(new Scene("single", 64, 1, OBJECT), new Scene("four", 32, 4, OBJECT),
                new Scene("repeated", 8, 64, OBJECT), new Scene("large", 2, 4, large))) {
            // 各场景预热前请求清理上一组短命对象，避免跨场景回收时 ART 分配增量暂时读成零。
            Runtime.getRuntime().gc();
            // 三组交错轮换，每组均有两轮处于各个顺位。预热不计入统计。
            for (int round = -1; round < ROUNDS; round++) {
                for (int i = 0; i < 3; i++) {
                    measure(scene, Mode.values()[(round + i + 3) % 3], round);
                    count++;
                }
            }
        }
        Bench.emit(new JSONObject().put("kind", "jsonEnd").put("samples", count)
                .put("rounds", ROUNDS).put("limit", ParseJsonAction.CACHE_CHARS));
    }
}
