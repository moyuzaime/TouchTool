package top.bogey.touch_tool.runtime.engine;

import android.os.Build;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;

import java.io.FileInputStream;
import java.lang.ref.WeakReference;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.list.ListAddAction;
import top.bogey.touch_tool.bean.action.list.ListForeachAction;
import top.bogey.touch_tool.bean.action.list.ListGetAction;
import top.bogey.touch_tool.bean.action.list.ListRemoveAction;
import top.bogey.touch_tool.bean.action.list.ListReverseAction;
import top.bogey.touch_tool.bean.action.list.ListSetAction;
import top.bogey.touch_tool.bean.action.list.ListSizeAction;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.map.MapForeachAction;
import top.bogey.touch_tool.bean.action.map.MapGetAction;
import top.bogey.touch_tool.bean.action.map.MapRemoveAction;
import top.bogey.touch_tool.bean.action.map.MapSetAction;
import top.bogey.touch_tool.bean.action.map.MapSizeAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 两侧使用同一源任务，每次从存档值创建运行副本，集合对象和元素始终由 Java 持有。 */
public final class CollectionBatchDeviceTest {
    private enum Case { QUERY, MUTATE, FOREACH }

    private static final class Graph {
        final Task task = new Task();
        final Variable list = new Variable(new PinList(new PinInteger()));
        final Variable map = new Variable(new PinMap(new PinInteger(), new PinInteger()));
        final Variable sum = new Variable(new PinDouble());
        final ManualStartAction start = add(new ManualStartAction());
        final Pin items, entries;
        final int n;
        final Case test;

        Graph(Case test, int n) {
            this.n = n;
            this.test = test;
            for (Variable var : List.of(list, map, sum)) task.addVariable(var);
            for (int i = 1; i <= n; i++) {
                ((PinList) list.getSaveValue()).add(new PinInteger(3 * i - 2));
                ((PinMap) map.getSaveValue()).put(new PinInteger(i), new PinInteger(5 * i + 1));
            }
            items = add(new GetVariableAction(list)).getPins().get(0);
            entries = add(new GetVariableAction(map)).getPins().get(0);
            IfConditionAction begin = next(start.getExecutePin(), new IfConditionAction());
            begin.getPins().get(2).setValue(new PinBoolean(true));
            if (test == Case.FOREACH) {
                foreach(begin.getOutPin());
            } else {
                ForLoopAction loop = next(begin.getOutPin(), new ForLoopAction());
                loop.getPins().get(4).setValue(new PinInteger(n));
                if (test == Case.QUERY) query(loop);
                else mutate(loop);
            }
        }

        private <T extends Action> T add(T action) {
            task.addAction(action);
            return action;
        }

        private <T extends ExecuteAction> T next(Pin output, T action) {
            output.mutualAddLink(task, add(action).getInPin());
            return action;
        }

        private void link(Pin value, Action action, int slot) {
            value.mutualAddLink(task, action.getPins().get(slot));
        }

        // 通过真实加法和变量写入聚合，每次求值都读取旧和及本轮元素。
        private void accumulate(Pin step, Pin... terms) {
            SetVariableAction write = next(step, new SetVariableAction(sum));
            NumberAddAction addition = add(new NumberAddAction());
            for (int i = 1; i < terms.length; i++) addition.addPin(3, new Pin(new PinDouble(), 0));
            link(add(new GetVariableAction(sum)).getPins().get(0), addition, 0);
            List<Pin> inputs = addition.getDynamicPins();
            for (int i = 0; i < terms.length; i++) terms[i].mutualAddLink(task, inputs.get(i + 1));
            addition.getPins().get(2).mutualAddLink(task, write.getPinByUid(sum.getId()));
        }

        // 下标与键同为 1 到 n。长度、索引、按键查询四项均纳入结果。
        private void query(ForLoopAction loop) {
            ListGetAction a = add(new ListGetAction());
            MapGetAction b = add(new MapGetAction());
            ListSizeAction c = add(new ListSizeAction());
            MapSizeAction d = add(new MapSizeAction());
            link(items, a, 0);
            link(entries, b, 0);
            link(loop.getPins().get(6), a, 1);
            link(loop.getPins().get(6), b, 1);
            link(items, c, 0);
            link(entries, d, 0);
            accumulate(loop.getOutPin(), a.getPins().get(2), b.getPins().get(2),
                    c.getPins().get(1), d.getPins().get(1));
        }

