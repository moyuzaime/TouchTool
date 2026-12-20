package top.bogey.touch_tool.ui.blueprint;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.IdentityHashMap;

/** 仅在隔离 T10 诊断中对照整批与每八条一批。沿用主程序原始坐标、颜色、笔触和遮挡规则。 */
final class LinkBatchProbe implements LinkScene.DrawProbe {
    private static final int WIDTH = 8;
    private final boolean split;
    private final IdentityHashMap<Path, Parts> buckets = new IdentityHashMap<>();
    private final long[][] samples = new long[12][12];
    private long[] sample;
    private long start, ready, beforeCoverage, beforeChildren;
    private int solids, calls, batches, gradientCount, candidates;
    private boolean prepared;
    private int peakSolids, peakCalls;

    LinkBatchProbe(int limit) {
        if (limit != 0 && limit != WIDTH) throw new IllegalArgumentException("仅支持原始提交或每八条一批");
        split = limit == WIDTH;
    }

    // 复用测试期临时对象，每次重算均清空内容，禁止沿用上帧的几何。
    private static final class Parts {
        private final ArrayList<Path> paths = new ArrayList<>();
        private int lines;

        void add(Path input) {
            int part = lines / WIDTH;
            if (paths.size() == part) paths.add(new Path());
            Path path = paths.get(part);
            if (lines % WIDTH == 0) path.rewind();
            path.addPath(input);
            lines++;
        }
    }

    // 第十三个回调只定位末端。无实际录制的区间保留零次，分析时单列。
    void interval(int index, long stamp) {
        sample = index < samples.length ? samples[index] : null;
        if (sample != null) sample[0] = stamp;
    }

    // 原始链路和试验链路都建立相同临时分组，唯一差异是实际提交方式。
    @Override public void begin() {
        start = System.nanoTime();
        ready = 0;
        solids = calls = batches = gradientCount = candidates = 0;
        for (Parts parts : buckets.values()) parts.lines = 0;
    }

    @Override public void append(Path bucket, Path source) {
        Parts parts = buckets.get(bucket);
        if (parts == null) {
            parts = new Parts();
            buckets.put(bucket, parts);
        }
        parts.add(source);
        solids++;
    }

    @Override public void grouped(int candidates, int gradients) {
        this.candidates = candidates;
        gradientCount = gradients;
        ready = System.nanoTime();
    }

    // 不跨色、不跨选中层。渐变仍由主程序逐条提交。
    @Override public void draw(Canvas canvas, Paint paint, Path bucket) {
        batches++;
        if (!split) {
            canvas.drawPath(bucket, paint);
            calls++;
            return;
        }
        Parts parts = buckets.get(bucket);
        for (int i = 0; i * WIDTH < parts.lines; i++) {
            canvas.drawPath(parts.paths.get(i), paint);
            calls++;
        }
    }

    @Override public void recorded() {
        long end = System.nanoTime();
        peakSolids = Math.max(peakSolids, solids);
        peakCalls = Math.max(peakCalls, calls);
        if (sample == null || ready == 0) return;
        sample[1]++;
        sample[2] += candidates;
        sample[3] += solids;
        sample[4] += gradientCount;
        sample[5] += batches;
        sample[6] += calls;
        sample[7] += ready - start;
        sample[8] += end - ready;
    }

    @Override public void coverage(boolean recompute) {
        prepared = recompute;
        beforeCoverage = System.nanoTime();
    }

    @Override public void children() {
        beforeChildren = System.nanoTime();
        if (sample == null || !prepared) return;
        sample[9]++;
        sample[10] += beforeChildren - beforeCoverage;
    }

    @Override public void finish() {
        if (sample != null) sample[11] += System.nanoTime() - beforeChildren;
    }

    // 所有 JSON 分配留到关闭探针后进行。
    void save(JSONObject row) throws Exception {
        JSONArray data = new JSONArray();
        for (long[] frame : samples) data.put(new JSONArray(frame));
        row.put("linkBatch", split ? WIDTH : 0).put("linkRecordings", data);
    }

    int peakCalls() { return peakCalls; }

    int peakSolids() { return peakSolids; }
}
