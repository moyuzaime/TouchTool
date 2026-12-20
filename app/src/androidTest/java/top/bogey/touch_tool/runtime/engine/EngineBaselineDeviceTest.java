package top.bogey.touch_tool.runtime.engine;

import android.os.Handler;
import android.os.Looper;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.bool.BooleanAndAction;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.number.NumberGreaterAction;
import top.bogey.touch_tool.bean.action.number.NumberRandomAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.system.GetTimeAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinLong;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** R16 A1、A4。只用固定的局部数据，观察实际调度和主线程消息队列。 */
public class EngineBaselineDeviceTest {
    private static final int COUNT = 300;
    private static final int SEED = 16001;
    private static final long EPOCH = 1_700_000_000_400L;
    private long handles;
    private boolean enabled;
    private boolean diagnostics;

    // 隔离包内启用 JNI 调用计数，不挂会触发单步模式的监听器。
    @Before public void setup() {
        Bench.require("baseline");
        handles = RustCore.activeHandles();
        assertTrue(RustCore.capabilities().supports(RustCapabilities.FRAMES | RustCapabilities.COMPUTE));
        diagnostics = RustCore.DIAGNOSTICS;
        enabled = true;
        RustCore.DIAGNOSTICS = true;
        EngineOptions.configure(false);
    }

    // 恢复开关，检查每个样本都释放了运行态。
    @After public void teardown() {
        if (!enabled) return;
        RustCore.DIAGNOSTICS = diagnostics;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 只将合成事件的摘要和数量写入状态行，完整顺序在设备内逐项断言。
    private static JSONObject evidence(String name, TaskRunnable run, List<String> events) throws Exception {
        CRC32 checksum = new CRC32();
        checksum.update(String.join("\n", events).getBytes(StandardCharsets.UTF_8));
        return new JSONObject().put("kind", "baseline").put("case", name).put("path", run.getExecutionPath())
                .put("steps", run.getProgress()).put("eventCount", events.size()).put("eventCrc32", checksum.getValue());
    }

    private static final class NumericRun extends TaskRunnable {
        final Handler main = new Handler(Looper.getMainLooper());
        final List<TaskInfoSummary.VariableChangeInfo> observed = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        final List<Integer> batches = new ArrayList<>();
        long previous = -1;

        NumericRun(Task task, ManualStartAction start) {
            super(task, start);
            setDebug(false);
        }

        // 写变量后、下一个动作前，排入同一主队列读取刚才的通知。
        void observe() {
            assertTrue(main.post(() -> observed.add(TaskInfoSummary.getInstance().getVariableChangeInfo())));
        }

        // 同一批轨迹在 Java 逐项提交期间无新的原生调用，跨批会再次取轨迹。
        @Override public void addExecuteProgress(Action action) {
            if (getProgress() >= 2) observe();
            super.addExecuteProgress(action);
            long calls = RustCore.jniCalls();
            if (previous != calls) batches.add(0);
            previous = calls;
            int last = batches.size() - 1;
            batches.set(last, batches.get(last) + 1);
            events.add("exec/" + action.getType());
        }

        // 数值公式按真实操作数顺序报告求值，局部常量没有上游求值事件。
        @Override public void addCalculateProgress(Action action) {
            super.addCalculateProgress(action);
            events.add("eval/" + action.getType());
        }
    }

    // 单批预算为 512，601 个业务步必须跨批。每轮的两个变量都产生通知。
    @Test public void numericBatchAndMessages() throws Exception {
        NumberAddAction sum = new NumberAddAction();
        Task task = EngineComputeDeviceTest.program(1, COUNT, 1, sum);
        sum.addPin(3, new Pin(new PinDouble(2), 0, false, true));
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        List<TaskInfoSummary.VariableChangeInfo> writes = new ArrayList<>();
        List<String> events = new ArrayList<>(List.of("exec/FOR_LOGIC"));
        int total = 3;
        for (int i = 1; i <= COUNT; i++) {
            total += i + 2;
            writes.add(new TaskInfoSummary.VariableChangeInfo(task.getVariables().get(0).getId(), new PinInteger(i).toString()));
            writes.add(new TaskInfoSummary.VariableChangeInfo(task.getVariables().get(1).getId(), new PinDouble(total).toString()));
            events.addAll(List.of("exec/SET_VARIABLE", "eval/FOR_LOGIC", "exec/SET_VARIABLE",
                    "eval/GET_VARIABLE", "eval/GET_VARIABLE", "eval/NUMBER_ADD"));
        }
        for (boolean candidate : new boolean[]{false, true}) {
            EngineOptions.configure(candidate);
            NumericRun run = new NumericRun(task, start);
            long before = EngineDiagnostics.snapshot().steps();
            task.execute(run, start, ok -> assertTrue(ok));
            run.observe();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {});
            assertEquals(run.getExecutionFallback(), candidate ? "RUST_COMPUTE" : "JAVA", run.getExecutionPath());
            assertEquals(1 + COUNT * 2, run.getProgress());
            assertEquals(events, run.events);
            assertEquals(writes, run.observed);
            assertEquals(total, ((PinDouble) run.getTask().getVariables().get(1).getSaveValue()).doubleValue(), 0);
            assertEquals(3.0, ((PinDouble) task.getVariables().get(1).getSaveValue()).doubleValue(), 0);
            JSONArray batches = new JSONArray();
            if (candidate) {
                assertEquals(run.getProgress(), EngineDiagnostics.snapshot().steps() - before);
                assertTrue(run.batches.toString(), run.batches.size() > 1 && run.batches.size() < COUNT);
                assertEquals(run.getProgress(), run.batches.stream().mapToInt(Integer::intValue).sum());
                for (int length : run.batches) batches.put(length);
            }
            Bench.emit(evidence("numeric", run, run.events).put("writes", run.observed.size())
                    .put("sum", total).put("batches", batches));
        }
    }

