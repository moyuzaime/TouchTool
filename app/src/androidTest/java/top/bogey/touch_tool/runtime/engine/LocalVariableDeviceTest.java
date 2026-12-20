package top.bogey.touch_tool.runtime.engine;

import android.os.Looper;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.bool.BooleanNotAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskInfoSummary.VariableChangeInfo;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 最小局部赋值链。通过主队列观察真实通知，保留相同变量重复写入的每一次事件。 */
public class LocalVariableDeviceTest {
    private long handles;
    private boolean enabled, diagnostics;

    @Before public void setup() {
        Bench.require("r18");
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

    // A=初值，B=A，B=A，A=新值，B=A。重复读取共享同一个 GET 输出。
    private static final class Graph {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final Variable a, b;
        final SetVariableAction first, mirror, repeat, replace, last;
        final GetVariableAction read;

        Graph(PinObject initial, PinObject value, PinObject next) {
            a = new Variable((PinObject) initial.copy());
            b = new Variable((PinObject) initial.copy());
            task.addVariable(a);
            task.addVariable(b);
            task.addAction(start);
            first = new SetVariableAction(a);
            mirror = new SetVariableAction(b);
            repeat = new SetVariableAction(b);
            replace = new SetVariableAction(a);
            last = new SetVariableAction(b);
            read = new GetVariableAction(a);
            task.addAction(read);
            Pin previous = start.getExecutePin();
            for (SetVariableAction set : List.of(first, mirror, repeat, replace, last)) {
                task.addAction(set);
                previous.mutualAddLink(task, set.getInPin());
                previous = set.getOutPin();
            }
            first.getPins().get(2).setValue(value.copy());
            replace.getPins().get(2).setValue(next.copy());
            for (SetVariableAction set : List.of(mirror, repeat, last))
                read.getPins().get(0).mutualAddLink(task, set.getPins().get(2));
        }

        VariableChangeInfo message(Variable variable, String value) {
            return new VariableChangeInfo(variable.getId(), value);
        }
    }

    // 只在隔离测试进程观察本图两个 ID，按消息对象身份识别同值重复投递。尾部主队列屏障后再比较。
    private static List<VariableChangeInfo> execute(Graph g, TaskRunnable run) {
        var inst = InstrumentationRegistry.getInstrumentation();
        var summary = TaskInfoSummary.getInstance();
        List<VariableChangeInfo> events = new ArrayList<>();
        AtomicReference<VariableChangeInfo> last = new AtomicReference<>();
        inst.runOnMainSync(() -> {
            last.set(summary.getVariableChangeInfo());
            Looper.getMainLooper().setMessageLogging(ignored -> {
                var item = summary.getVariableChangeInfo();
                if (item == null || last.getAndSet(item) == item) return;
                if (g.a.getId().equals(item.varId()) || g.b.getId().equals(item.varId())) events.add(item);
            });
        });
        try {
            g.task.execute(run, g.start, ok -> assertTrue(ok));
        } finally {
            inst.runOnMainSync(() -> Looper.getMainLooper().setMessageLogging(null));
        }
        return events;
    }

    // 浮点用装箱值比较，区分正负零。范围消息按原 toString 排序，声明和存档不随工作副本改变。
    private static void exact(PinObject expected, PinObject actual) {
        assertNotSame(expected, actual);
        assertEquals(expected.getClass(), actual.getClass());
        if (expected instanceof PinNumber<?> n) assertEquals(n.getValue(), ((PinNumber<?>) actual).getValue());
        else if (expected instanceof PinValueArea area)
            assertEquals(area.packedEndpoints(), ((PinValueArea) actual).packedEndpoints());
        else assertEquals(expected, actual);
    }

    @Test public void localTypesAndNotifications() throws Exception {
        PinObject[][] samples = {
                {new PinBoolean(), new PinBoolean(true), new PinBoolean(false)},
                {new PinInteger(1), new PinInteger(Integer.MIN_VALUE), new PinInteger(Integer.MAX_VALUE)},
                {new PinLong(1), new PinLong(9_007_199_254_740_993L), new PinLong(Long.MIN_VALUE)},
                {new PinFloat(1), new PinFloat(-0.0f), new PinFloat(0.125f)},
                {new PinDouble(1), new PinDouble(-0.0), new PinDouble(-123.456789)},
                {new PinValueArea(1, 2), new PinValueArea(7, -8), new PinValueArea(3, -4)},
                {new PinString("初值"), new PinString(""), new PinString("换行\n😀")}
        };
        for (PinObject[] values : samples) {
            Graph g = new Graph(values[0], values[1], values[2]);
            String value = values[1].toString(), next = values[2].toString();
            var expected = List.of(g.message(g.a, value), g.message(g.b, value), g.message(g.b, value),
                    g.message(g.a, next), g.message(g.b, next));
            for (boolean candidate : new boolean[]{false, true}) {
                EngineOptions.configure(candidate);
                TaskRunnable run = new TaskRunnable(g.task, g.start);
                run.setDebug(false);
                var trace = run.enableExecutionTrace(48);
                long before = RustCore.jniCalls();
                var events = execute(g, run);
                long jni = RustCore.jniCalls() - before;
                assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                assertEquals(expected, events);
                assertEquals(5, run.getProgress());
                assertEquals(0, trace.dropped());
                assertEquals(20, trace.snapshot().size());
                Task copy = run.getTask();
                var a = copy.getVariable(g.a.getId()).getSaveValue();
                var b = copy.getVariable(g.b.getId()).getSaveValue();
                exact(values[2], a);
                exact(values[2], b);
                assertNotSame(a, b);
                PinObject old = copy.getAction(g.mirror.getId()).getPins().get(2).getValue();
                PinObject repeated = copy.getAction(g.repeat.getId()).getPins().get(2).getValue();
                exact(values[1], old);
                exact(values[1], repeated);
                assertNotSame(old, repeated);
                exact(values[0], g.a.getSaveValue());
                exact(values[0], g.b.getSaveValue());
                assertEquals(handles, RustCore.activeHandles());
                Bench.emit(new JSONObject().put("kind", "localValues").put("type", PinStorage.classify(values[0]).name())
                        .put("path", run.getExecutionPath()).put("messages", events.size()).put("jni", jni)
                        .put("steps", run.getProgress()).put("events", trace.snapshot().size()));
            }
        }
    }

    // 根任务二次写入已完成、通知尚未排队时重入同一存档，交替停止内层或外层。
    @Test public void reentrantStop() throws Exception {
        Graph g = new Graph(new PinInteger(0), new PinInteger(17), new PinInteger(-3));
        for (boolean stopOuter : new boolean[]{false, true}) {
            List<VariableChangeInfo> expected = new ArrayList<>(List.of(
                    g.message(g.a, "17"), g.message(g.a, "91"), g.message(g.b, "91")));
            if (stopOuter) expected.addAll(List.of(g.message(g.b, "91"), g.message(g.a, "-3"), g.message(g.b, "-3")));
            expected.add(g.message(g.b, "17"));
            if (!stopOuter) expected.addAll(List.of(g.message(g.b, "17"), g.message(g.a, "-3"), g.message(g.b, "-3")));
            for (boolean candidate : new boolean[]{false, true}) {
                EngineOptions.configure(candidate);
                TaskRunnable inner = new TaskRunnable(g.task, g.start) {
                    @Override public void addExecuteProgress(Action action) {
                        super.addExecuteProgress(action);
                        assertEquals(2, EngineDiagnostics.snapshot().activeRuns());
                        if (getProgress() == 1) action.getPins().get(2).setValue(new PinInteger(91));
                    }
                    @Override public void traceWrite(Action action) {
                        super.traceWrite(action);
                        if (!stopOuter && getProgress() == 2) stop();
                    }
                };
                TaskRunnable outer = new TaskRunnable(g.task, g.start) {
                    @Override public void traceWrite(Action action) {
                        super.traceWrite(action);
                        if (getProgress() != 2) return;
                        g.task.execute(inner, g.start, ok -> assertTrue(ok));
                        assertEquals(1, EngineDiagnostics.snapshot().activeRuns());
                        if (stopOuter) stop();
                    }
                };
                outer.setDebug(false);
                inner.setDebug(false);
                long before = RustCore.jniCalls();
                var events = execute(g, outer);
                long jni = RustCore.jniCalls() - before;
                assertEquals(expected, events);
                for (var run : List.of(outer, inner)) {
                    assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                    boolean stopped = (run == outer) == stopOuter;
                    assertEquals(stopped, run.isCurrentInterrupt());
                    assertEquals(stopped ? 2 : 5, run.getProgress());
                    int saved = stopped ? (run == outer ? 17 : 91) : -3;
                    exact(new PinInteger(saved), run.getTask().getVariable(g.b.getId()).getSaveValue());
                }
                assertNotSame(outer.getTask(), inner.getTask());
                exact(new PinInteger(0), g.a.getSaveValue());
                exact(new PinInteger(0), g.b.getSaveValue());
                assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
                assertEquals(handles, RustCore.activeHandles());
                Bench.emit(new JSONObject().put("kind", "reentrantWrite").put("path", outer.getExecutionPath())
                        .put("stopOuter", stopOuter).put("outer", outer.getProgress()).put("inner", inner.getProgress())
                        .put("messages", events.size()).put("jni", jni));
            }
        }
    }

    // 断开第二个 GET，改用常量。最后一次反转仍须按需读取当时 A 的值。
    @Test public void mixedConstants() {
        Graph g = new Graph(new PinBoolean(false), new PinBoolean(true), new PinBoolean(false));
        Pin constant = g.repeat.getPins().get(2);
        constant.clearLinks(g.task);
        constant.setValue(new PinBoolean(false));
        BooleanNotAction not = new BooleanNotAction();
        g.task.addAction(not);
        g.read.getPins().get(0).mutualAddLink(g.task, not.getPins().get(0));
        not.getPins().get(1).mutualAddLink(g.task, g.last.getPins().get(2));
        for (boolean candidate : new boolean[]{false, true}) {
            EngineOptions.configure(candidate);
            TaskRunnable run = new TaskRunnable(g.task, g.start);
            run.setDebug(false);
            var events = execute(g, run);
            assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
            assertEquals(List.of(g.message(g.a, "true"), g.message(g.b, "true"), g.message(g.b, "false"),
                    g.message(g.a, "false"), g.message(g.b, "true")), events);
            exact(new PinBoolean(true), run.getTask().getVariable(g.b.getId()).getSaveValue());
        }
    }

    // 只打开会话检验回退，不执行不受支持的图，尤其不实际持久化或读取全局变量。
    private void reject(Graph g) {
        TaskRunnable run = new TaskRunnable(g.task, g.start);
        run.setDebug(false);
        long fallback = EngineDiagnostics.snapshot().fallbacks();
        try (EngineSession session = EngineSession.open(g.task, run, g.start)) {
            assertEquals("JAVA_FALLBACK", run.getExecutionPath());
            assertFalse(session.execute(ok -> fail("不应进入业务")));
        }
        assertEquals(fallback + 1, EngineDiagnostics.snapshot().fallbacks());
        assertEquals(0, run.getProgress());
        assertEquals(handles, RustCore.activeHandles());
    }

    private void reject(Consumer<Graph> edit) {
        Graph g = new Graph(new PinInteger(0), new PinInteger(1), new PinInteger(2));
        edit.accept(g);
        reject(g);
    }

    @Test public void fallbackBeforeEffects() {
        EngineOptions.configure(true);
        reject(g -> g.task.removeVariable(g.b.getId()));
        reject(g -> g.task.addAction(new GetVariableAction(new Variable(new PinInteger()))));
        reject(g -> g.a.setSaveValue(new PinLong(2)));
        reject(g -> g.b.setSaveValue(null));
        reject(g -> g.first.getPins().get(2).setValue(new PinLong(2)));
        reject(g -> g.last.getPins().get(3).setValue(new PinBoolean(true)));
        reject(g -> g.repeat.getPins().get(2).setUid("invalid"));
        reject(g -> g.read.getPins().get(0).setUid("invalid"));
        reject(g -> g.first.getPins().get(2).getValue(PinInteger.class).setValue(null));
        reject(g -> g.read.getPins().get(0).getLinks().remove(g.mirror.getPins().get(2).getId()));
        reject(g -> g.last.getOutPin().mutualAddLink(g.task, g.mirror.getInPin()));
        reject(new Graph(new PinString("ok"), new PinString(), new PinString("end")));
        reject(new Graph(new PinList(new PinInteger()), new PinList(new PinInteger()), new PinList(new PinInteger())));
        Graph bad = new Graph(new PinDouble(), new PinDouble(1), new PinDouble(2));
        bad.first.getPins().get(2).setValue(new PinDouble(Double.POSITIVE_INFINITY));
        reject(bad);
    }
}
