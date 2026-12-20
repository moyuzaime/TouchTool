package top.bogey.touch_tool.runtime.adapter;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.SequenceExecuteAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.bool.BooleanAndAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.engine.EngineSession;
import top.bogey.touch_tool.runtime.engine.TaskSnapshot;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustError;
import top.bogey.touch_tool.runtime.nativecore.RustFrames;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.thread.BranchMonitor;

import static org.junit.Assert.*;

/** T07 / T08 在隔离包跑真实任务，分支仅替换服务的提交入口。 */
public class TaskFramesDeviceTest {
    private long handles;
    private boolean enabled;

    @Before public void setup() {
        Bench.require("engine");
        handles = RustCore.activeHandles();
        assertTrue(RustCore.capabilities().supports(RustCapabilities.FRAMES));
        enabled = true;
        EngineOptions.configure(true);
    }

    @After public void teardown() {
        if (!enabled) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
        assertEquals(0, EngineOptions.leasedBytes());
    }

    private static DelayAction delay(int milliseconds) {
        DelayAction action = new DelayAction();
        action.getDelay().setValue(new PinValueArea(milliseconds, milliseconds));
        return action;
    }

    private static ExecuteTaskAction call(Task owner, Task target) {
        ExecuteTaskAction action = new ExecuteTaskAction();
        owner.addAction(action);
        action.setTask(target);
        action.sync(owner, target);
        return action;
    }

    private static TaskRunnable execute(Task root, ManualStartAction start) {
        TaskRunnable run = new TaskRunnable(root, start);
        run.setDebug(false);
        root.execute(run, start, ok -> assertTrue(ok));
        return run;
    }

    // 两层调用、第二返回出口、输入透传、父级变量写入和运行实例隔离。
    @Test public void nestedReturn() {
        Task root = new Task(), child = new Task(), leaf = new Task();
        root.addTask(child);
        child.addTask(leaf);
        ManualStartAction start = new ManualStartAction();
        root.addAction(start);
        Variable parent = new Variable(new PinInteger(1));
        root.addVariable(parent);
        CustomStartAction first = new CustomStartAction(), second = new CustomStartAction();
        CustomEndAction firstEnd = new CustomEndAction(), secondEnd = new CustomEndAction();
        Pin parameter = new Pin(new PinInteger(2), 0, true, true);
        first.addPin(parameter);
        Pin input = new Pin(new PinInteger(3), 0, true, true);
        second.addPin(input);
        Pin value = new Pin(new PinInteger(4), 0, false, true);
        Pin alternate = new Pin(new PinExecute(), 0, false, true);
        firstEnd.addPin(value);
        firstEnd.addPin(alternate);
        child.addAction(first);
        child.addAction(firstEnd);
        leaf.addAction(second);
        leaf.addAction(secondEnd);
        SetVariableAction write = new SetVariableAction(parent);
        GetVariableAction read = new GetVariableAction(parent);
        leaf.addAction(write);
        child.addAction(read);
        second.getOutPin().mutualAddLink(leaf, write.getInPin());
        input.mutualAddLink(leaf, write.getPins().get(2));
        write.getOutPin().mutualAddLink(leaf, secondEnd.getInPin());
        read.getPins().get(0).mutualAddLink(child, value);
        ExecuteTaskAction inner = call(child, leaf);
        first.getOutPin().mutualAddLink(child, inner.getPinByUid(second.getOutPin().getUid()));
        parameter.mutualAddLink(child, inner.getPinByUid(input.getUid()));
        inner.getFirstOutExecutePin().mutualAddLink(child, alternate);
        ExecuteTaskAction outer = call(root, child);
        start.getExecutePin().mutualAddLink(root, outer.getPinByUid(first.getOutPin().getUid()));
        DelayAction tail = delay(0);
        root.addAction(tail);
        outer.getPinByUid(alternate.getUid()).mutualAddLink(root, tail.getInPin());
        for (boolean nativeMode : new boolean[]{false, true}) {
            EngineOptions.configure(nativeMode);
            for (int n : new int[]{17, 21}) {
                outer.getPinByUid(parameter.getUid()).setValue(new PinInteger(n));
                var before = EngineDiagnostics.snapshot();
                TaskRunnable run = execute(root, start);
                assertEquals(EngineDiagnostics.lastFallback(), before.nativeRuns() + (nativeMode ? 1 : 0),
                        EngineDiagnostics.snapshot().nativeRuns());
                assertEquals(8, run.getProgress());
                assertEquals(root.getId(), run.getTask().getId());
                assertNotSame(root, run.getTask());
                assertEquals(n, run.getTask().getAction(outer.getId()).getPinByUid(value.getUid())
                        .getValue(PinInteger.class).intValue());
                assertEquals(1, ((PinInteger) parent.getSaveValue()).intValue());
                assertEquals(n, ((PinInteger) run.getTask().upFindVariable(parent.getId()).getSaveValue()).intValue());
            }
        }
    }

