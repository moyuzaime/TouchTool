package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import android.os.Build;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.NumberAbsAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.number.NumberDivAction;
import top.bogey.touch_tool.bean.action.number.NumberModAction;
import top.bogey.touch_tool.bean.action.number.NumberMulAction;
import top.bogey.touch_tool.bean.action.number.NumberSubAction;
import top.bogey.touch_tool.bean.action.number.NumberToIntegerAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCompiler;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustVm;
import top.bogey.touch_tool.service.TaskRunnable;

/** R17 闭合计算图，计入实际编译、变量发布和通知。独立针脚 T02/T03 保持原口径。 */
public final class NumericBatchDeviceTest {
    private static final int SEED = 0x170017;
    private static final int[] SIZES = {8, 10_000, 100_000};
    private static final List<String> CASES = List.of("add", "round", "ceil", "floor");

    // 只在测试开始时核对两份独立安装包，归档不能借用其他构建的样本。
    private static String digest(String path) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        try (var stream = new FileInputStream(path)) {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = stream.read(buffer)) != -1) sha.update(buffer, 0, n);
        }
        var hex = new StringBuilder();
        for (byte b : sha.digest()) hex.append(Integer.toHexString(256 + (b & 255)).substring(1));
        return hex.toString();
    }

    // 标准闭环的循环控制仅计一次执行步。图中的 SET 数量单列。
    private static ForLoopAction loop(Task task, int iterations) {
        var start = new ManualStartAction();
        var loop = new ForLoopAction();
        task.addAction(start);
        task.addAction(loop);
        loop.getPins().get(3).setValue(new PinInteger(0));
        loop.getPins().get(4).setValue(new PinInteger(iterations - 1));
        start.getExecutePin().mutualAddLink(task, loop.getInPin());
        return loop;
    }

    private static int convert(int mode, double x) {
        return switch (mode) {
            case 0 -> (int) Math.round(x);
            case 1 -> (int) Math.ceil(x);
            case 2 -> (int) Math.floor(x);
            default -> throw new AssertionError(mode);
        };
    }

    // 含半整数两侧、负零、次正规数、int 和 long 转换边界。随机值按相同种子独立复算。
    private static double[] inputs(boolean integer) {
        double[] fixed = {0.0, -0.0, 5, -5, -6, 1.5, -1.5, 0.5,
                -0.5, Math.nextDown(0.5), Math.nextUp(0.5), Math.nextDown(-0.5), Math.nextUp(-0.5),
                Double.MIN_VALUE, -Double.MIN_VALUE, Double.MIN_NORMAL, -Double.MIN_NORMAL,
                2147483647.0, 2147483647.5, 2147483648.0, -2147483648.0, -2147483648.5,
                -2147483649.0, 4294967296.0, -4294967296.0, Math.nextDown(0x1p63), 0x1p63,
                -0x1p63, Math.nextDown(-0x1p63), Double.MAX_VALUE, -Double.MAX_VALUE, -2.75};
        double[] values = java.util.Arrays.copyOf(fixed, integer ? 99 : 96);
        Random random = new Random(SEED);
        int[] scale = {2, 12, 33, 64};
        for (int i = 32; i < 96; i++) values[i] = Math.scalb(random.nextDouble() - .5, scale[i % 4]);
        if (integer) {
            values[96] = Double.NaN;
            values[97] = Double.POSITIVE_INFINITY;
            values[98] = Double.NEGATIVE_INFINITY;
        }
        return values;
    }

    // 真实 Java 卡片和单批 Rust VM 对照，逐项核对写入位置、槽位、值和迭代号。
    private static void edges(String name) throws Exception {
        int mode = CASES.indexOf(name) - 1;
        boolean integer = mode >= 0;
        double[] values = inputs(integer);
        double[] right = {0, -0.0, -3, 3, 3, 2, -2, .5};
        Task task = new Task();
        var output = new Variable(integer ? new PinInteger() : new PinDouble());
        task.addVariable(output);
        Pin previous = loop(task, 1).getOutPin();
        var start = (ManualStartAction) task.getActions().get(0);
        var direct = new TaskRunnable(task, start);
        direct.setDebug(false);
        direct.pushStack(task, start);
        int rejected = 0;
        long[] expected = new long[values.length];
        for (int i = 0; i < values.length; i++) {
            Action formula = switch (name) {
                case "abs" -> new NumberAbsAction();
                case "add" -> new NumberAddAction();
                case "sub" -> new NumberSubAction();
                case "mul" -> new NumberMulAction();
                case "div" -> new NumberDivAction();
                case "mod" -> new NumberModAction();
                default -> new NumberToIntegerAction();
            };
            var write = new SetVariableAction(output);
            task.addAction(write);
            task.addAction(formula);
            Pin result = formula.getPins().get(name.equals("abs") ? 1 : 2);
            formula.getPins().get(0).setValue(new PinDouble(values[i]));
            if (integer) formula.getPins().get(1).getValue(PinSingleSelect.class).setIndex(mode);
            else if (!name.equals("abs")) {
                // 正常批必须跑到最后一行。有限输入乘法溢出中止在独立故障用例验证。
                double operand = right[i % 8];
                if (name.equals("mul") && Math.abs(values[i]) == Double.MAX_VALUE)
                    operand = Math.copySign(.5, operand);
                formula.getPins().get(1).setValue(new PinDouble(operand));
            }
            previous.mutualAddLink(task, write.getInPin());
            result.mutualAddLink(task, write.getPinByUid(output.getId()));
            previous = write.getOutPin();
            if (Double.isFinite(values[i])) {
                formula.calculate(direct, result);
                expected[i] = integer ? result.getValue(PinInteger.class).intValue()
                        : Double.doubleToRawLongBits(result.getValue(PinDouble.class).doubleValue());
                if (integer) assertEquals(convert(mode, values[i]), expected[i]);
            } else {
                // 非有限输入仅核对内存协议。每次只复制当前卡，避免前一异常输入掩盖本项。
                assertThrows(IllegalArgumentException.class, () -> formula.calculate(direct, result));
                assertThrows(IllegalArgumentException.class, formula::copy);
                expected[i] = convert(mode, values[i]);
                rejected++;
            }
        }

        direct.popStack();
        long handles = RustCore.activeHandles(), calls = RustCore.jniCalls();
        JSONArray actual = new JSONArray();
        try (var plan = RustCompiler.compile(TaskSnapshot.capture(task, true).payload());
             var run = RustVm.start(plan, 0)) {
            var event = RustVm.advance(run, 512);
            long[] trace = RustVm.trace(run);
            assertEquals(RustVm.END, event.status());
            assertEquals(values.length + 1, event.steps());
            assertEquals(4 * event.steps(), trace.length);
            assertEquals(1, trace[0]);
            assertEquals(-1, trace[1]);
            for (int i = 0; i < values.length; i++) {
                int p = 4 * (i + 1);
                assertEquals(2 + 2 * i, trace[p]);
                assertEquals(0, trace[p + 1]);
                assertEquals(name + "/" + i, expected[i], trace[p + 2]);
                assertEquals(0, trace[p + 3]);
                actual.put(Long.toHexString(trace[p + 2]));
            }
        }
        assertEquals(handles, RustCore.activeHandles());
        assertEquals(7, RustCore.jniCalls() - calls);
        Bench.emit(new JSONObject().put("kind", "numericEdges").put("case", name)
                .put("count", values.length).put("rejected", rejected)
                .put("jniCalls", RustCore.jniCalls() - calls).put("raw", actual));
    }

    // 加一循环每轮一次写入。取整循环每轮先写 i + 小数偏移，再从局部 F64 变量读回并写入 I32。
    private record Graph(Task task, int mode, int writes, int iterations, double bias) {
        static Graph build(int mode, int writes) {
            Task task = new Task();
            int iterations = mode < 0 ? writes : writes / 2;
            var loop = loop(task, iterations);
            var x = new Variable(new PinDouble(0));
            task.addVariable(x);
            var setX = new SetVariableAction(x);
            var getX = new GetVariableAction(x);
            var add = new NumberAddAction();
            task.addAction(setX);
            task.addAction(getX);
            task.addAction(add);
            loop.getOutPin().mutualAddLink(task, setX.getInPin());
            Pin left = mode < 0 ? getX.getPins().get(0) : loop.getPins().get(6);
            left.mutualAddLink(task, add.getPins().get(0));
            double bias = mode < 0 ? 1 : -iterations / 2.0 + (mode == 0 ? .5 : mode == 1 ? .25 : .75);
            add.getPins().get(1).setValue(new PinDouble(bias));
            add.getPins().get(2).mutualAddLink(task, setX.getPinByUid(x.getId()));
            if (mode >= 0) {
                var y = new Variable(new PinInteger());
                task.addVariable(y);
                var setY = new SetVariableAction(y);
                var round = new NumberToIntegerAction();
                task.addAction(setY);
                task.addAction(round);
                setX.getOutPin().mutualAddLink(task, setY.getInPin());
                getX.getPins().get(0).mutualAddLink(task, round.getPins().get(0));
                round.getPins().get(1).getValue(PinSingleSelect.class).setIndex(mode);
                round.getPins().get(2).mutualAddLink(task, setY.getPinByUid(y.getId()));
            }
            return new Graph(task, mode, writes, iterations, bias);
        }
    }

    // 两侧均复用每个实例的通知格式器，避免把格式器优化误计为计算加速。
    private static class Matched extends TaskRunnable implements NotificationText.Owner {
        final NotificationText text = new NotificationText();

        Matched(Graph graph) {
            super(graph.task, (ManualStartAction) graph.task.getActions().get(0));
            setDebug(false);
        }

        @Override public NotificationText notificationText() { return text; }
    }

    // 每侧预热逐步核验落盘前的运行副本，正式计时不注入每步观测。
    private static final class Verify extends Matched {
        private final Graph graph;
        private int count;

        Verify(Graph graph) {
            super(graph);
            this.graph = graph;
        }

        @Override public void traceWrite(Action action) {
            super.traceWrite(action);
            int slot = graph.mode < 0 ? 0 : count % 2;
            int index = graph.mode < 0 ? count : count / 2;
            var variable = getTask().getVariables().get(slot);
            assertEquals(variable.getId(), ((SetVariableAction) action).getVarId());
            double expected = index + graph.bias;
            if (slot == 0) assertEquals(expected, ((PinDouble) variable.getSaveValue()).doubleValue(), 0);
            else assertEquals(convert(graph.mode, expected), ((PinInteger) variable.getSaveValue()).intValue());
            count++;
        }
    }

    // 进程级累计计数取差。rustPeak 保留进程自加载以来的高水位，不作为单轮峰值。
    private static long art(String name) {
        long value = Bench.art(name);
        assertTrue("缺失 ART 计数 " + name, value >= 0);
        return value;
    }

    private static void drain() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        assertTrue(new Handler(Looper.getMainLooper()).post(done::countDown));
        assertTrue(done.await(30, TimeUnit.SECONDS));
    }

    // 每次清空计划且关闭缓存，同步返回和主队列过屏障分别计时。任务创建和报告整理在区间外。
    private static void sample(Graph graph, int round, boolean rust) throws Exception {
        EngineOptions.configure(rust, false, true);
        drain();
        long handles = RustCore.activeHandles();
        var before = EngineDiagnostics.snapshot();
        var rustBefore = RustCore.allocations();
        long calls = RustCore.jniCalls(), bytes = RustCore.transferBytes(), jni = RustCore.jniNanos();
        long gc = art("gc-count"), gcMs = art("gc-time"), nativeBytes = Debug.getNativeHeapAllocatedSize();
        long allocated = art("bytes-allocated");
        long begin = System.nanoTime();
        Matched run = round == -1 ? new Verify(graph) : new Matched(graph);
        graph.task.execute(run, (ManualStartAction) graph.task.getActions().get(0), ok -> assertTrue(ok));
        long end = System.nanoTime();
        drain();
        long drained = System.nanoTime();
        long artBytes = art("bytes-allocated") - allocated;
        long collections = art("gc-count") - gc, collectionMs = art("gc-time") - gcMs;
        long heap = Debug.getNativeHeapAllocatedSize();
        var rustAfter = RustCore.allocations();
        var after = EngineDiagnostics.snapshot();
        long delta = RustCore.jniCalls() - calls;
        int steps = graph.writes + 1;
        int batches = (steps + 511) / 512;
        assertEquals(run.getExecutionFallback(), rust ? "RUST_COMPUTE" : "JAVA", run.getExecutionPath());
        assertFalse(run.isStopped());
        assertEquals(steps, run.getProgress());
        if (run instanceof Verify check) assertEquals(graph.writes, check.count);
        assertEquals(before.activeRuns(), after.activeRuns());
        assertEquals(before.errors(), after.errors());
        assertEquals(before.fallbacks(), after.fallbacks());
        assertEquals(rust ? 1 : 0, after.nativeRuns() - before.nativeRuns());
        assertEquals(rust ? 0 : 1, after.javaRuns() - before.javaRuns());
        assertEquals(rust ? 1 : 0, after.compiles() - before.compiles());
        assertEquals(rust ? steps : 0, after.steps() - before.steps());
        assertEquals(rust ? 5L + 3L * batches : 0, delta);
        assertEquals(handles, RustCore.activeHandles());

        var variables = run.getTask().getVariables();
        double last = ((PinDouble) variables.get(0).getSaveValue()).doubleValue();
        assertEquals(graph.iterations - 1 + graph.bias, last, 0);
        int result = (int) last;
        if (graph.mode >= 0) {
            result = ((PinInteger) variables.get(1).getSaveValue()).intValue();
            assertEquals(convert(graph.mode, last), result);
        }
        var system = Bench.resources();
        Bench.emit(new JSONObject().put("kind", "numericBatch").put("case", CASES.get(graph.mode + 1))
                .put("path", run.getExecutionPath()).put("round", round).put("writes", graph.writes)
                .put("iterations", graph.iterations).put("checked", run instanceof Verify v ? v.count : 0)
                .put("steps", run.getProgress()).put("last", last).put("result", result)
                .put("ns", end - begin).put("drainedNs", drained - begin)
                .put("compiles", after.compiles() - before.compiles())
                .put("compileNs", after.compileNanos() - before.compileNanos())
                .put("ops", after.ops() - before.ops()).put("jniCalls", delta)
                .put("jniNs", RustCore.jniNanos() - jni).put("bytes", RustCore.transferBytes() - bytes)
                .put("alloc", artBytes).put("gc", collections).put("gcMs", collectionMs)
                .put("nativeBefore", nativeBytes).put("nativeAfter", heap)
                .put("rustAllocated", rustAfter.allocatedBytes() - rustBefore.allocatedBytes())
                .put("rustFreed", rustAfter.freedBytes() - rustBefore.freedBytes())
                .put("rustAllocs", rustAfter.allocs() - rustBefore.allocs())
                .put("rustLiveBefore", rustBefore.liveBytes()).put("rustLiveAfter", rustAfter.liveBytes())
                .put("rustPeak", rustAfter.peakBytes()).put("handles", RustCore.activeHandles())
                .put("temperature", system.getInt("tempTenthsC")).put("thermal", system.getInt("thermal")));
    }

    @Test public void compare() throws Exception {
        Bench.require("numericBatch");
        Bench.foreground(true);
        int rounds = Integer.parseInt(Bench.args.getString("rounds", "4"));
        assertTrue(rounds >= 2 && rounds <= 10 && rounds % 2 == 0);
        var test = InstrumentationRegistry.getInstrumentation().getContext();
        EngineOptions.configure(false);
        assertTrue(RustCore.isAvailable());
        assertEquals(0, RustCore.activeHandles());
        assertTrue(RustCore.allocations().allocatedBytes() >= 0);
        boolean old = RustCore.DIAGNOSTICS;
        RustCore.DIAGNOSTICS = true;
        try {
            Bench.emit(new JSONObject().put("kind", "numericStart").put("schema", 1)
                    .put("model", Build.MODEL).put("sdk", Build.VERSION.SDK_INT)
                    .put("package", Bench.app.getPackageName()).put("rounds", rounds).put("seed", SEED)
                    .put("apk", digest(Bench.app.getApplicationInfo().sourceDir))
                    .put("testApk", digest(test.getApplicationInfo().sourceDir)));
            for (String name : List.of("add", "sub", "mul", "div", "mod", "abs", "round", "ceil", "floor"))
                edges(name);
            int count = 0;
            for (int n : SIZES) {
                for (int mode = -1; mode < 3; mode++) {
                    Graph graph = Graph.build(mode, n);
                    for (int i = -1; i < rounds; i++) {
                        sample(graph, i, (i & 1) != 0);
                        sample(graph, i, (i & 1) == 0);
                        count += 2;
                    }
                }
            }
            assertEquals(0, RustCore.activeHandles());
            assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
            Bench.emit(new JSONObject().put("kind", "numericEnd").put("samples", count).put("handles", RustCore.activeHandles()));
        } finally {
            EngineOptions.configure(false);
            RustCore.DIAGNOSTICS = old;
        }
    }
}
