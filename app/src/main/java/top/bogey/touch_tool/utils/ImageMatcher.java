package top.bogey.touch_tool.utils;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;

import java.util.Collections;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;

// 卡片与试识别共用同一份已解析参数。区域和结果均以来源图片左上角为原点。
public final class ImageMatcher {
    private ImageMatcher() {}

    public record Options(int similarity, int downsample, double[] scales, int levels, int algorithm,
                          int sensitivity, boolean review, int smart, int limit, Rect area) {}

    public record Outcome(List<MatchResult> hits, int elapsed, String reason) {
        public MatchResult first() {
            return hits.isEmpty() ? null : hits.get(0);
        }
    }

    // smart 取 0 关闭、1 均衡、2 速度优先、3 精度优先。null 表示不存在可比较的模板。
    private static native List<MatchResult> nativeSearch(Bitmap src, Bitmap template, int similarity,
            int downsample, double[] scales, int levels, int algorithm, int sensitivity,
            boolean review, int smart, int limit);

    // 同一张截图内可以先试上次位置，未命中才检查完整区域。
    public static Outcome search(Bitmap image, Bitmap template, Options options, Rect preferred) {
        long start = SystemClock.elapsedRealtime();
        if (image == null || image.isRecycled() || template == null || template.isRecycled()) {
            return outcome(null, start, R.string.vision_missing);
        }
        Rect bounds = new Rect(0, 0, image.getWidth(), image.getHeight());
        Rect area = options.area();
        if (area != null && !area.isEmpty() && !bounds.intersect(area)) {
            return outcome(null, start, R.string.vision_invalid_area);
        }

        Bitmap src = DisplayUtil.ensureArgb8888(image);
        Bitmap target = DisplayUtil.ensureArgb8888(template);
        try {
            if (src == null || target == null) return outcome(null, start, R.string.vision_missing);
            if (preferred != null && options.limit() == 1) {
                Rect roi = new Rect(preferred);
                roi.inset(-roi.width() / 2, -roi.height() / 2);
                if (roi.intersect(bounds) && !roi.equals(bounds)) {
                    List<MatchResult> local = searchArea(src, target, options, roi);
                    if (local != null && !local.isEmpty()) return outcome(local, start, 0);
                }
            }
            List<MatchResult> hits = searchArea(src, target, options, bounds);
            return outcome(hits, start, hits == null ? R.string.vision_invalid_size
                    : hits.isEmpty() ? R.string.vision_miss : 0);
        } finally {
            if (src != null && src != image) src.recycle();
            if (target != null && target != template) target.recycle();
        }
    }

    // 裁剪后只加实际交集偏移，整图或不可变位图复用原对象时不可回收原图。
    private static List<MatchResult> searchArea(Bitmap src, Bitmap target, Options o, Rect bounds) {
        Bitmap clip = bounds.width() == src.getWidth() && bounds.height() == src.getHeight() ? src
                : Bitmap.createBitmap(src, bounds.left, bounds.top, bounds.width(), bounds.height());
        try {
            List<MatchResult> hits = nativeSearch(clip, target, o.similarity(), o.downsample(),
                    o.scales(), o.levels(), o.algorithm(), o.sensitivity(), o.review(), o.smart(), o.limit());
            if (hits != null) {
                for (MatchResult hit : hits) hit.area.offset(bounds.left, bounds.top);
            }
            return hits;
        } finally {
            if (clip != src) clip.recycle();
        }
    }

    // 耗时仅包含本次识别和复核，不包含获取截图及卡片的轮询间隔。
    private static Outcome outcome(List<MatchResult> hits, long start, int reason) {
        return new Outcome(hits == null ? Collections.emptyList() : hits,
                (int) (SystemClock.elapsedRealtime() - start),
                reason == 0 ? "" : MainApplication.getInstance().getString(reason));
    }
}