    @Test public void sequenceLoopsAndBreak() {
        Task task = new Task();
        ManualStartAction start = new ManualStartAction();
        SequenceExecuteAction sequence = new SequenceExecuteAction();
        ForLoopAction outer = new ForLoopAction(), inner = new ForLoopAction();
        IfConditionAction test = new IfConditionAction();
        DelayAction inside = delay(0), after = delay(0), sibling = delay(0), tail = delay(0);
        for (Action action : new Action[]{start, sequence, outer, inner, test, inside, after, sibling, tail})
            task.addAction(action);
        sequence.addPin(2, new Pin(new PinExecute(), 0, true, true));
        start.getExecutePin().mutualAddLink(task, sequence.getPins().get(0));
        sequence.getDynamicPins().get(0).mutualAddLink(task, outer.getInPin());
        sequence.getDynamicPins().get(1).mutualAddLink(task, sibling.getInPin());
        sequence.getPins().get(4).mutualAddLink(task, tail.getInPin());
        outer.getOutPin().mutualAddLink(task, inner.getInPin());
        outer.getPins().get(4).setValue(new PinInteger(3));
        outer.getPins().get(5).setValue(new PinInteger(0));
        outer.getPins().get(7).mutualAddLink(task, after.getInPin());
        inner.getPins().get(3).setValue(new PinInteger(5));
        inner.getPins().get(4).setValue(new PinInteger(1));
        inner.getPins().get(5).setValue(new PinInteger(-2));
        inner.getOutPin().mutualAddLink(task, test.getInPin());
        test.getOutPin().mutualAddLink(task, inner.getPins().get(2));
        inner.getPins().get(7).mutualAddLink(task, inside.getInPin());
        for (boolean shouldBreak : new boolean[]{true, false}) {
            test.getPins().get(2).setValue(new PinBoolean(shouldBreak));
            for (boolean nativeMode : new boolean[]{false, true}) {
                EngineOptions.configure(nativeMode);
                var before = EngineDiagnostics.snapshot();
                TaskRunnable run = execute(task, start);
                assertEquals(EngineDiagnostics.lastFallback(), before.nativeRuns() + (nativeMode ? 1 : 0),
                        EngineDiagnostics.snapshot().nativeRuns());
                assertEquals(shouldBreak ? 17 : 20, run.getProgress());
                assertEquals(shouldBreak ? 5 : 1, run.getTask().getAction(inner.getId()).getPins().get(6)
                        .getValue(PinInteger.class).intValue());
                assertEquals(3, run.getTask().getAction(outer.getId()).getPins().get(6)
                        .getValue(PinInteger.class).intValue());
            }
        }
    }

    @Test public void orderedDynamicInputsAndShortCircuit() {
        for (int n : new int[]{10, 50, 100}) {
            Task task = new Task();
            Variable sum = new Variable(new PinDouble());
            task.addVariable(sum);
            ManualStartAction start = new ManualStartAction();
            task.addAction(start);
            Pin source = start.getExecutePin();
            for (int i = 0; i < n - 1; i++) {
                IfConditionAction branch = new IfConditionAction();
                task.addAction(branch);
                branch.getPins().get(2).setValue(new PinBoolean(true));
                source.mutualAddLink(task, branch.getInPin());
                source = branch.getOutPin();
            }
            IfConditionAction condition = new IfConditionAction();
            BooleanAndAction gate = new BooleanAndAction(), second = new BooleanAndAction();
            SetVariableAction write = new SetVariableAction(sum);
            NumberAddAction add = new NumberAddAction();
            for (Action action : new Action[]{condition, gate, second, write, add}) task.addAction(action);
            source.mutualAddLink(task, condition.getInPin());
            gate.getPins().get(5).mutualAddLink(task, condition.getPins().get(2));
            second.getPins().get(5).mutualAddLink(task, gate.getPins().get(1));
            condition.getPins().get(3).mutualAddLink(task, write.getInPin());
            for (int i = 2; i < n; i++)
                add.addPin(add.getPins().size() - 1, new Pin(new PinDouble(), 0, false, true));
            List<Pin> inputs = add.getDynamicPins();
            for (int i = 0; i < n; i++) inputs.get(i).setValue(new PinDouble(i + 1));
            add.getPins().get(2).mutualAddLink(task, write.getPins().get(2));
            for (boolean shortCircuit : new boolean[]{true, false}) {
                gate.getPins().get(4).setValue(new PinBoolean(shortCircuit));
                TaskRunnable run = new TaskRunnable(task, start);
                run.setDebug(false);
                int[] calls = {0};
                run.addListener(new ITaskListener() {
                    @Override public void onCalculate(TaskRunnable r, Action action) {
                        if (action.getId().equals(second.getId())) calls[0]++;
                    }
                });
                long before = EngineDiagnostics.snapshot().nativeRuns();
                task.execute(run, start, ok -> assertTrue(ok));
                assertEquals(EngineDiagnostics.lastFallback(), before + 1, EngineDiagnostics.snapshot().nativeRuns());
                assertEquals(n + 1, run.getProgress());
                assertEquals(shortCircuit ? 0 : 1, calls[0]);
                assertEquals(n * (n + 1) / 2.0, ((PinDouble) run.getTask().upFindVariable(sum.getId())
                        .getSaveValue()).doubleValue(), 0);
            }
        }
    }

