package top.bogey.touch_tool.ui.blueprint.picker;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;

import java.util.Collections;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.utils.ImageMatcher;
import top.bogey.touch_tool.utils.MatchResult;

// 预览仅保留缩略图和屏幕坐标，不把整张截图带回主线程。
record ImagePreviewResult(ImageMatcher.Outcome outcome, Bitmap thumbnail) {
    // 区域模式只复制交集，避免先复制全屏再由匹配器裁剪一次。
    static ImagePreviewResult search(Bitmap screen, Bitmap target, ImageMatcher.Options params,
                                     Rect area, int similarity, float density) {
        if (screen == null || screen.isRecycled()) return failure(R.string.vision_preview_capture_error);
        Rect bounds = new Rect(0, 0, screen.getWidth(), screen.getHeight());
        if (area != null && !area.isEmpty() && !bounds.intersect(area)) {
            return failure(R.string.vision_invalid_area);
        }
        Bitmap frame = Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888);
        try {
            // 服务复用截图缓存，复制期间若被回收则放弃本次测试。
            try {
                new Canvas(frame).drawBitmap(screen, bounds, new Rect(0, 0, frame.getWidth(), frame.getHeight()), null);
            } catch (RuntimeException e) {
                if (screen.isRecycled()) return failure(R.string.vision_preview_capture_error);
                throw e;
            }
            ImageMatcher.Options local = new ImageMatcher.Options(similarity, params.downsample(),
                    params.scales(), params.levels(), params.algorithm(), params.sensitivity(),
                    params.review(), params.smart(), params.limit(), null);
            ImageMatcher.Outcome result = ImageMatcher.search(frame, target, local, null);
            MatchResult best = result.first();
            Bitmap preview = best == null ? null : thumbnail(frame, best.area, density);
            for (MatchResult hit : result.hits()) hit.area.offset(bounds.left, bounds.top);
            return new ImagePreviewResult(result, preview);
        } finally {
            frame.recycle();
        }
    }

    // 截图和区域错误尚未进入识别阶段，不计耗时。
    static ImagePreviewResult failure(int message) {
        return new ImagePreviewResult(new ImageMatcher.Outcome(Collections.emptyList(), 0,
                MainApplication.getInstance().getString(message)), null);
    }

    // 直接缩绘到预览尺寸，红框按缩略图像素描边，贴边命中也能看清。
    private static Bitmap thumbnail(Bitmap frame, Rect hit, float density) {
        int padding = Math.round(16 * density);
        Rect crop = new Rect(hit);
        crop.inset(-padding, -padding);
        if (!crop.intersect(0, 0, frame.getWidth(), frame.getHeight())) return null;
        float scale = Math.min(1f, Math.min(112 * density / crop.width(), 76 * density / crop.height()));
        int width = Math.max(1, Math.round(crop.width() * scale));
        int height = Math.max(1, Math.round(crop.height() * scale));
        Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        image.setDensity(Bitmap.DENSITY_NONE);
        Canvas canvas = new Canvas(image);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        canvas.drawBitmap(frame, crop, new Rect(0, 0, width, height), paint);
        float sx = (float) width / crop.width(), sy = (float) height / crop.height();
        RectF box = new RectF((hit.left - crop.left) * sx, (hit.top - crop.top) * sy,
                (hit.right - crop.left) * sx, (hit.bottom - crop.top) * sy);
        paint.setColor(Color.RED);
        paint.setStrokeWidth(Math.max(2f, density));
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(box, paint);
        return image;
    }
}
