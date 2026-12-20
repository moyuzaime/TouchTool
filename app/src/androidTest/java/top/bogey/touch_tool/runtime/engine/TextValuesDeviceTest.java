package top.bogey.touch_tool.runtime.engine;

import org.json.JSONObject;

import top.bogey.touch_tool.bean.action.map.MapIsEmptyAction;
import top.bogey.touch_tool.bean.action.string.ParseJsonAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinFileContentString;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.PatternSyntaxException;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.list.ListIsEmptyAction;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.number.NumberAbsAction;
import top.bogey.touch_tool.bean.action.number.NumberGreaterAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.string.StringAppendAction;
import top.bogey.touch_tool.bean.action.string.StringEqualAction;
import top.bogey.touch_tool.bean.action.string.StringFromObjectAction;
import top.bogey.touch_tool.bean.action.string.StringReplaceAction;
import top.bogey.touch_tool.bean.action.string.StringSplitAction;
import top.bogey.touch_tool.bean.action.string.StringSubStringAction;
import top.bogey.touch_tool.bean.action.string.StringToNumberAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** R21 文本求值。使用真实输入顺序、异常和列表引用，日志中以 UTF-16 单元表示单独的代理字符。 */
public class TextValuesDeviceTest {
    private boolean enabled, diagnostics;
    private long handles;

