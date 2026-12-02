package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.normal.LoggerAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.databinding.FloatPickerLogPositionBinding;
import top.bogey.touch_tool.databinding.FloatToastBinding;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 输出日志卡片的位置选择：直接拖动预览提示框，保存后按「当前锚点」换算成相对偏移。
// 旧的坐标选择器给的是绝对坐标，但卡片里存的是相对屏幕锚点的偏移，选完位置会对不上；
// 这里以预览框的锚点做基准，锚点落在哪里，运行时提示框的锚点就落在哪里。
@SuppressLint("ViewConstructor")
public class LogPositionPicker extends FullScreenPicker<Point> {
    private static final int PREVIEW_TEXT_LIMIT = 30;

    private final LoggerAction action;
    private final FloatPickerLogPositionBinding binding;
    private final FloatToastBinding toastBinding;
    private final Paint bitmapPaint;

    private int toastX, toastY;
    private float dragX, dragY;
    private boolean placed = false;

    public LogPositionPicker(@NonNull Context context, LoggerAction action, ResultCallback<Point> callback) {
        super(context, callback);
        this.action = action;
        editable = false;
        // 位置预览要贴着蓝图选，和节点/坐标选择器不同：不把应用压到后台，
        // 截屏取的是蓝图本身，松手也不会把应用再切回来
        floatCallback = new LogPositionPickerCallback(this);

        binding = FloatPickerLogPositionBinding.inflate(LayoutInflater.from(context), this, true);
        toastBinding = FloatToastBinding.inflate(LayoutInflater.from(context));
        toastBinding.title.setText(getPreviewText());
        // 给预览框一圈描边，避免和截图里的真实界面混在一起
        toastBinding.getRoot().setStrokeWidth((int) DisplayUtil.dp2px(context, 2));
        toastBinding.getRoot().setStrokeColor(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorPrimaryVariant));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        binding.toastLayer.addView(toastBinding.getRoot(), params);
        initDrag();

        bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bitmapPaint.setFilterBitmap(true);
        bitmapPaint.setDither(true);

        binding.backButton.setOnClickListener(v -> dismiss());
        binding.saveButton.setOnClickListener(v -> {
            if (callback != null) callback.onResult(calculateRelativePoint());
            dismiss();
        });
    }

    // 预览文本取日志针脚的静态值；连线后的实际文本在运行前未知，用固定文案兜底
    private String getPreviewText() {
        PinString logPinValue = action.getLogPin().getValue(PinString.class);
        String text = logPinValue == null ? null : logPinValue.getValue();
        if (text == null || text.trim().isEmpty()) {
            return getContext().getString(R.string.log_position_preview_text);
        }
        text = text.replace('\n', ' ').trim();
        if (text.length() > PREVIEW_TEXT_LIMIT) {
            text = text.substring(0, PREVIEW_TEXT_LIMIT) + "…";
        }
        return text;
    }

    private void initDrag() {
        toastBinding.getRoot().setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    dragX = event.getRawX() - toastX;
                    dragY = event.getRawY() - toastY;
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                case MotionEvent.ACTION_MOVE -> moveToast(
                        Math.round(event.getRawX() - dragX),
                        Math.round(event.getRawY() - dragY));
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                }
                default -> {
                }
            }
            return true;
        });
    }

    // 按当前锚点把相对偏移还原成预览框左上角的屏幕坐标
    private void placeInitial() {
        Point relative = action.getShowPos();
        Size screenSize = DisplayUtil.getScreenSize(getContext());
        moveToast(
                LogPositionMath.toastLeft(relative.x, toastBinding.getRoot().getWidth(),
                        action.getAnchor(), action.getGravity(), screenSize.getWidth()),
                LogPositionMath.toastTop(relative.y, toastBinding.getRoot().getHeight(),
                        action.getAnchor(), action.getGravity(), screenSize.getHeight()));
    }

    // 拖动只改预览框位置，保存时再由锚点反推相对偏移，运行时会与预览的锚点重合
    private void moveToast(int x, int y) {
        int width = toastBinding.getRoot().getWidth();
        int height = toastBinding.getRoot().getHeight();
        if (width <= 0 || height <= 0) return;

        int minX = location[0];
        int minY = location[1];
        int maxX = Math.max(minX, location[0] + getWidth() - width);
        int maxY = Math.max(minY, location[1] + getHeight() - height);
        toastX = Math.clamp(x, minX, maxX);
        toastY = Math.clamp(y, minY, maxY);
        toastBinding.getRoot().setX(toastX - location[0]);
        toastBinding.getRoot().setY(toastY - location[1]);
    }

    // 预览框锚点在屏幕上的位置 - 屏幕锚点位置 = 卡片里保存的相对偏移
    private Point calculateRelativePoint() {
        Size screenSize = DisplayUtil.getScreenSize(getContext());
        return new Point(
                LogPositionMath.relativeX(toastX, toastBinding.getRoot().getWidth(),
                        action.getAnchor(), action.getGravity(), screenSize.getWidth()),
                LogPositionMath.relativeY(toastY, toastBinding.getRoot().getHeight(),
                        action.getAnchor(), action.getGravity(), screenSize.getHeight()));
    }

    private void tryPlaceInitial() {
        if (placed) return;
        if (toastBinding.getRoot().getWidth() <= 0 || toastBinding.getRoot().getHeight() <= 0) return;
        placed = true;
        placeInitial();
    }

    @Override
    protected void realShow() {
        // 等预览框完成测量再摆位置：此时宽高才不是 0；截图刚就绪，重绘一次
        toastBinding.getRoot().post(this::tryPlaceInitial);
        invalidate();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        tryPlaceInitial();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // 全屏窗口吃掉空白区域的触摸，避免穿透到下层界面
        return true;
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        Bitmap screenShot = screenInfo == null ? null : screenInfo.getScreenShot();
        if (screenShot != null) canvas.drawBitmap(screenShot, 0, 0, bitmapPaint);
        super.dispatchDraw(canvas);
    }

    // 通用 FullScreenPicker 的回调会把应用压到后台（方便选别的应用里的坐标）；
    // 位置预览只需要当前蓝图，因此保留「隐藏其它浮窗 + 首次截屏」，去掉前后台切换
    private static class LogPositionPickerCallback extends FullScreenPickerCallback {
        private final LogPositionPicker picker;
        private boolean first = true;

        public LogPositionPickerCallback(LogPositionPicker picker) {
            super(picker);
            this.picker = picker;
        }

        @Override
        public void onShow(String tag) {
            if (first) {
                // 先把自己也藏起来再截屏，否则预览框会被拍进背景图，拖动后留下一个残影；
                // picker.onShow() 截完会用 FloatWindow.show(tag) 重新显示
                first = false;
                FloatWindow.hideAll(null);
                picker.onShow();
            } else {
                FloatWindow.hideAll(tag);
            }
        }

        @Override
        public void onDismiss() {
            // 应用始终在前台，不需要 moveTaskToFront；但仍要恢复被 hideAll 藏起来的其它浮窗
            FloatWindow.showLast();
        }
    }
}