    // 保持普通计划缓存开启，仅切换控制帧计划缓存。
    private static void configureFrames(boolean cache) {
        if (cache) EngineOptions.configure(EnumSet.allOf(EngineOptions.Feature.class));
        else EngineOptions.configure(true);
    }

    // 快照分项和完整执行使用相同的三卡图。
    public static Task frameProbe() {
        Task root = new Task();
        ManualStartAction start = new ManualStartAction();
        IfConditionAction condition = new IfConditionAction();
        DelayAction tail = delay(0);
        root.addAction(start);
        root.addAction(condition);
        root.addAction(tail);
        start.getExecutePin().mutualAddLink(root, condition.getInPin());
        condition.getPins().get(2).setValue(new PinBoolean(true));
        condition.getOutPin().mutualAddLink(root, tail.getInPin());
        return root;
    }

    // 对照常规副本的全部序列化字段和执行版本，同时验证两次运行之间无可变引用泄漏。
    @Test public void frameCopyContract() {
        Task task = frameProbe();
        Action condition = task.getActions().get(1);
        condition.setDescription("备注 \"\\\n😀");
        condition.setPos(-22, 17);
        Task normal = TaskFrames.copyTask(task);
        Task first = FrameCopy.tryCopy(task);
        Task second = FrameCopy.tryCopy(task);
        assertNotNull(first);
        assertNotNull(second);
        var expected = GsonUtil.gson.toJsonTree(normal.getActions());
        assertEquals(expected, GsonUtil.gson.toJsonTree(first.getActions()));
        assertTrue(TaskSnapshot.capture(normal).sameProgram(TaskSnapshot.capture(first)));
        for (int i = 0; i < task.getActions().size(); i++) {
            Action copy = first.getActions().get(i);
            for (Task other : new Task[]{task, second}) {
                Action original = other.getActions().get(i);
                assertNotSame(original, copy);
                for (int j = 0; j < copy.getPins().size(); j++) {
                    Pin originalPin = original.getPins().get(j), pin = copy.getPins().get(j);
                    assertNotSame(originalPin, pin);
                    assertNotSame(originalPin.getLinks(), pin.getLinks());
                    assertNotSame(originalPin.getValue(), pin.getValue());
                }
            }
        }
        ((DelayAction) first.getActions().get(2)).getDelay().setValue(new PinValueArea(4, 4));
        assertFalse(TaskSnapshot.capture(first).sameProgram(TaskSnapshot.capture(normal)));
        ((ManualStartAction) first.getActions().get(0)).getExecutePin().clearLinks(first);
        assertEquals(expected, GsonUtil.gson.toJsonTree(second.getActions()));
        assertEquals(expected, GsonUtil.gson.toJsonTree(TaskFrames.copyTask(task).getActions()));

        // 非固定图完整退回常规副本，端点读取也不得改写原始顺序。
        Pin duration = ((DelayAction) task.getActions().get(2)).getDelay();
        PinValueArea reversed = new PinValueArea(4, 1);
        long before = reversed.packedEndpoints();
        duration.setValue(reversed);
        assertNull(FrameCopy.tryCopy(task));
        assertEquals(before, reversed.packedEndpoints());
        task = frameProbe();
        task.addVariable(new Variable(new PinInteger(1)));
        assertNull(FrameCopy.tryCopy(task));
        task = frameProbe();
        task.addTask(new Task());
        assertNull(FrameCopy.tryCopy(task));
        task = frameProbe();
        task.addAction(new SequenceExecuteAction());
        assertNull(FrameCopy.tryCopy(task));
        task = frameProbe();
        task.getActions().get(1).getPins().get(2).getLinks().put("pin", "action");
        assertNull(FrameCopy.tryCopy(task));
        task = frameProbe();
        for (int i = 0; i < 14; i++) task.addAction(delay(0));
        assertNull(FrameCopy.tryCopy(task));
    }