    @Before public void setup() {
        Bench.require("r21");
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

    // 前置赋值捕获可变列表。批处理使用同一个循环体，所有文本值卡仍在一次条件回调中求值。
    private static final class Graph {
        final Task task = new Task();
        final ManualStartAction start = add(new ManualStartAction());
        final IfConditionAction gate = add(new IfConditionAction());
        final IfConditionAction yes = add(new IfConditionAction()), no = add(new IfConditionAction());
        final List<Action> prefix = new ArrayList<>();
        Pin previous = start.getExecutePin();
        Consumer<Trace> before;
        Class<? extends IllegalArgumentException> failure;
        int count = 1;
        int preSteps;

        <T extends Action> T add(T a) {
            task.addAction(a);
            return a;
        }

        void link(Action from, int out, Action to, int in) {
            from.getPins().get(out).mutualAddLink(task, to.getPins().get(in));
        }

        Variable save(Action source, int out) {
            Variable v = new Variable((PinList) source.getPins().get(out).getValue().copy());
            task.addVariable(v);
            SetVariableAction set = add(new SetVariableAction(v));
            previous.mutualAddLink(task, set.getInPin());
            previous = set.getOutPin();
            link(source, out, set, 2);
            prefix.add(set);
            prefix.add(source);
            preSteps++;
            return v;
        }

        void loop(int n) {
            ForLoopAction loop = add(new ForLoopAction());
            loop.getPins().get(4).setValue(new PinInteger(n));
            previous.mutualAddLink(task, loop.getInPin());
            previous = loop.getOutPin();
            prefix.add(loop);
            preSteps++;
            count = n;
        }

        void bind(Action predicate, int out) {
            previous.mutualAddLink(task, gate.getInPin());
            gate.getOutPin().mutualAddLink(task, yes.getInPin());
            gate.getPins().get(3).mutualAddLink(task, no.getInPin());
            if (predicate != null) link(predicate, out, gate, 2);
        }
    }

    private static final class Trace extends TaskRunnable {
        final Graph graph;
        final List<String> events = new ArrayList<>();
        long calls, started, inputNs;

        Trace(Graph graph) {
            super(graph.task, graph.start);
            this.graph = graph;
            setDebug(false);
        }

        @Override public void addExecuteProgress(Action action) {
            super.addExecuteProgress(action);
            if (graph.before != null) graph.before.accept(this);
            events.add(action.getId());
            calls = RustCore.jniCalls();
            if (graph.gate.getId().equals(action.getId())) started = System.nanoTime();
        }

        @Override public void addCalculateProgress(Action action) {
            super.addCalculateProgress(action);
            assertEquals(calls, RustCore.jniCalls());
            events.add(action.getId());
            if (started != 0 && action instanceof StringEqualAction) {
                inputNs += System.nanoTime() - started;
                started = 0;
            }
        }

        Pin pin(Action source, int i) { return getTask().getAction(source.getId()).getPins().get(i); }
        PinList saved(Variable v) { return (PinList) getTask().getVariable(v.getId()).getSaveValue(); }
        String text(Action source, int i) { return pin(source, i).getValue(PinString.class).getValue(); }
    }

    // 先校验两侧实际回调序列，再生成短日志。异常只允许指定类型，且不允许在错误后继续执行。
    private void replay(String sample, Graph g, boolean answer, Function<Trace, String> check,
                        Action... inputs) throws Exception {
        pair(sample, g, answer, check, 0, inputs);
    }

    private void pair(String sample, Graph g, boolean answer, Function<Trace, String> check,
                      int round, Action... inputs) throws Exception {
        List<Action> order = new ArrayList<>(g.prefix);
        for (int i = 0; i < g.count; i++) {
            order.add(g.gate);
            order.addAll(List.of(inputs));
            if (g.failure == null) order.add(answer ? g.yes : g.no);
        }
        List<String> expected = order.stream().map(Action::getId).toList();
        int steps = g.preSteps + (g.failure == null ? 2 * g.count : 1);
        for (int side = 0; side < 2; side++) {
            boolean frames = (side == 1) ^ (round > 0 && round % 2 == 0);
            EngineOptions.configure(frames);
            Trace run = new Trace(g);
            long before = RustCore.jniCalls(), bytes = RustCore.transferBytes();
            long alloc = Bench.art("bytes-allocated");
            long start = System.nanoTime();
            try {
                g.task.execute(run, g.start, ok -> assertTrue(ok));
                assertNull(sample, g.failure);
            } catch (IllegalArgumentException e) {
                if (g.failure == null) throw e;
                assertEquals(sample, g.failure, e.getClass());
            }
            long elapsed = System.nanoTime() - start;
            long after = Bench.art("bytes-allocated");
            long jni = RustCore.jniCalls() - before;
            bytes = RustCore.transferBytes() - bytes;
            assertEquals(sample + " " + run.getExecutionFallback(), frames ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
            assertEquals(sample, expected, run.events);
            assertEquals(sample, steps, run.getProgress());
            assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
            assertEquals(handles, RustCore.activeHandles());
            String observed = check.apply(run);
            if (round < 0) continue;
            JSONObject row = new JSONObject().put("kind", "textValue").put("sample", sample)
                    .put("path", run.getExecutionPath()).put("steps", steps).put("evaluations", order.size() - steps)
                    .put("exit", g.failure == null ? Boolean.toString(answer) : g.failure.getSimpleName())
                    .put("observed", observed).put("jni", jni).put("bytes", bytes);
            if (round > 0) row.put("round", round).put("elapsedNs", elapsed).put("inputNs", run.inputNs)
                    .put("allocated", alloc < 0 || after < alloc ? -1 : after - alloc);
            Bench.emit(row);
        }
    }

    private static String units(String value) {
        if (value == null) return "null";
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < value.length(); i++) text.append(Integer.toHexString(65536 + value.charAt(i)), 1, 5);
        return text.toString();
    }

    // 结果针脚之后的动态输入必须按原顺序接入。截取为 UTF-16 一基闭区间，可单独选中代理项。
    @Test public void slices() throws Exception {
        Graph g = new Graph();
        var append = g.add(new StringAppendAction());
        var slice = g.add(new StringSubStringAction());
        var equal = g.add(new StringEqualAction());
        append.getPins().get(0).setValue(new PinString("A"));
        append.getPins().get(1).setValue(new PinString("中"));
        append.addPin(3, new Pin(new PinString("🚀"), 0, false, true));
        append.addPin(4, new Pin(new PinString("e\u0301"), 0, false, true));
        append.addPin(5, new Pin(new PinString("B"), 0, false, true));
        g.link(append, 2, slice, 0);
        g.link(slice, 3, equal, 0);
        equal.getPins().get(1).setValue(new PinString("🚀"));
        g.bind(equal, 3);
        int[][] positions = {{3, 4}, {4, 3}, {3, 3}, {4, 4}, {0, -1}, {-4, -5}, {5, 6},
                {Integer.MIN_VALUE, Integer.MAX_VALUE}, {-2, -1}};
        String[] expected = {"🚀", "🚀", "\ud83d", "\ude80", "A中🚀e\u0301B", "🚀", "e\u0301", "A中🚀e\u0301B", "\u0301B"};
        for (int i = 0; i < expected.length; i++) {
            slice.getPins().get(1).setValue(new PinInteger(positions[i][0]));
            slice.getPins().get(2).setValue(new PinInteger(positions[i][1]));
            String result = expected[i];
            replay("slice/" + i, g, "🚀".equals(result), run -> {
                assertEquals("A中🚀e\u0301B", run.text(append, 2));
                assertEquals(result, run.text(slice, 3));
                return units(run.text(slice, 3));
            }, append, slice, equal);
        }
        // 空输入不访问起止针脚。即使有真实计算连线也不能预读。
        for (int i : new int[]{0, 1, 3, 4, 5}) append.getPins().get(i).setValue(new PinString());
        var index = g.add(new NumberAbsAction());
        g.link(index, 1, slice, 1);
        g.link(index, 1, slice, 2);
        replay("slice/empty", g, false, run -> {
            assertEquals("", run.text(slice, 3));
            return units(run.text(slice, 3));
        }, append, slice, equal);
    }

    // 空分隔符按码点切分。正则和转义的非空分隔符都沿用 String.split 对末尾空字段的处理。
    @Test public void splitSnapshots() throws Exception {
        Graph g = new Graph();
        var split = g.add(new StringSplitAction());
        Variable a = g.save(split, 4), b = g.save(split, 4);
        g.before = run -> {
            if (run.getProgress() == 2) run.pin(split, 0).setValue(new PinString("X"));
        };
        g.bind(null, 0);
        record Case(String input, String separator, boolean trim, boolean regex, List<String> parts) {}
        int index = 0;
        for (Case sample : List.of(
                new Case("A🚀e\u0301", "", false, true, List.of("A", "🚀", "e", "\u0301")),
                new Case(" 中 \t🚀\u00a0", "", true, false, List.of("中", "🚀", "\u00a0")),
                new Case("a..b.", ".", false, false, List.of("a", "", "b")),
                new Case(" , 甲;; 乙, ", "[,;]+", true, true, List.of("甲", "乙")),
                new Case("||x|", "|", false, false, List.of("", "", "x")),
                new Case("", "", false, false, List.of()),
                new Case(",,,", ",", false, false, List.of()))) {
            split.getPins().get(0).setValue(new PinString(sample.input));
            split.getPins().get(1).setValue(new PinString(sample.separator));
            split.getPins().get(2).setValue(new PinBoolean(sample.trim));
            split.getPins().get(3).setValue(new PinBoolean(sample.regex));
            replay("split/" + index++, g, false, run -> {
                PinList left = run.saved(a), right = run.saved(b);
                assertNotSame(left, right);
                List<String> parts = left.stream().map(Object::toString).toList();
                assertEquals(sample.parts, parts);
                assertEquals(List.of("X"), right.stream().map(Object::toString).toList());
                left.clear();
                assertEquals(1, right.size());
                return parts.size() + ":" + String.join(",", parts.stream().map(TextValuesDeviceTest::units).toList());
            });
        }
    }

    // 替换支持 Java 捕获组。比较的数值输出仍是字典序，与正则是否命中独立。
    @Test public void replaceAndCompare() throws Exception {
        Graph g = new Graph();
        var replace = g.add(new StringReplaceAction());
        var equal = g.add(new StringEqualAction());
        g.link(replace, 4, equal, 0);
        g.bind(equal, 3);
        record Case(String input, String find, String sub, boolean pattern, String result,
                    String right, boolean ignoreCase, boolean regex, boolean match) {}
        int index = 0;
        for (Case sample : List.of(
                new Case("中.🚀.", ".", "+", false, "中+🚀+", "中+🚀+", false, false, true),
                new Case("ab12cd", "(\\d+)", "[$1]", true, "ab[12]cd", "AB[12]CD", true, false, true),
                new Case("abc", "", "no", false, "abc", "a.*", false, true, true),
                new Case("", "x", "new", true, null, "", false, false, true),
                new Case("Straße", "S", "s", true, "straße", "STRASSE", true, false, false),
                new Case("AB", "a", "", false, "AB", "[", false, true, false),
                new Case("abc", "x", "", true, "abc", "b", false, true, false),
                new Case("e\u0301", "x", "", false, "e\u0301", "é", false, false, false))) {
            replace.getPins().get(0).setValue(new PinString(sample.input));
            replace.getPins().get(1).setValue(new PinString(sample.find));
            replace.getPins().get(2).setValue(new PinString(sample.sub));
            replace.getPins().get(3).setValue(new PinBoolean(sample.pattern));
            equal.getPins().get(1).setValue(new PinString(sample.right));
            equal.getPins().get(2).setValue(new PinBoolean(sample.ignoreCase));
            equal.getPins().get(4).setValue(new PinBoolean(sample.regex));
            replay("replace/" + index++, g, sample.match, run -> {
                String left = sample.result == null ? "" : sample.result;
                int compare = sample.ignoreCase ? left.compareToIgnoreCase(sample.right) : left.compareTo(sample.right);
                assertEquals(compare, run.pin(equal, 5).getValue(PinInteger.class).intValue());
                assertEquals(sample.result, run.text(replace, 4));
                return units(run.text(replace, 4)) + "/" + Integer.signum(compare);
            }, replace, equal);
        }
    }

    // 用真实 JSON 输出驱动字典条件，确认混合图实际进入控制帧。
    @Test public void jsonBranch() throws Exception {
        Graph g = new Graph();
        var parse = g.add(new ParseJsonAction());
        var empty = g.add(new MapIsEmptyAction());
        g.link(parse, 1, empty, 0);
        g.bind(empty, 1);
        for (boolean expected : new boolean[]{false, true}) {
            parse.getPins().get(0).setValue(new PinFileContentString(expected ? "{}" : "{\"a\":1,\"b\":2}"));
            replay("json/" + expected, g, expected, run -> {
                boolean result = run.pin(empty, 1).getValue(PinBoolean.class).getValue();
                assertEquals(expected, result);
                return Boolean.toString(result);
            }, parse, empty);
        }
    }

    // 原数字提取模式只匹配十进制片段。按原始 double 位保存负零及舍入结果。
    @Test public void numbers() throws Exception {
        Graph g = new Graph();
        var parse = g.add(new StringToNumberAction());
        var compare = g.add(new NumberGreaterAction());
        Variable previous = g.save(parse, 2);
        g.link(parse, 1, compare, 0);
        g.bind(compare, 3);
        record Case(String input, double... values) {}
        int index = 0;
        for (Case sample : List.of(new Case("值-12.50e+3 .5 -0", -12.5, 3, 5, -0.0),
                new Case("1E-6 +3,25 4.", 1, -6, 3, 25, 4),
                new Case("9007199254740993 0.10000000000000001", 9007199254740992d, 0.1),
                new Case("-0.0", -0.0), new Case(""), new Case("中🚀"))) {
            parse.getPins().get(0).setValue(new PinString(sample.input));
            double first = sample.values.length == 0 ? 0.0 : sample.values[0];
            replay("number/" + index++, g, first > 0, run -> {
                PinList left = run.saved(previous), right = run.pin(parse, 2).getValue(PinList.class);
                assertNotSame(left, right);
                assertEquals(sample.values.length, left.size());
                assertEquals(left.size(), right.size());
                List<String> bits = new ArrayList<>();
                for (int i = 0; i < left.size(); i++) {
                    long expected = Double.doubleToRawLongBits(sample.values[i]);
                    assertEquals(expected, Double.doubleToRawLongBits(((PinDouble) left.get(i)).doubleValue()));
                    assertEquals(expected, Double.doubleToRawLongBits(((PinDouble) right.get(i)).doubleValue()));
                    assertNotSame(left.get(i), right.get(i));
                    bits.add(Long.toHexString(expected));
                }
                assertEquals(Double.doubleToRawLongBits(first),
                        Double.doubleToRawLongBits(run.pin(parse, 1).getValue(PinDouble.class).doubleValue()));
                return String.join(",", bits);
            }, parse, compare);
        }
    }

    // 数值转文本沿用 DecimalFormat 的地区小数点和四位小数舍入，退出无条件恢复任务进程格式。
    @Test public void numberLocales() throws Exception {
        Graph g = new Graph();
        var parse = g.add(new StringToNumberAction());
        var format = g.add(new StringFromObjectAction());
        var equal = g.add(new StringEqualAction());
        g.link(parse, 1, format, 0);
        g.link(format, 1, equal, 0);
        g.bind(equal, 3);
        Locale original = Locale.getDefault(Locale.Category.FORMAT);
        try {
            for (Locale locale : List.of(Locale.US, Locale.GERMANY)) {
                Locale.setDefault(Locale.Category.FORMAT, locale);
                String expected = locale == Locale.US ? "-12.3457" : "-12,3457";
                parse.getPins().get(0).setValue(new PinString("-12.34567"));
                equal.getPins().get(1).setValue(new PinString(expected));
                replay("locale/" + locale.toLanguageTag(), g, true, run -> {
                    assertEquals(expected, run.text(format, 1));
                    return run.text(format, 1);
                }, parse, format, equal);
            }
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, original);
        }
    }