    // 循环体先判断下标，再按短路开关决定是否求值随机和时间输入。
    private static final class Gates {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final ForLoopAction loop = new ForLoopAction();
        final IfConditionAction branch = new IfConditionAction();
        final NumberGreaterAction first = new NumberGreaterAction(), second = new NumberGreaterAction();
        final NumberRandomAction draw = new NumberRandomAction();
        final GetTimeAction clock = new GetTimeAction();
        final BooleanAndAction gate = new BooleanAndAction();
        final DelayAction yes = new DelayAction(), no = new DelayAction();

        Gates(boolean shortCircuit) {
            for (Action a : List.of(start, loop, branch, first, second, draw, clock, gate, yes, no)) task.addAction(a);
            start.getExecutePin().mutualAddLink(task, loop.getInPin());
            loop.getPins().get(3).setValue(new PinInteger(1));
            loop.getPins().get(4).setValue(new PinInteger(8));
            loop.getPins().get(5).setValue(new PinInteger(1));
            loop.getOutPin().mutualAddLink(task, branch.getInPin());
            loop.getPins().get(6).mutualAddLink(task, first.getPins().get(0));
            first.getPins().get(1).setValue(new PinDouble(2));
            first.getPins().get(3).mutualAddLink(task, gate.getPins().get(0));
            draw.getPins().get(2).mutualAddLink(task, second.getPins().get(0));
            clock.getPins().get(3).mutualAddLink(task, second.getPins().get(1));
            second.getPins().get(3).mutualAddLink(task, gate.getPins().get(1));
            gate.getPins().get(4).setValue(new PinBoolean(shortCircuit));
            gate.getPins().get(5).mutualAddLink(task, branch.getPins().get(2));
            yes.getDelay().setValue(new PinValueArea(0, 0));
            no.getDelay().setValue(new PinValueArea(0, 0));
            branch.getOutPin().mutualAddLink(task, yes.getInPin());
            branch.getPins().get(3).mutualAddLink(task, no.getInPin());
        }
    }

    private static final class ControlledRun extends TaskRunnable {
        final Gates graph;
        final int[] draws;
        final List<String> events = new ArrayList<>();
        int reads;

        ControlledRun(Gates graph, int[] draws) {
            super(graph.task, graph.start);
            this.graph = graph;
            this.draws = draws;
            setDebug(false);
        }

        // 注入的是工作图的输入，不替换随机、时钟或控制动作。输入序列只按已消费次数推进。
        @Override public void addExecuteProgress(Action action) {
            super.addExecuteProgress(action);
            if (action instanceof IfConditionAction) {
                Action random = getTask().getAction(graph.draw.getId());
                random.getPins().get(0).setValue(new PinDouble(draws[reads]));
                random.getPins().get(1).setValue(new PinDouble(draws[reads]));
                getTask().getAction(graph.clock.getId()).getPins().get(5).setValue(new PinLong(EPOCH + 1000L * reads));
                events.add("if");
            } else if (action instanceof DelayAction) {
                events.add(action.getId().equals(graph.yes.getId()) ? "yes" : "no");
            } else events.add("loop");
        }

        // 读取真实计算结果并记录每次可观察的输入消耗。
        @Override public void addCalculateProgress(Action action) {
            super.addCalculateProgress(action);
            if (action instanceof NumberRandomAction) {
                double value = action.getPins().get(2).getValue(PinDouble.class).doubleValue();
                assertEquals(draws[reads], value, 0);
                events.add("draw/" + draws[reads++]);
            } else if (action instanceof GetTimeAction) {
                long now = action.getPins().get(4).getValue(PinLong.class).longValue();
                events.add("time/" + now);
            } else if (action instanceof NumberGreaterAction) {
                events.add(action.getId().equals(graph.first.getId()) ? "first" : "second");
            } else events.add(action.getType().name());
        }
    }