    private enum Probe { PLAN, COPY, LAYOUT }

    // 原有帧计划和树副本单独测量。只读槽位直接对常规无帧缓存，不能跨组相加推算收益。
    @Test public void framePlanReuse() throws Exception { measureFrames(Probe.PLAN); }
    @Test public void frameCopyReuse() throws Exception { measureFrames(Probe.COPY); }
    @Test public void frameLayoutReuse() throws Exception { measureFrames(Probe.LAYOUT); }

    private static void configureProbe(Probe probe, boolean enabled) {
        switch (probe) {
            case PLAN -> configureFrames(enabled);
            case COPY -> EngineOptions.configure(EnumSet.allOf(EngineOptions.Feature.class), enabled);
            case LAYOUT -> {
                if (enabled) EngineOptions.configureFrameLayout(EnumSet.allOf(EngineOptions.Feature.class));
                else EngineOptions.configure(true);
            }
        }
    }

    // 等量预热，两组各按相反次序交错。每个区段单独清空计划并记录冷准备和连续一百次启动。
    private void measureFrames(Probe probe) throws Exception {
        boolean copyTrial = probe == Probe.COPY;
        String kind = switch (probe) {
            case PLAN -> "framePlan";
            case COPY -> "frameCopy";
            case LAYOUT -> "frameLayout";
        };
        assertTrue(RustCore.capabilities().supports(RustCapabilities.FRAME_PLAN));
        Task root = frameProbe();
        var start = (ManualStartAction) root.getActions().get(0);
        Action condition = root.getActions().get(1);
        boolean old = RustCore.DIAGNOSTICS;
        try {
            RustCore.DIAGNOSTICS = true;
            for (boolean enabled : new boolean[]{false, true}) {
                configureProbe(probe, enabled);
                for (int i = 0; i < 25; i++) assertEquals(2, execute(root, start).getProgress());
            }
            boolean[] order = {false, true, true, false};
            for (int block = 0; block < order.length; block++) {
                boolean cache = copyTrial || order[block];
                boolean compact = copyTrial && order[block];
                boolean layout = probe == Probe.LAYOUT && order[block];
                configureProbe(probe, order[block]);
                var before = EngineDiagnostics.snapshot();
                TaskRunnable first = execute(root, start);
                assertEquals(first.getExecutionFallback(), "RUST_FRAMES", first.getExecutionPath());
                assertEquals(2, first.getProgress());
                var cold = EngineDiagnostics.snapshot();
                assertEquals(1, cold.compiles() - before.compiles());
                // 每段冷启动后均变更位置和同长度备注，两者不进入执行版本。
                condition.setPos(7 + block, 12);
                condition.setDescription("显示备注" + block);
                long[] times = new long[100];
                JSONObject baseline = Bench.resources();
                long transferred = RustCore.transferBytes();
                long calls = RustCore.jniCalls();
                long jniNs = RustCore.jniNanos();
                long beforeCopies = FrameCopy.completed();
                long beforeLayouts = EngineOptions.layoutHits();
                long allocation = Bench.art("bytes-allocated");
                for (int i = 0; i < times.length; i++) {
                    long begin = System.nanoTime();
                    TaskRunnable run = execute(root, start);
                    times[i] = System.nanoTime() - begin;
                    assertEquals(run.getExecutionFallback(), "RUST_FRAMES", run.getExecutionPath());
                    assertEquals(2, run.getProgress());
                }
                long afterAllocation = Bench.art("bytes-allocated");
                long transferredBytes = RustCore.transferBytes() - transferred;
                long hotCalls = RustCore.jniCalls() - calls;
                long hotJniNs = RustCore.jniNanos() - jniNs;
                var hot = EngineDiagnostics.snapshot();
                assertEquals(cache ? 100 : 0, hot.planHits() - cold.planHits());
                assertEquals(cache ? 0 : 100, hot.compiles() - cold.compiles());
                assertEquals(cache, hot.cachedBytes() > 0);
                assertTrue(hot.cachedBytes() <= 16L * 1024 * 1024);
                assertEquals(handles + (cache ? 1 : 0), RustCore.activeHandles());
                assertEquals(0, hot.activeRuns());
                assertEquals(0, EngineOptions.leasedBytes());
                JSONObject after = Bench.resources();
                long copies = FrameCopy.completed() - beforeCopies;
                long layouts = EngineOptions.layoutHits() - beforeLayouts;
                assertEquals(compact ? 100 : 0, copies);
                assertEquals(layout ? 100 : 0, layouts);
                Bench.emit(new JSONObject().put("kind", kind).put("cache", cache)
                        .put("compact", compact).put("copies", copies)
                        .put("layout", layout).put("layoutHits", layouts)
                        .put("block", block).put("order", block < 2 ? "off-on" : "on-off")
                        .put("coldCompileNs", cold.compileNanos() - before.compileNanos())
                        .put("coldPrepareNs", cold.prepareNanos() - before.prepareNanos())
                        .put("hits", hot.planHits() - cold.planHits()).put("runNs", new JSONArray(times))
                        .put("compiles", hot.compiles() - cold.compiles())
                        .put("compileNs", hot.compileNanos() - cold.compileNanos())
                        .put("jniCalls", hotCalls).put("jniNs", hotJniNs)
                        .put("prepareNs", hot.prepareNanos() - cold.prepareNanos())
                        .put("alloc", allocation < 0 || afterAllocation < 0 ? -1 : afterAllocation - allocation)
                        .put("bytes", transferredBytes).put("cachedBytes", hot.cachedBytes())
                        .put("before", baseline).put("after", after));
            }
        } finally {
            RustCore.DIAGNOSTICS = old;
        }
    }

