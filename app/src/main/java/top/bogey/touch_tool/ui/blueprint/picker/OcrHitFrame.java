package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import androidx.annotation.NonNull;

import java.util.UUID;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 测试窗独占的透明标记层，不抢触摸、键盘或悬浮窗返回顺序。
@SuppressLint("ViewConstructor")
final class OcrHitFrame extends View {
    private final String tag = UUID.randomUUID().toString();
    private final BasePicker<?> owner;
    private final RectF region;
    private final int width;
    private final int height;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private RectF hitArea;
    private final int[] origin = new int[2];

    OcrHitFrame(BasePicker<?> owner, RectF region, int width, int height) {
        super(owner.getContext());
        this.owner = owner;
        this.region = region;
        this.width = width;
        this.height = height;
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Color.RED);
        paint.setStrokeWidth(Math.max(3f, DisplayUtil.dp2px(getContext(), 2)));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    // 保存选区占整屏的比例，图片针脚缩放或再次打开时仍能还原截图原点。
    static RectF region(Rect crop, int width, int height) {
        return new RectF((float) crop.left / width, (float) crop.top / height,
                (float) crop.right / width, (float) crop.bottom / height);
    }

    // 裁掉超出图像的部分，再把局部坐标投到实际选区。旧图没有来源信息时沿用整屏比例。
    static RectF map(RectF area, int width, int height, RectF region, int screenWidth, int screenHeight) {
        if (area == null || area.isEmpty() || width <= 0 || height <= 0) return null;
        RectF result = new RectF(area);
        if (!result.intersect(0, 0, width, height)) return null;
        float left = region == null ? 0 : region.left * screenWidth;
        float top = region == null ? 0 : region.top * screenHeight;
        float sx = (region == null ? 1 : region.width()) * screenWidth / width;
        float sy = (region == null ? 1 : region.height()) * screenHeight / height;
        result.set(left + result.left * sx, top + result.top * sy, left + result.right * sx, top + result.bottom * sy);
        return result.intersect(0, 0, screenWidth, screenHeight) ? result : null;
    }

    // 一次试读只建一个窗口，改词时更新位置，未命中立即隐藏。
    void show(ModelResult hit) {
        RectF area = hit == null ? null : hit.getArea();
        if (area == null || area.isEmpty() || !area.intersects(0, 0, width, height) || !owner.isAttachedToWindow()) {
            hitArea = null;
            setVisibility(INVISIBLE);
            return;
        }
        hitArea = new RectF(area);
        if (FloatWindow.getView(tag) == null) {
            FloatWindow.with(MainApplication.getInstance().getService())
                    .setLayout(this).setTag(tag).setSpecial(true).setDragAble(false)
                    .setSize(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    .setAnchor(EAnchor.TOP_LEFT).setLocation(EAnchor.TOP_LEFT, 0, 0)
                    .setFlag(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                    .setHideByScreenshot(SettingSaver.MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT.get())
                    .show();
        }
        syncVisibility();
        invalidate();
    }

    // 重新框选、打开其他选取窗时也要隐藏，避免下一张截图带入旧标记。
    void syncVisibility() {
        setVisibility(hitArea != null && owner.isShown() ? VISIBLE : INVISIBLE);
    }

    void dismiss() {
        hitArea = null;
        setVisibility(INVISIBLE);
        FloatWindow.dismiss(tag);
    }

    // 使用窗口的真实屏幕原点，避免状态栏和挖孔偏移被重复计算。
    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        var size = DisplayUtil.getScreenSize(getContext());
        RectF box = map(hitArea, width, height, region, size.getWidth(), size.getHeight());
        if (box == null) return;
        getLocationOnScreen(origin);
        float half = paint.getStrokeWidth() / 2;
        box.offset(-origin[0], -origin[1]);
        if (box.intersect(half, half, getWidth() - half, getHeight() - half)) canvas.drawRect(box, paint);
    }
}
