package top.bogey.touch_tool.ui.blueprint.picker;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import top.bogey.touch_tool.bean.save.model.ModelResult;

// 只绘制在预览前景上，选中的原图和任务保存的图片都不包含标记。
final class OcrHitFrame extends Drawable {
    private final ImageView image;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF source = new RectF();
    private final RectF box = new RectF();
    private final int width;
    private final int height;

    OcrHitFrame(ImageView image, int width, int height) {
        this.image = image;
        this.width = width;
        this.height = height;
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Color.RED);
        paint.setStrokeWidth(Math.max(2f, image.getResources().getDisplayMetrics().density * 1.5f));
    }

    // 识别框可能跨出输入图边界，裁剪副本，保留模型返回的原坐标。
    void show(ModelResult hit) {
        RectF area = hit == null ? null : hit.getArea();
        if (area != null) source.set(area);
        if (area == null || source.isEmpty() || !source.intersect(0, 0, width, height)) {
            image.setForeground(null);
            return;
        }
        image.setForeground(this);
        invalidateSelf();
    }

    // 根据实际 drawable 边界和图片矩阵换算，兼容缩略图、密度差异和居中留白。
    @Override
    public void draw(@NonNull Canvas canvas) {
        Drawable drawable = image.getDrawable();
        if (drawable == null || drawable.getBounds().isEmpty()) return;
        var bounds = drawable.getBounds();
        float sx = (float) bounds.width() / width;
        float sy = (float) bounds.height() / height;
        box.set(source.left * sx, source.top * sy, source.right * sx, source.bottom * sy);
        box.offset(bounds.left, bounds.top);
        image.getImageMatrix().mapRect(box);
        box.offset(image.getPaddingLeft(), image.getPaddingTop());

        // 向外留出描边空间，长图缩小时不让红线盖住小字。
        float stroke = paint.getStrokeWidth();
        box.inset(-stroke, -stroke);
        float half = stroke / 2;
        if (box.intersect(half, half, image.getWidth() - half, image.getHeight() - half)) {
            canvas.drawRect(box, paint);
        }
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(@Nullable ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