    // 真实子任务和动态出口。只替换等待时钟，按实际执行顺序比较工作副本。
    private static final class Observed extends TaskRunnable {
        final List<Long> waits = new ArrayList<>();
        Observed(Task task, ManualStartAction entry) {
            super(task, entry);
            setDebug(false);
        }
        @Override public void sleep(long millis) { waits.add(millis); }
    }

    private static void checkWaits(Task root, ManualStartAction start, long... expected) {
        Observed run = new Observed(root, start);
        root.execute(run, start, ok -> assertTrue(ok));
        assertEquals(run.getExecutionFallback(), "RUST_FRAMES", run.getExecutionPath());
        assertEquals(expected.length, run.waits.size());
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], run.waits.get(i).longValue());
    }

    // 两个隔离试验都应拒绝异常形状，不应在构造器按类型恢复时掩盖错位。
    private static void assertRejectedCopy(Task root) {
        assertNull(FrameCopy.tryCopy(root));
        assertNull(FrameCopy.fixed(root));
    }

    @Test public void frameLayoutRejectsReorderedPinsAndInvalidIds() {
        Task task = frameProbe();
        var conditions = task.getActions().get(1).getPins();
        Collections.swap(conditions, 1, 3);
        assertRejectedCopy(task);
        task = frameProbe();
        Collections.swap(task.getActions().get(0).getPins(), 9, 10);
        assertRejectedCopy(task);
        task = frameProbe();
        Collections.swap(task.getActions().get(2).getPins(), 0, 1);
        assertRejectedCopy(task);
        task = frameProbe();
        var pins = task.getActions().get(1).getPins();
        pins.get(3).setUid(pins.get(1).getUid());
        assertRejectedCopy(task);
        task = frameProbe();
        pins = task.getActions().get(1).getPins();
        pins.get(3).setId(pins.get(1).getId());
        assertRejectedCopy(task);
        task = frameProbe();
        task.getActions().get(0).getPins().get(0).setUid("");
        assertRejectedCopy(task);
        task = frameProbe();
        task.getActions().get(2).getPins().get(2).setOwnerId("other");
        assertRejectedCopy(task);
        task = frameProbe();
        task.getActions().get(1).getPins().get(2).setOut(true);
        assertRejectedCopy(task);
        task = frameProbe();
        task.getActions().get(0).getPins().get(4).getLinks().put("dangling", "other");
        assertRejectedCopy(task);
        task = frameProbe();
        Pin duration = ((DelayAction) task.getActions().get(2)).getDelay();
        for (var range : new PinValueArea[]{new PinValueArea(1, 2), new PinValueArea(8, 1),
                new PinValueArea(-1, -1), new PinValueArea(Integer.MIN_VALUE, Integer.MAX_VALUE)}) {
            duration.setValue(range);
            long unchanged = range.packedEndpoints();
            assertRejectedCopy(task);
            assertEquals(unchanged, range.packedEndpoints());
        }
        duration.setValue(new PinValueArea(Integer.MAX_VALUE, Integer.MAX_VALUE));
        Task copy = FrameCopy.fixed(task);
        assertNotNull(copy);
        assertTrue(TaskSnapshot.capture(TaskFrames.copyTask(task)).sameProgram(TaskSnapshot.capture(copy)));
    }

    // 持有旧实例进入随机范围的一次性帧，再回到定值图并触发预检拒绝，确保没有跨路径复用租约。
    @Test public void frameLayoutFallbackRetiresOldLease() {
        EngineOptions.configureFrameLayout(EnumSet.allOf(EngineOptions.Feature.class));
        Task root = frameProbe();
        ManualStartAction start = (ManualStartAction) root.getActions().get(0);
        Pin duration = ((DelayAction) root.getActions().get(2)).getDelay();
        long hits = EngineOptions.layoutHits();
        Observed old = new Observed(root, start);
        try (EngineSession session = EngineSession.open(root, old, start)) {
            assertEquals("RUST_FRAMES", old.getExecutionPath());
            long weight = EngineDiagnostics.snapshot().cachedBytes();
            assertTrue(weight > 0);
            duration.setValue(new PinValueArea(1, 2));
            checkWaits(root, start, 1);
            checkWaits(root, start, 1);
            assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
            assertEquals(weight, EngineOptions.leasedBytes());
            assertEquals(hits, EngineOptions.layoutHits());
            duration.setValue(new PinValueArea(6, 6));
            checkWaits(root, start, 6);
            checkWaits(root, start, 6);
            assertEquals(hits + 1, EngineOptions.layoutHits());
            start.getExecutePin().getLinks().put("dangling", "other");
            Observed rejected = new Observed(root, start);
            try (EngineSession ignored = EngineSession.open(root, rejected, start)) {
                assertEquals("JAVA_FALLBACK", rejected.getExecutionPath());
                assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
                assertEquals(weight, EngineOptions.leasedBytes());
            }
            assertTrue(session.execute(ok -> assertTrue(ok)));
            assertEquals(Collections.singletonList(0L), old.waits);
        }
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 先比对常规副本，再测试热命中、参数变化、换线、槽位改变、退租和旧图隔离。
    @Test public void frameLayoutContract() {
        Task root = frameProbe();
        ManualStartAction start = (ManualStartAction) root.getActions().get(0);
        IfConditionAction condition = (IfConditionAction) root.getActions().get(1);
        DelayAction tail = (DelayAction) root.getActions().get(2);
        condition.setTitle("存档原名");
        condition.setDescription("旧备注");
        condition.setLocked(true);
        condition.getOutPin().setTitle("真出口");
        condition.getOutPin().setHide(true);
        Task normal = TaskFrames.copyTask(root);
        Task fixed = FrameCopy.fixed(root);
        assertNotNull(fixed);
        assertEquals(GsonUtil.gson.toJsonTree(normal.getActions()), GsonUtil.gson.toJsonTree(fixed.getActions()));
        assertTrue(TaskSnapshot.capture(normal).sameProgram(TaskSnapshot.capture(fixed)));
        var fixedCondition = (IfConditionAction) fixed.getActions().get(1);
        assertNotSame(condition.getOutPin().getLinks(), fixedCondition.getOutPin().getLinks());
        fixedCondition.getOutPin().clearLinks(fixed);
        fixedCondition.getPins().get(2).getValue(PinBoolean.class).setValue(false);
        assertTrue(condition.getOutPin().isLinked());
        assertTrue(condition.getPins().get(2).getValue(PinBoolean.class).getValue());
        tail.getDelay().setDynamic(true);
        assertNull(FrameCopy.fixed(root));
        tail.getDelay().setDynamic(false);

        EngineOptions.configureFrameLayout(EnumSet.allOf(EngineOptions.Feature.class));
        long hits = EngineOptions.layoutHits();
        long compiles = EngineDiagnostics.snapshot().compiles();
        Observed old = new Observed(root, start);
        try (EngineSession session = EngineSession.open(root, old, start)) {
            assertEquals(old.getExecutionFallback(), "RUST_FRAMES", old.getExecutionPath());
            long weight = EngineDiagnostics.snapshot().cachedBytes();
            assertTrue(weight > TaskSnapshot.capture(normal).size());
            condition.setDescription("新备注");
            condition.setPos(30, -5);
            checkWaits(root, start, 0);
            assertEquals(1, EngineOptions.layoutHits() - hits);
            condition.getPins().get(2).getValue(PinBoolean.class).setValue(false);
            checkWaits(root, start);
            assertEquals(weight, EngineOptions.leasedBytes());
            tail.getDelay().setValue(new PinValueArea(4, 4));
            condition.getOutPin().clearLinks(root);
            Pin alternate = condition.getPins().get(3);
            alternate.mutualAddLink(root, tail.getInPin());
            checkWaits(root, start, 4);
            alternate.setUid("new-output-uid");
            checkWaits(root, start, 4);
            assertEquals(4, EngineDiagnostics.snapshot().compiles() - compiles);
            assertEquals(1, EngineOptions.layoutHits() - hits);
            EngineOptions.trim();
            assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
            assertEquals(weight, EngineOptions.leasedBytes());
            assertTrue(session.execute(ok -> assertTrue(ok)));
            assertEquals(Collections.singletonList(0L), old.waits);
        }
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 子任务常量变化、动态重排和连线变化都须重编。已打开的实例在清缓存和禁用后仍执行旧版本。
    @Test public void frameEditsAndActiveLease() {
        configureFrames(true);
        Task root = new Task(), child = new Task();
        root.addTask(child);
        ManualStartAction start = new ManualStartAction();
        root.addAction(start);
        CustomStartAction begin = new CustomStartAction();
        CustomEndAction end = new CustomEndAction();
        SequenceExecuteAction sequence = new SequenceExecuteAction();
        sequence.addPin(2, new Pin(new PinExecute(), 0, true, true));
        DelayAction a = delay(1), b = delay(2);
        for (Action action : new Action[]{begin, end, sequence, a, b}) child.addAction(action);
        begin.getOutPin().mutualAddLink(child, sequence.getPins().get(0));
        sequence.getDynamicPins().get(0).mutualAddLink(child, a.getInPin());
        sequence.getDynamicPins().get(1).mutualAddLink(child, b.getInPin());
        sequence.getPins().get(4).mutualAddLink(child, end.getInPin());
        ExecuteTaskAction call = call(root, child);
        start.getExecutePin().mutualAddLink(root, call.getPinByUid(begin.getOutPin().getUid()));
        Observed old = new Observed(root, start);
        var before = EngineDiagnostics.snapshot();
        try (EngineSession session = EngineSession.open(root, old, start)) {
            assertEquals(old.getExecutionFallback(), "RUST_FRAMES", old.getExecutionPath());
            long weight = EngineDiagnostics.snapshot().cachedBytes();
            assertTrue(weight > 0);
            checkWaits(root, start, 1, 2);
            assertEquals(1, EngineDiagnostics.snapshot().planHits() - before.planHits());
            a.getDelay().setValue(new PinValueArea(3, 3));
            checkWaits(root, start, 3, 2);
            assertEquals(weight, EngineOptions.leasedBytes());
            Collections.swap(sequence.getPins(), 1, 2);
            checkWaits(root, start, 2, 3);
            b.getInPin().clearLinks(child);
            checkWaits(root, start, 3);
            assertEquals(4, EngineDiagnostics.snapshot().compiles() - before.compiles());
            EngineOptions.trim();
            EngineOptions.configure(false);
            assertEquals(0, EngineDiagnostics.snapshot().cachedBytes());
            assertEquals(weight, EngineOptions.leasedBytes());
            assertTrue(session.execute(ok -> assertTrue(ok)));
            assertEquals(java.util.Arrays.asList(1L, 2L), old.waits);
        }
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 计划与运行的句柄类型不可混用。清理计划不影响已启动的两个独立实例。
    @Test public void frameHandleBoundaries() {
        long[] table = {0, RustFrames.ACTION, 1, -1};
        assertEquals(RustError.INVALID, assertThrows(RustError.class, () -> RustFrames.compile(table, 1)).code());
        assertEquals(handles, RustCore.activeHandles());
        RustHandle second;
        try (RustHandle plan = RustFrames.compile(table, 0);
             RustHandle first = RustFrames.start(plan)) {
            assertTrue(RustFrames.retainedBytes(plan) > 0);
            assertEquals(RustError.TYPE, assertThrows(RustError.class, () -> RustFrames.start(first)).code());
            assertEquals(RustError.TYPE, assertThrows(RustError.class, () -> RustFrames.cancel(plan)).code());
            RustFrames.cancel(first);
            stale(() -> RustFrames.dispatch(first, 0, 0));
            second = RustFrames.start(plan);
        }
        try (second) {
            assertEquals(RustFrames.ACTION, RustFrames.dispatch(second, 0, 0).kind());
            assertEquals(RustFrames.DONE, RustFrames.dispatch(second, 1, 0).kind());
        }
    }

    @Test public void rejectRecursionBeforeStart() {
        Task root = new Task();
        ManualStartAction start = new ManualStartAction();
        root.addAction(start);
        ExecuteTaskAction recursive = new ExecuteTaskAction();
        recursive.setTask(root);
        root.addAction(recursive);
        TaskRunnable run = new TaskRunnable(root, start);
        try {
            TaskFrames.prepare(root, run, start);
            fail("未拒绝递归");
        } catch (IllegalArgumentException expected) {
            assertEquals(0, run.getProgress());
        }
    }

    @Test public void staleCallbacks() {
        long[] table = {0, RustFrames.PARALLEL, 2, -1, 1, 0, RustFrames.ACTION, 1, -1};
        try (RustHandle root = RustFrames.open(table, 0)) {
            long ticket = RustFrames.dispatch(root, 0, 0).ticket();
            try (RustHandle child = RustFrames.fork(root, ticket, 1)) {
                assertEquals(RustFrames.ACTION, RustFrames.dispatch(child, 0, 0).kind());
                assertEquals(RustFrames.DONE, RustFrames.dispatch(root, ticket, 0).kind());
                RustFrames.cancel(child);
                stale(() -> RustFrames.dispatch(child, 1, 0));
                stale(() -> RustFrames.fork(root, ticket, 1));
                stale(() -> RustFrames.dispatch(root, ticket, 0));
            }
        }
    }

    private static void stale(Runnable callback) {
        try {
            callback.run();
            fail("回调重放");
        } catch (RustError error) {
            assertEquals(RustError.STALE, error.code());
        }
    }

    private enum Case { ALL, REJECT, EARLY, TIMEOUT, PARENT_STOP }

    private static final class BranchService extends MainAccessibilityService {
        final ExecutorService pool = Executors.newFixedThreadPool(8);
        final List<TaskRunnable> accepted = new ArrayList<>();
        Case test;
        int submitted;

        @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
            int index = submitted++;
            assertNotNull(((InnerStartAction) start).getBranch());
            if (test == Case.REJECT && index == 0) return null;
            if (test == Case.PARENT_STOP && index == 0) parent.stop();
            TaskRunnable branch = new TaskRunnable(task, start);
            branch.setDebug(false);
            branch.setRoot(parent);
            branch.addListener(listener);
            accepted.add(branch);
            branch.setFuture(pool.submit(branch));
            return branch;
        }
    }

    // 提交失败与提前完成分别核对。只在隔离构建使用测试服务，不改设备设置。
    @Test public void branchMatrix() throws Exception {
        configureFrames(true);
        MainApplication app = MainApplication.getInstance();
        assertNull(app.getService());
        BranchService[] slot = new BranchService[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> slot[0] = new BranchService());
        BranchService service = slot[0];
        app.setService(service);
        try {
            for (int n : new int[]{2, 4, 8}) {
                for (Case test : Case.values()) {
                    service.test = test;
                    service.accepted.clear();
                    service.submitted = 0;
                    Task root = new Task();
                    ManualStartAction start = new ManualStartAction();
                    ParallelExecuteAction parallel = new ParallelExecuteAction();
                    root.addAction(start);
                    root.addAction(parallel);
                    start.getExecutePin().mutualAddLink(root, parallel.getInPin());
                    parallel.getPins().get(2).setValue(new PinInteger(test == Case.EARLY ? 1 : n));
                    parallel.getPins().get(3).setValue(new PinInteger(test == Case.TIMEOUT ? 10 : 5000));
                    for (int i = 2; i < n; i++) parallel.addPin(4, new Pin(new PinExecute(), 0, true, true));
                    int index = 0;
                    for (Pin output : parallel.getDynamicPins()) {
                        boolean slow = test == Case.TIMEOUT || test == Case.EARLY && index > 0;
                        DelayAction delay = delay(slow ? 1000 : 1);
                        root.addAction(delay);
                        output.mutualAddLink(root, delay.getInPin());
                        index++;
                    }
                    var before = EngineDiagnostics.snapshot();
                    TaskRunnable run = execute(root, start);
                    assertEquals(n, service.submitted);
                    assertEquals(test == Case.REJECT ? n - 1 : n, service.accepted.size());
                    int stopped = 0;
                    for (TaskRunnable branch : service.accepted) {
                        branch.getDone().get(5, TimeUnit.SECONDS);
                        if (branch.isStopped()) stopped++;
                        else assertEquals(1, branch.getProgress());
                    }
                    var after = EngineDiagnostics.snapshot();
                    assertEquals(before.errors(), after.errors());
                    assertEquals(before.javaRuns(), after.javaRuns());
                    assertEquals(0, BranchMonitor.getRunning(parallel.getId()));
                    assertEquals(0, after.activeRuns());
                    assertEquals(handles + 1, RustCore.activeHandles());
                    EngineOptions.invalidate(root.getId());
                    assertEquals(handles, RustCore.activeHandles());
                    List<Pin> pins = run.getTask().getAction(parallel.getId()).getPins();
                    boolean result = pins.get(pins.size() - 2).getValue(PinBoolean.class).getValue();
                    assertEquals(test.name(), test == Case.ALL || test == Case.EARLY, result);
                    assertEquals(test == Case.PARENT_STOP, run.isStopped());
                    assertEquals(test.name(), switch (test) {
                        case ALL, REJECT -> 0;
                        case TIMEOUT, PARENT_STOP -> n;
                        case EARLY -> n - 1;
                    }, stopped);
                }
            }
        } finally {
            app.setService(null);
            service.pool.shutdownNow();
            assertTrue(service.pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }
}
