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

import java.util.List;
import java.util.UUID;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 测试窗独占的透明标记层，不抢触摸、键盘或悬浮窗返回顺序。
@SuppressLint("ViewConstructor")
final class PickerHitFrame extends View {
    private final String tag = UUID.randomUUID().toString();
    private final View owner;
    private int width;
    private int height;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint secondary;
    private RectF hitArea;
    private List<Rect> extra = List.of();
    private final int[] origin = new int[2];

    PickerHitFrame(View owner) {
        super(owner.getContext());
        this.owner = owner;
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Color.RED);
        paint.setStrokeWidth(Math.max(3f, DisplayUtil.dp2px(getContext(), 2)));
        secondary = new Paint(paint);
        secondary.setColor(Color.rgb(0, 150, 255));
        secondary.setStrokeWidth(paint.getStrokeWidth() * .65f);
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

    // 同一窗口连续更新屏幕坐标。小色块留出可见空间，实时框画在目标外，避免遮住模板边缘。
    void show(RectF hit, boolean tracking) {
        show(hit, tracking, List.of());
    }

    // 多目标共用一层，只有边界变化时重绘。
    void show(RectF hit, boolean tracking, List<Rect> others) {
        boolean changed = !extra.equals(others);
        extra = others;
        var size = DisplayUtil.getScreenSize(getContext());
        width = size.getWidth();
        height = size.getHeight();
        RectF area = hit == null ? null : new RectF(hit);
        if (area == null || area.isEmpty() || !area.intersect(0, 0, width, height) || !owner.isAttachedToWindow()) {
            hitArea = null;
            setVisibility(INVISIBLE);
            return;
        }
        float min = paint.getStrokeWidth() * 4;
        float pad = tracking ? -paint.getStrokeWidth() * 1.5f : 0;
        area.inset(Math.min(pad, (area.width() - min) / 2), Math.min(pad, (area.height() - min) / 2));
        if (!changed && area.equals(hitArea) && isShown()) return;
        hitArea = area;
        syncVisibility();
        invalidate();
    }

    // 截图可能包含当前红框，找色时排除描边，防止把标记本身作为红色目标。
    RectF outline() {
        if (hitArea == null || !isShown()) return null;
        RectF stroke = new RectF(hitArea);
        float half = paint.getStrokeWidth() / 2;
        int[] pos = new int[2];
        getLocationOnScreen(pos);
        return stroke.intersect(pos[0] + half, pos[1] + half,
                pos[0] + getWidth() - half, pos[1] + getHeight() - half) ? stroke : null;
    }

    // 找色时同时排除蓝色候选框和红色当前框。
    List<RectF> outlines() {
        RectF primary = outline();
        if (primary == null) return List.of();
        var boxes = new java.util.ArrayList<RectF>();
        boxes.add(primary);
        for (Rect rect : extra) boxes.add(new RectF(rect));
        return boxes;
    }

    // 选取和试点时保持隐藏，测试页重新显示后再挂载，避免旧标记进入截图。
    void syncVisibility() {
        if (hitArea == null || !owner.isShown()) {
            setVisibility(INVISIBLE);
            return;
        }
        if (FloatWindow.getView(tag) == null) {
            FloatWindow.with(MainApplication.getInstance().getService())
                    .setLayout(this).setTag(tag).setSpecial(true).setDragAble(false)
                    .setSize(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    .setAnchor(EAnchor.TOP_LEFT).setLocation(EAnchor.TOP_LEFT, 0, 0)
                    .setFlag(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                    .setHideByScreenshot(SettingSaver.MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT.get())
                    .show();
        }
        setVisibility(VISIBLE);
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
        RectF box = map(hitArea, width, height, null, size.getWidth(), size.getHeight());
        if (box == null) return;
        getLocationOnScreen(origin);
        // 当前项最后绘制，共边时保留完整的红色轮廓。
        for (Rect rect : extra) drawBox(canvas, new RectF(rect), secondary);
        drawBox(canvas, box, paint);
    }

    private void drawBox(Canvas canvas, RectF box, Paint pen) {
        float half = pen.getStrokeWidth() / 2;
        box.offset(-origin[0], -origin[1]);
        if (box.intersect(half, half, getWidth() - half, getHeight() - half)) canvas.drawRect(box, pen);
    }
}