    // 分割和替换保留异常退出，比较卡自行处理正则错误。非有限值在复制数值输出时被拒绝。
    @Test public void failures() throws Exception {
        Graph g = new Graph();
        var split = g.add(new StringSplitAction());
        var empty = g.add(new ListIsEmptyAction());
        split.getPins().get(0).setValue(new PinString("a"));
        split.getPins().get(1).setValue(new PinString("["));
        g.link(split, 4, empty, 0);
        g.bind(empty, 1);
        g.failure = PatternSyntaxException.class;
        replay("bad/split", g, false, run -> "split");
        Graph r = new Graph();
        var replace = r.add(new StringReplaceAction());
        var equal = r.add(new StringEqualAction());
        replace.getPins().get(0).setValue(new PinString("b"));
        replace.getPins().get(1).setValue(new PinString("("));
        r.link(replace, 4, equal, 0);
        r.bind(equal, 3);
        r.failure = PatternSyntaxException.class;
        replay("bad/replace", r, false, run -> "replace");
        Graph n = new Graph();
        var parse = n.add(new StringToNumberAction());
        var compare = n.add(new NumberGreaterAction());
        parse.getPins().get(0).setValue(new PinString("9".repeat(400)));
        n.link(parse, 1, compare, 0);
        n.bind(compare, 3);
        n.failure = IllegalArgumentException.class;
        replay("bad/overflow", n, false, run -> {
            assertTrue(Double.isInfinite(run.pin(parse, 1).getValue(PinDouble.class).doubleValue()));
            return "overflow";
        }, parse);
    }

