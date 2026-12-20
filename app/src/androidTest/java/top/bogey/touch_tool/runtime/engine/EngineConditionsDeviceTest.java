package top.bogey.touch_tool.runtime.engine;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.bool.BooleanAndAction;
import top.bogey.touch_tool.bean.action.bool.BooleanNotAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.number.CheckNumberInValueArea;
import top.bogey.touch_tool.bean.action.number.NumberGreaterAction;
import top.bogey.touch_tool.bean.action.number.NumberRandomAction;
import top.bogey.touch_tool.bean.action.number.NumberToValueArea;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.system.GetTimeAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** R17 使用实际任务入口与实际值卡。Rust 只推进控制帧，宿主仍逐项按需取值。 */
public class EngineConditionsDeviceTest {
    private static final int SEED = 17031;
    private long handles;
    private boolean enabled, diagnostics;
    private int pairs, steps, evaluations, failures;
    private long calls;

    @Before public void setup() {
        Bench.require("conditions");
        handles = RustCore.activeHandles();
        diagnostics = RustCore.DIAGNOSTICS;
        RustCore.DIAGNOSTICS = true;
        enabled = true;
    }

    @After public void teardown() {
        if (!enabled) return;
        EngineOptions.configure(false);
        RustCore.DIAGNOSTICS = diagnostics;
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 两个出口各连一个无后继的条件动作，仅用于观察实际选择，不触发延时或外部请求。
    private static final class Graph {
        final Task task = new Task();
        final ManualStartAction start = add(new ManualStartAction());
        final IfConditionAction first = add(new IfConditionAction());
        final IfConditionAction yes = add(new IfConditionAction()), no = add(new IfConditionAction());

        Graph() {
            start.getExecutePin().mutualAddLink(task, first.getInPin());
            first.getOutPin().mutualAddLink(task, yes.getInPin());
            first.getPins().get(3).mutualAddLink(task, no.getInPin());
        }

        <T extends Action> T add(T action) {
            task.addAction(action);
            return action;
        }

        void link(Action source, int out, Action target, int in) {
            source.getPins().get(out).mutualAddLink(task, target.getPins().get(in));
        }

        List<Action> path(boolean answer, Action... values) {
            List<Action> events = new ArrayList<>();
            events.add(first);
            Collections.addAll(events, values);
            events.add(answer ? yes : no);
            return events;
        }
    }

    // 入口前后的控制帧可跨 JNI，任意层数的条件输入都必须在同一轮宿主回调中完成。
    private static final class Trace extends TaskRunnable {
        final List<String> events = new ArrayList<>();
        final Consumer<Trace> before;
        long entered;

        Trace(Graph graph, Consumer<Trace> before) {
            super(graph.task, graph.start);
            this.before = before;
            setDebug(false);
        }

        @Override public void addExecuteProgress(Action action) {
            super.addExecuteProgress(action);
            entered = RustCore.jniCalls();
            events.add(action.getId());
            if (before != null && getProgress() == 1) before.accept(this);
        }

        @Override public void addCalculateProgress(Action action) {
            super.addCalculateProgress(action);
            assertEquals("条件输入逐针跨 JNI", entered, RustCore.jniCalls());
            events.add(action.getId());
        }

        Pin pin(Action original, int index) {
            return getTask().getAction(original.getId()).getPins().get(index);
        }
    }

    // 比较真实动作 ID 的完整交错顺序。只允许预期的非有限值复制错误，且不重放已发生的求值。
    private void verify(Graph graph, List<Action> expected, Consumer<Trace> before,
                        Consumer<Trace> check, boolean reject) {
        List<String> order = new ArrayList<>();
        int count = 0;
        for (Action action : expected) {
            order.add(action.getId());
            if (action instanceof IfConditionAction) count++;
        }
        for (boolean candidate : new boolean[]{false, true}) {
            EngineOptions.configure(candidate);
            Trace run = new Trace(graph, before);
            long start = RustCore.jniCalls();
            try {
                graph.task.execute(run, graph.start, ok -> assertTrue(ok));
                assertFalse("应拒绝非有限值", reject);
            } catch (IllegalArgumentException failure) {
                if (!reject) throw failure;
                assertTrue(failure.getMessage(), failure.getMessage().contains("JSON"));
            }
            long delta = RustCore.jniCalls() - start;
            assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
            assertEquals(candidate, delta > 0);
            assertEquals(count, run.getProgress());
            assertEquals(order, run.events);
            if (check != null) check.accept(run);
            if (candidate) calls += delta;
        }
        pairs++;
        if (reject) failures++;
        steps += count;
        evaluations += expected.size() - count;
    }

    // 只输出合成工作量和运行路径，计数按一侧累计，设备内逐项核验两侧。
    private void emit(String name) throws Exception {
        Bench.emit(new JSONObject().put("kind", "conditions").put("case", name).put("pairs", pairs)
                .put("steps", steps).put("evaluations", evaluations).put("expectedErrors", failures)
                .put("frameJni", calls).put("seed", SEED));
    }

    // 输入内容在副本里按原 intValue 窄化。闭区间检查只排序获得的副本，不改写上游倒序输出。
    @Test public void rangeEndpoints() throws Exception {
        Graph g = new Graph();
        NumberToValueArea area = g.add(new NumberToValueArea());
        CheckNumberInValueArea check = g.add(new CheckNumberInValueArea());
        g.link(area, 2, check, 0);
        g.link(check, 2, g.first, 2);
        for (double[] pair : new double[][]{{-3.9, 2.9}, {2.9, -3.9}, {0.0, -0.0},
                {2147483648.5, -2147483649.5}, {Double.MAX_VALUE, Double.MIN_VALUE}}) {
            int a = (int) pair[0], b = (int) pair[1], low = Math.min(a, b), high = Math.max(a, b);
            area.getPins().get(0).setValue(new PinDouble(pair[0]));
            area.getPins().get(1).setValue(new PinDouble(pair[1]));
            for (double value : new double[]{low, high, (low + (double) high) / 2, Math.nextDown((double) low),
                    Math.nextUp((double) high)}) {
                check.getPins().get(1).setValue(new PinDouble(value));
                verify(g, g.path(value >= low && value <= high, area, check), null, run -> {
                    PinValueArea output = run.pin(area, 2).getValue(PinValueArea.class);
                    PinValueArea input = run.pin(check, 0).getValue(PinValueArea.class);
                    assertNotSame(output, input);
                    assertEquals(a, output.rawMin());
                    assertEquals(b, output.rawMax());
                    assertEquals(low, input.rawMin());
                    assertEquals(high, input.rawMax());
                }, false);
            }
        }
        // 使用时间戳输出真实的长整数，检验 2^32 以上窄化时低 32 位回绕。
        GetTimeAction clock = g.add(new GetTimeAction());
        clock.getPins().get(5).setValue(new PinLong(4_294_967_299L));
        g.link(clock, 4, area, 0);
        area.getPins().get(1).setValue(new PinDouble(-1));
        check.getPins().get(1).setValue(new PinDouble(4));
        verify(g, g.path(false, clock, area, check), null,
                run -> assertEquals(3, run.pin(area, 2).getValue(PinValueArea.class).rawMin()), false);
        emit("endpoints");
    }

    // 同一检查输出直连和经反转各一次，移动决定性输入后验证首停位置及重复读的实际次数。
    @Test public void reorderedSideEffects() throws Exception {
        Graph g = new Graph();
        GetTimeAction clock = g.add(new GetTimeAction());
        NumberRandomAction draw = g.add(new NumberRandomAction());
        NumberToValueArea area = g.add(new NumberToValueArea());
        CheckNumberInValueArea check = g.add(new CheckNumberInValueArea());
        BooleanNotAction not = g.add(new BooleanNotAction());
        BooleanAndAction gate = g.add(new BooleanAndAction());
        Pin decisive = gate.getPins().get(0);
        gate.addPin(2, new Pin(new PinBoolean(), 0, false, true));
        // 毫秒分量 0..999 和 0 构成闭区间，负随机数一定在区间外。
        draw.getPins().get(0).setValue(new PinDouble(-2));
        draw.getPins().get(1).setValue(new PinDouble(-1));
        g.link(clock, 3, area, 0);
        g.link(area, 2, check, 0);
        g.link(draw, 2, check, 1);
        g.link(check, 2, gate, 1);
        g.link(check, 2, not, 0);
        g.link(not, 1, gate, 2);
        g.link(gate, 6, g.first, 2);
        for (boolean reverse : new boolean[]{false, true}) {
            if (reverse) {
                List<Pin> order = new ArrayList<>(gate.getPins());
                Collections.reverse(order.subList(0, 3));
                gate.reorderPins(order);
            }
            for (boolean or : new boolean[]{false, true}) {
                gate.getPins().get(4).getValue(PinSingleSelect.class).setIndex(or ? 1 : 0);
                decisive.setValue(new PinBoolean(or));
                for (boolean stop : new boolean[]{false, true}) {
                    gate.getPins().get(5).setValue(new PinBoolean(stop));
                    List<Action> events = new ArrayList<>(List.of(g.first));
                    if (!stop && !reverse) events.addAll(List.of(clock, area, draw, check));
                    if (!stop || reverse) events.addAll(List.of(clock, area, draw, check, not));
                    if (reverse && (!stop || !or)) events.addAll(List.of(clock, area, draw, check));
                    events.add(gate);
                    events.add(or ? g.yes : g.no);
                    verify(g, events, null, run -> {
                        if (!events.contains(clock)) return;
                        assertTrue(run.pin(clock, 4).getValue(PinLong.class).longValue() > 0);
                        double random = run.pin(draw, 2).getValue(PinDouble.class).doubleValue();
                        assertTrue(random >= -2 && random <= -1);
                    }, false);
                }
            }
        }
        // 删除全部动态输入后保留旧行为，空与为真，空或为假。
        for (Pin input : gate.getDynamicPins()) gate.removePin(g.task, input);
        for (boolean or : new boolean[]{false, true}) {
            gate.getPins().get(1).getValue(PinSingleSelect.class).setIndex(or ? 1 : 0);
            verify(g, g.path(!or, gate), null, null, false);
        }
        emit("reorder");
    }

    // 仅在入口已创建工作图后写入不可存档值。跳过时不读，实际读到时保留原复制异常及前序结果。
    @Test public void skippedInvalidInput() throws Exception {
        Graph g = new Graph();
        NumberToValueArea area = g.add(new NumberToValueArea());
        CheckNumberInValueArea check = g.add(new CheckNumberInValueArea());
        BooleanAndAction gate = g.add(new BooleanAndAction());
        area.getPins().get(0).setValue(new PinDouble(8));
        g.link(area, 2, check, 0);
        g.link(check, 2, gate, 1);
        g.link(gate, 5, g.first, 2);
        for (double value : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            for (boolean stop : new boolean[]{false, true}) {
                gate.getPins().get(4).setValue(new PinBoolean(stop));
                verify(g, stop ? g.path(false, gate) : List.of(g.first, area),
                        run -> run.pin(check, 1).setValue(new PinDouble(value)), run -> {
                            assertEquals(stop ? 0 : 8, run.pin(area, 2).getValue(PinValueArea.class).rawMin());
                            assertTrue(Double.isFinite(check.getPins().get(1).getValue(PinDouble.class).doubleValue()));
                        }, !stop);
            }
        }
        emit("invalid");
    }

    // 每一层使用独立的比较方式及控制出口，共用带时钟和随机输入的条件。走错出口会提前结束。
    @Test public void nestedBranches() throws Exception {
        for (int depth : new int[]{10, 50, 100}) {
            Graph g = new Graph();
            NumberRandomAction draw = g.add(new NumberRandomAction());
            GetTimeAction clock = g.add(new GetTimeAction());
            NumberToValueArea area = g.add(new NumberToValueArea());
            CheckNumberInValueArea check = g.add(new CheckNumberInValueArea());
            BooleanNotAction not = g.add(new BooleanNotAction());
            draw.getPins().get(0).setValue(new PinDouble(1));
            draw.getPins().get(1).setValue(new PinDouble(1));
            clock.getPins().get(5).setValue(new PinLong(1_700_000_000_400L));
            g.link(clock, 3, area, 0);
            g.link(area, 2, check, 0);
            g.link(draw, 2, check, 1);
            g.link(check, 2, not, 0);
            Random source = new Random(SEED);
            IfConditionAction current = g.first;
            List<Action> events = new ArrayList<>();
            for (int i = 0; i < depth; i++) {
                NumberGreaterAction compare = g.add(new NumberGreaterAction());
                BooleanAndAction gate = g.add(new BooleanAndAction());
                double a = source.nextInt(5) - 2, b = source.nextInt(5) - 2;
                if (i == 0) a = -0.0;
                if (i == 0) b = 0.0;
                int mode = i % 6, c = Double.compare(a, b);
                boolean first = new boolean[]{c > 0, c < 0, c == 0, c >= 0, c <= 0, c != 0}[mode];
                boolean or = source.nextBoolean(), stop = source.nextBoolean();
                compare.getPins().get(0).setValue(new PinDouble(a));
                compare.getPins().get(1).setValue(new PinDouble(b));
                compare.getPins().get(2).getValue(PinSingleSelect.class).setIndex(mode);
                gate.getPins().get(3).getValue(PinSingleSelect.class).setIndex(or ? 1 : 0);
                gate.getPins().get(4).setValue(new PinBoolean(stop));
                g.link(compare, 3, gate, 0);
                g.link(not, 1, gate, 1);
                g.link(gate, 5, current, 2);
                events.add(current);
                events.add(compare);
                if (!stop || first != or) events.addAll(List.of(clock, area, draw, check, not));
                events.add(gate);
                IfConditionAction next = i + 1 == depth ? g.yes : g.add(new IfConditionAction());
                // 第二项是 !(1 ∈ [0, 400])，固定为假。
                current.getPins().get(or && first ? 1 : 3).mutualAddLink(g.task, next.getInPin());
                current = next;
            }
            events.add(g.yes);
            verify(g, events, null, null, false);
        }
        emit("nested");
    }
}
