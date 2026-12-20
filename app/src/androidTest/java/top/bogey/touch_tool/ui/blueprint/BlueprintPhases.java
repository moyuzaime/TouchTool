package top.bogey.touch_tool.ui.blueprint;

import android.os.Build;
import android.os.Debug;
import android.view.Choreographer;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.FrameMetrics;
import android.view.Window;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.perf.Bench;

/** 仅隔离诊断测试使用。采样开销单列，所有数据随本轮结果一起交回主机。 */
final class BlueprintPhases {
    private final JSONObject row;
    private final boolean dense;
    private final JSONArray points = new JSONArray();
    private final long[] stamps = new long[13];
    private final long[][] timeline = new long[13][4];
    private long frameId, deadline, presentation;
    private volatile long last = Long.MAX_VALUE;

    BlueprintPhases(JSONObject row, boolean dense) throws Exception {
        this.row = row;
        this.dense = dense;
        if (!dense) row.put("memory", points);
    }

    // 记录每段末尾的堆、PSS 和进程累计计数。资源探针本身的耗时和分配不能计作下一段业务开销。
    void memory(String name) throws Exception {
        if (dense) return;
        long begin = System.nanoTime();
        long alloc = Bench.art("bytes-allocated");
        Runtime runtime = Runtime.getRuntime();
        long java = runtime.totalMemory() - runtime.freeMemory();
        long nativeBytes = Debug.getNativeHeapAllocatedSize();
        Debug.MemoryInfo info = new Debug.MemoryInfo();
        Debug.getMemoryInfo(info);
        JSONObject point = new JSONObject().put("phase", name).put("atNs", begin)
                .put("javaBytes", java).put("nativeBytes", nativeBytes).put("pssKiB", info.getTotalPss())
                .put("graphicsKiB", Integer.parseInt(info.getMemoryStat("summary.graphics")))
                .put("gc", Bench.art("gc-count")).put("gcMs", Bench.art("gc-time"))
                .put("blockingGcMs", Bench.art("blocking-gc-time")).put("alloc", alloc);
        points.put(point);
        point.put("afterAlloc", Bench.art("bytes-allocated")).put("probeNs", System.nanoTime() - begin);
    }

    // 帧间隔来自 Choreographer。窗口记录按 VSYNC 时间戳关联，禁止按到达顺序硬配。
    void vsync(int index, long now) {
        stamps[index] = now;
        if (Build.VERSION.SDK_INT >= 33) {
            timeline[index][0] = now;
            timeline[index][1] = frameId;
            timeline[index][2] = deadline;
            timeline[index][3] = presentation;
        }
        if (index == stamps.length - 1) last = now;
    }

    // 每次手势只使用一次系统选择的时间线。原始窗口回调另存，不能将其截止时间混入。
    void next(Choreographer.FrameCallback callback) {
        Choreographer choreographer = Choreographer.getInstance();
        if (Build.VERSION.SDK_INT >= 33) {
            choreographer.postVsyncCallback(data -> {
                var preferred = data.getPreferredFrameTimeline();
                frameId = preferred.getVsyncId();
                deadline = preferred.getDeadlineNanos();
                presentation = preferred.getExpectedPresentationTimeNanos();
                callback.doFrame(data.getFrameTimeNanos());
            });
        } else {
            choreographer.postFrameCallback(callback);
        }
    }

    Trace observe(Window window) {
        Trace trace = new Trace(window);
        trace.worker.start();
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    window.addOnFrameMetricsAvailableListener(trace, new Handler(trace.worker.getLooper())));
            return trace;
        } catch (RuntimeException | Error failure) {
            trace.worker.quitSafely();
            throw failure;
        }
    }

    // 在独立线程复制窗口数据，离开回调后系统会复用 FrameMetrics。最多缓存 64 条。
    final class Trace implements Window.OnFrameMetricsAvailableListener, AutoCloseable {
        private final Window window;
        private final HandlerThread worker = new HandlerThread("blueprint-frame-metrics");
        private final List<FrameMetrics> captured = new ArrayList<>(64);
        private final CountDownLatch complete = new CountDownLatch(1);
        private int dropped;

        Trace(Window window) { this.window = window; }

        @Override public void onFrameMetricsAvailable(Window source, FrameMetrics frame, int lost) {
            dropped += lost;
            if (captured.size() < 64) captured.add(new FrameMetrics(frame));
            else dropped++;
            if (frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP) >= last) complete.countDown();
        }

        // 尾帧可能晚于第十三次回调。等候有上限，缺失时保留已收到的原始记录。
        void awaitLastFrame() throws InterruptedException {
            complete.await(500, TimeUnit.MILLISECONDS);
        }

        @Override public void close() throws Exception {
            try {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                        window.removeOnFrameMetricsAvailableListener(this));
            } finally {
                worker.quitSafely();
                worker.join(2000);
            }
            if (worker.isAlive()) throw new AssertionError("帧采样线程未退出");
            JSONArray metrics = new JSONArray();
            for (FrameMetrics f : captured) {
                long stamp = f.getMetric(FrameMetrics.VSYNC_TIMESTAMP);
                if (stamp < stamps[0] || stamp > last) continue;
                metrics.put(new JSONArray().put(stamp).put(f.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP))
                        .put(f.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION))
                        .put(f.getMetric(FrameMetrics.INPUT_HANDLING_DURATION))
                        .put(f.getMetric(FrameMetrics.ANIMATION_DURATION))
                        .put(f.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION))
                        .put(f.getMetric(FrameMetrics.DRAW_DURATION))
                        .put(f.getMetric(FrameMetrics.SYNC_DURATION))
                        .put(f.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION))
                        .put(f.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION))
                        .put(f.getMetric(FrameMetrics.GPU_DURATION))
                        .put(f.getMetric(FrameMetrics.TOTAL_DURATION))
                        .put(f.getMetric(FrameMetrics.DEADLINE)));
            }
            if (Build.VERSION.SDK_INT >= 33) {
                JSONArray selected = new JSONArray();
                for (long[] values : timeline) selected.put(new JSONArray(values));
                row.put("preferredTimeline", selected);
            }
            row.put("vsync", new JSONArray(stamps)).put("lostMetrics", dropped).put("frameMetrics", metrics);
        }
    }
}