    // 两种长度都包含非 BMP 字符。每组预热一次，两侧交替先后顺序，计时包含轨迹校验，不含结果发送。
    @Test public void batches() throws Exception {
        for (int length : new int[]{32, 32768}) {
            String source = "A中🚀".repeat(length / 4);
            String expected = source.replace("中", "文");
            for (int count : new int[]{1, 32}) {
                Graph g = new Graph();
                g.loop(count);
                var append = g.add(new StringAppendAction());
                var slice = g.add(new StringSubStringAction());
                var replace = g.add(new StringReplaceAction());
                var equal = g.add(new StringEqualAction());
                append.getPins().get(0).setValue(new PinString("<"));
                append.getPins().get(1).setValue(new PinString(source));
                append.addPin(3, new Pin(new PinString(">"), 0, false, true));
                g.link(append, 2, slice, 0);
                slice.getPins().get(1).setValue(new PinInteger(2));
                slice.getPins().get(2).setValue(new PinInteger(-2));
                g.link(slice, 3, replace, 0);
                replace.getPins().get(1).setValue(new PinString("中"));
                replace.getPins().get(2).setValue(new PinString("文"));
                replace.getPins().get(3).setValue(new PinBoolean(false));
                g.link(replace, 4, equal, 0);
                equal.getPins().get(1).setValue(new PinString(expected));
                g.bind(equal, 3);
                for (int round : new int[]{-1, 1, 2, 3, 4}) {
                    pair("batch/" + length + "/" + count, g, true, run -> {
                        assertEquals(source, run.text(slice, 3));
                        assertEquals(expected, run.text(replace, 4));
                        return Integer.toString(run.text(replace, 4).length());
                    }, round, append, slice, replace, equal);
                }
            }
        }
    }
}