        // 对两个共享容器逐项修改，再反转列表、删除键 1 和对应元素，末尾插入零。
        private void mutate(ForLoopAction loop) {
            ListSetAction set = next(loop.getOutPin(), new ListSetAction());
            MapSetAction put = next(set.getOutPin(), new MapSetAction());
            link(items, set, 2);
            link(entries, put, 2);
            for (Action action : List.of(set, put)) {
                link(loop.getPins().get(6), action, 3);
                link(loop.getPins().get(6), action, 4);
            }
            ListReverseAction reverse = next(loop.getPins().get(7), new ListReverseAction());
            ListRemoveAction remove = next(reverse.getOutPin(), new ListRemoveAction());
            MapRemoveAction erase = next(remove.getOutPin(), new MapRemoveAction());
            ListAddAction append = next(erase.getOutPin(), new ListAddAction());
            MapSetAction insert = next(append.getOutPin(), new MapSetAction());
            for (Action action : List.of(reverse, remove, append)) link(items, action, 2);
            for (Action action : List.of(erase, insert)) {
                link(entries, action, 2);
                action.getPins().get(3).setValue(new PinInteger(1));
            }
            append.getPins().get(3).setValue(new PinInteger(0));
            insert.getPins().get(4).setValue(new PinInteger(0));
        }

        // 两个遍历卡仍由 Java 驱动，候选组须明确报告预检回退。
        private void foreach(Pin output) {
            ListForeachAction a = next(output, new ListForeachAction());
            MapForeachAction b = next(a.getPins().get(6), new MapForeachAction());
            link(items, a, 3);
            link(entries, b, 3);
            accumulate(a.getOutPin(), a.getPins().get(4));
            accumulate(b.getOutPin(), b.getPins().get(5));
        }

        private int steps() {
            return switch (test) {
                case QUERY -> n + 2;
                case MUTATE -> 2 * n + 7;
                case FOREACH -> 2 * n + 3;
            };
        }

        // 在计时外逐项检查顺序和内容，同时验证读值针脚仍指向本次运行的变量对象。
        private long verify(Task copy, List<WeakReference<?>> refs) {
            PinList a = (PinList) copy.getVariable(list.getId()).getSaveValue();
            PinMap b = (PinMap) copy.getVariable(map.getId()).getSaveValue();
            boolean changed = test == Case.MUTATE && copy != task;
            if (copy != task) {
                assertNotSame(list.getSaveValue(), a);
                assertNotSame(map.getSaveValue(), b);
                assertSame(a, copy.getAction(items.getOwnerId()).getPins().get(0).getValue());
                assertSame(b, copy.getAction(entries.getOwnerId()).getPins().get(0).getValue());
                refs.add(new WeakReference<>(a));
                refs.add(new WeakReference<>(b));
            }
            assertEquals(n, a.size());
            assertEquals(n, b.size());
            int i = 0;
            long checksum = 0;
            for (var entry : b.entrySet()) {
                int item = ((PinInteger) a.get(i++)).intValue();
                int key = ((PinInteger) entry.getKey()).intValue();
                int value = ((PinInteger) entry.getValue()).intValue();
                assertEquals(changed ? (i == n ? 0 : n - i + 1) : 3 * i - 2, item);
                assertEquals(changed ? i % n + 1 : i, key);
                assertEquals(changed ? (key == 1 ? 0 : key) : 5 * i + 1, value);
                checksum += item + value;
            }
            double result = ((PinDouble) copy.getVariable(sum.getId()).getSaveValue()).doubleValue();
            long total = copy == task || changed ? 0 : (test == Case.QUERY ? 6L : 4L) * n * n + 3L * n;
            assertEquals(total, result, 0);
            return changed ? checksum : total;
        }
    }

    // 两组都沿用同一个通知格式化策略。
    private static final class Run extends TaskRunnable implements NotificationText.Owner {
        final NotificationText formatter = new NotificationText();

        Run(Graph graph) {
            super(graph.task, graph.start);
            setDebug(false);
        }

        @Override public NotificationText notificationText() { return formatter; }
    }