    // 固定输入边界令 Math.random 的内部取值不影响结果。真实消费次数由上游计算回调核对。
    @Test public void seededInputsAndShortCircuit() throws Exception {
        Random source = new Random(SEED);
        int[] values = new int[8];
        for (int i = 0; i < values.length; i++) values[i] = source.nextInt(1000);
        for (boolean shortCircuit : new boolean[]{false, true}) {
            Gates graph = new Gates(shortCircuit);
            List<String> expected = new ArrayList<>(List.of("loop"));
            int reads = 0;
            for (int i = 1; i <= 8; i++) {
                expected.addAll(List.of("if", "FOR_LOGIC", "first"));
                boolean yes = false;
                if (!shortCircuit || i > 2) {
                    expected.add("draw/" + values[reads]);
                    expected.add("time/" + (EPOCH + 1000L * reads));
                    expected.add("second");
                    yes = i > 2 && values[reads] > EPOCH % 1000;
                    reads++;
                }
                expected.add("BOOLEAN_AND");
                expected.add(yes ? "yes" : "no");
            }
            for (boolean candidate : new boolean[]{false, true}) {
                EngineOptions.configure(candidate);
                ControlledRun run = new ControlledRun(graph, values);
                graph.task.execute(run, graph.start, ok -> assertTrue(ok));
                assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                assertEquals(17, run.getProgress());
                assertEquals(expected, run.events);
                assertEquals(shortCircuit ? 6 : 8, run.reads);
                Bench.emit(evidence("seeded", run, run.events).put("shortCircuit", shortCircuit)
                        .put("seed", SEED).put("epoch", EPOCH).put("reads", run.reads)
                        .put("events", new JSONArray(run.events)));
            }
        }
    }

    // 两个输入、两个返回出口和工作变量必须持有同一个容器。
    private static PinObject aliases(Task task, boolean changed) {
        PinObject runtime = task.getVariables().get(0).getSaveValue();
        ExecuteTaskAction call = (ExecuteTaskAction) task.getActions(ExecuteTaskAction.class).get(0);
        int count = 0;
        for (Pin pin : call.getDynamicPins()) {
            if (pin.isVertical()) continue;
            assertSame(runtime, pin.getValue());
            count++;
        }
        assertEquals(4, count);
        EngineReplayDeviceTest.contents(runtime, changed);
        return runtime;
    }

    // 取可变的内层数值，防止只复制容器却共享成员。
    private static PinInteger member(PinObject value) {
        return (PinInteger) (value instanceof PinMap map ? map.get(new PinString("k")) : ((PinList) value).get(0));
    }

    // 同一模板的第二个根在第一个根尚未退出时完成，隔离性不依赖调度时机。
    private static void overlap(boolean map, boolean mutate, boolean candidate) throws Exception {
        Task task = EngineReplayDeviceTest.collectionTask(map, mutate);
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        String path = candidate ? (mutate ? "JAVA_FALLBACK" : "RUST_FRAMES") : "JAVA";
        EngineOptions.configure(candidate);
        List<String> order = new ArrayList<>();
        TaskRunnable first = new TaskRunnable(task, start) {
            @Override public void addExecuteProgress(Action action) {
                super.addExecuteProgress(action);
                if (!(action instanceof DelayAction)) return;
                order.add("returned");
                PinObject source = task.getVariables().get(0).getSaveValue();
                PinObject left = aliases(getTask(), mutate);
                PinObject snapshot = (PinObject) left.copy();
                assertNotSame(member(left), member(snapshot));
                TaskRunnable peer = new TaskRunnable(task, start);
                peer.setDebug(false);
                task.execute(peer, start, ok -> {
                    assertTrue(ok);
                    assertEquals(2, EngineDiagnostics.snapshot().activeRuns());
                    order.add("peer-start");
                });
                order.add("peer-returned");
                assertEquals(path, peer.getExecutionPath());
                assertEquals(mutate ? 5 : 4, peer.getProgress());
                PinObject right = aliases(peer.getTask(), mutate);
                assertNotSame(left, right);
                assertNotSame(member(left), member(right));
                assertNotSame(member(left), member(source));
                member(left).setValue(-1);
                assertEquals(-1, member(left).intValue());
                EngineReplayDeviceTest.contents(snapshot, mutate);
                EngineReplayDeviceTest.contents(right, mutate);
                EngineReplayDeviceTest.contents(source, false);
                order.add("isolated");
            }
        };
        first.setDebug(false);
        task.execute(first, start, ok -> {
            assertTrue(ok);
            order.add("start");
        });
        assertEquals(path, first.getExecutionPath());
        assertEquals(mutate ? 5 : 4, first.getProgress());
        assertEquals(List.of("start", "returned", "peer-start", "peer-returned", "isolated"), order);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        Bench.emit(evidence("overlap", first, order).put("collection", map ? "map" : "list")
                .put("childWrite", mutate).put("roots", 2).put("aliases", 4).put("events", new JSONArray(order)));
    }

    @Test public void overlappingRoots() throws Exception {
        for (boolean map : new boolean[]{false, true})
            for (boolean mutate : new boolean[]{false, true})
                for (boolean candidate : new boolean[]{false, true})
                    overlap(map, mutate, candidate);
    }
}