    // 仅预热启动 2ms 采样。两个堆各自的观测最大值是下界，不相加也不作为精确总峰值。
    private static final class Peaks extends Thread {
        final CountDownLatch ready = new CountDownLatch(1);
        volatile boolean finished;
        long javaPeak, nativePeak;
        int samples;

        void observe() {
            javaPeak = Math.max(javaPeak, used());
            nativePeak = Math.max(nativePeak, Debug.getNativeHeapAllocatedSize());
            samples++;
        }

        @Override public void run() {
            observe();
            ready.countDown();
            while (!finished) {
                try {
                    Thread.sleep(2);
                } catch (InterruptedException e) {
                    break;
                }
                observe();
            }
        }

        void finish() throws Exception {
            finished = true;
            interrupt();
            join(3000);
            assertFalse(isAlive());
            observe();
        }
    }

    private static long used() {
        Runtime heap = Runtime.getRuntime();
        return heap.totalMemory() - heap.freeMemory();
    }

    private static long art(String key) {
        long value = Bench.art(key);
        assertTrue("缺失 ART 计数 " + key, value >= 0);
        return value;
    }

    private static void drain() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        assertTrue(new Handler(Looper.getMainLooper()).post(done::countDown));
        assertTrue(done.await(20, TimeUnit.SECONDS));
    }

    // 不缓存计划，记录整张图的复制、分派与执行。主线程通知完成的等待单独列出。
    private static void sample(Graph graph, int round, boolean candidate, List<WeakReference<?>> refs) throws Exception {
        EngineOptions.configure(candidate, false, true);
        drain();
        boolean fallback = candidate && graph.test == Case.FOREACH;
        boolean frames = candidate && !fallback;
        var before = EngineDiagnostics.snapshot();
        var rustBefore = RustCore.allocations();
        long calls = RustCore.jniCalls(), bytes = RustCore.transferBytes(), jni = RustCore.jniNanos();
        Peaks probe = round == -1 ? new Peaks() : null;
        long gc, gcMs, allocated, javaBefore, nativeBefore, begin, end, drained;
        Run run;
        try {
            if (probe != null) {
                probe.start();
                assertTrue(probe.ready.await(5, TimeUnit.SECONDS));
            }
            gc = art("gc-count");
            gcMs = art("gc-time");
            allocated = art("bytes-allocated");
            javaBefore = used();
            nativeBefore = Debug.getNativeHeapAllocatedSize();
            begin = System.nanoTime();
            run = new Run(graph);
            graph.task.execute(run, graph.start, ok -> assertTrue(ok));
            end = System.nanoTime();
            drain();
            drained = System.nanoTime();
        } finally {
            if (probe != null) probe.finish();
        }
        long javaAfter = used(), nativeAfter = Debug.getNativeHeapAllocatedSize();
        long alloc = art("bytes-allocated") - allocated;
        long collections = art("gc-count") - gc, collectionMs = art("gc-time") - gcMs;
        var rustAfter = RustCore.allocations();
        var after = EngineDiagnostics.snapshot();
        long transfers = RustCore.transferBytes() - bytes;
        long delta = RustCore.jniCalls() - calls;
        long ops = after.ops() - before.ops();
        long jniNs = RustCore.jniNanos() - jni;
        assertEquals(run.getExecutionFallback(), frames ? "RUST_FRAMES" : fallback ? "JAVA_FALLBACK" : "JAVA",
                run.getExecutionPath());
        if (fallback) assertTrue(run.getExecutionFallback(), run.getExecutionFallback().contains("LIST_FOREACH"));
        assertEquals(fallback ? 1 : 0, after.fallbacks() - before.fallbacks());
        assertEquals(frames ? 1 : 0, after.nativeRuns() - before.nativeRuns());
        assertEquals(frames ? 0 : 1, after.javaRuns() - before.javaRuns());
        assertEquals(frames ? 1 : 0, after.compiles() - before.compiles());
        // 每次运行单独开帧、取消和释放，此外仅每个控制事件调用一次。
        assertEquals(frames ? ops + 3 : 0, delta);
        assertTrue(frames ? transfers > 56L * ops : transfers == 0);
        assertFalse(run.isStopped());
        assertEquals(graph.steps(), run.getProgress());
        assertEquals(before.errors(), after.errors());
        assertEquals(0, after.activeRuns());
        assertEquals(0, RustCore.activeHandles());
        if (round >= 0) assertEquals(rustBefore.liveBytes(), rustAfter.liveBytes());
        long result = graph.verify(run.getTask(), refs);
        graph.verify(graph.task, refs);
        var system = Bench.resources();
        Bench.emit(new JSONObject().put("kind", "collections").put("case", graph.test.name())
                .put("path", run.getExecutionPath()).put("round", round).put("size", graph.n)
                .put("steps", run.getProgress()).put("result", result).put("fallback", fallback ? "LIST_FOREACH" : "")
                .put("ns", end - begin).put("drainedNs", drained - begin).put("ops", ops)
                .put("compileNs", after.compileNanos() - before.compileNanos())
                .put("jniCalls", delta).put("jniNs", jniNs).put("bytes", transfers)
                .put("alloc", alloc).put("gc", collections).put("gcMs", collectionMs)
                .put("javaBefore", javaBefore).put("javaAfter", javaAfter)
                .put("nativeBefore", nativeBefore).put("nativeAfter", nativeAfter)
                .put("peakSamples", probe == null ? 0 : probe.samples)
                .put("javaPeak", probe == null ? 0 : Math.max(Math.max(javaBefore, javaAfter), probe.javaPeak))
                .put("nativePeak", probe == null ? 0 : Math.max(Math.max(nativeBefore, nativeAfter), probe.nativePeak))
                .put("rustAllocated", rustAfter.allocatedBytes() - rustBefore.allocatedBytes())
                .put("rustFreed", rustAfter.freedBytes() - rustBefore.freedBytes())
                .put("rustAllocs", rustAfter.allocs() - rustBefore.allocs())
                .put("rustLiveBefore", rustBefore.liveBytes()).put("rustLiveAfter", rustAfter.liveBytes())
                .put("rustPeak", rustAfter.peakBytes()).put("handles", RustCore.activeHandles())
                .put("temperature", system.getInt("tempTenthsC")).put("thermal", system.getInt("thermal")));
    }

    // 每组全部结束再回收，避免在配对的两次计时之间手动触发 GC。
    private static void release(Graph graph, List<WeakReference<?>> refs) throws Exception {
        long left = refs.size();
        for (int i = 0; i < 5 && left > 0; i++) {
            drain();
            Runtime.getRuntime().gc();
            Thread.sleep(30);
            left = refs.stream().filter(ref -> ref.get() != null).count();
        }
        Bench.emit(new JSONObject().put("kind", "collectionsRelease").put("size", graph.n)
                .put("case", graph.test.name()).put("refs", refs.size()).put("retained", left)
                .put("active", EngineDiagnostics.snapshot().activeRuns()).put("handles", RustCore.activeHandles()));
        assertEquals(0, left);
    }

    // 原始记录同时固定应用包和测试包。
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

    @Test public void compare() throws Exception {
        Bench.require("r19");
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
            Bench.emit(new JSONObject().put("kind", "collectionsStart").put("schema", 1)
                    .put("model", Build.MODEL).put("sdk", Build.VERSION.SDK_INT)
                    .put("package", Bench.app.getPackageName()).put("rounds", rounds)
                    .put("apk", digest(Bench.app.getApplicationInfo().sourceDir))
                    .put("testApk", digest(test.getApplicationInfo().sourceDir)));
            int samples = 0;
            for (int n : new int[]{8, 1000, 10000}) {
                for (Case mode : Case.values()) {
                    Graph graph = new Graph(mode, n);
                    List<WeakReference<?>> refs = new ArrayList<>();
                    for (int i = -1; i < rounds; i++) {
                        sample(graph, i, (i & 1) != 0, refs);
                        sample(graph, i, (i & 1) == 0, refs);
                        samples += 2;
                    }
                    release(graph, refs);
                }
            }
            Bench.emit(new JSONObject().put("kind", "collectionsEnd").put("samples", samples)
                    .put("handles", RustCore.activeHandles()).put("active", EngineDiagnostics.snapshot().activeRuns()));
        } finally {
            EngineOptions.configure(false);
            RustCore.DIAGNOSTICS = old;
        }
    }
}
