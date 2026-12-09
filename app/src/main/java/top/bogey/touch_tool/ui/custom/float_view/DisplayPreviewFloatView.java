package top.bogey.touch_tool.ui.custom.float_view;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 虚拟屏实时预览（F3）：聚焦（最近 5 秒有触摸）约 10fps，后台约 2fps；双指缩放、放大后单指拖动；
// 可选点击穿透（设置页开关）。预览是一个帧消费者，关闭后停止整帧拷贝（C1）。
public class DisplayPreviewFloatView extends FrameLayout implements FloatInterface {
    private static final long INTERVAL_FOCUSED_MS = 100;
    private static final long INTERVAL_BACKGROUND_MS = 500;
    private static final long FOCUS_WINDOW_MS = 5_000;
    private static final float MAX_SCALE = 4f;
    private static volatile DisplayPreviewFloatView current;

    private final TaskRunnable runnable;
    private final ImageView imageView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ScaleGestureDetector scaleDetector;
    private Bitmap lastBitmap;
    private boolean dismissed;
    private float scale = 1f;
    private float translateX = 0f;
    private float translateY = 0f;
    private float lastTouchX;
    private float lastTouchY;
    private long lastInteractionAt;
    private final boolean clickThrough;

    public static void show(TaskRunnable runnable) {
        if (runnable == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            if (current != null) {
                if (current.runnable == runnable) return;
                current.dismiss();
            }
            MainAccessibilityService service = MainApplication.getInstance().getService();
            if (service == null) return;
            DisplayPreviewFloatView view = new DisplayPreviewFloatView(service, runnable);
            current = view;
            view.show();
        });
    }

    public static void dismissFor(TaskRunnable runnable) {
        DisplayPreviewFloatView view = current;
        if (view != null && view.runnable == runnable) {
            new Handler(Looper.getMainLooper()).post(view::dismiss);
        }
    }

    private DisplayPreviewFloatView(@NonNull Context context, TaskRunnable runnable) {
        super(context);
        this.runnable = runnable;
        this.clickThrough = SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get();
        imageView = new ImageView(context);
        imageView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        imageView.setBackgroundColor(0xCC000000);
        addView(imageView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setPadding(2, 2, 2, 2);
        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                applyScale(scale * detector.getScaleFactor());
                return true;
            }
        });
    }

    @Override
    public void show() {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) return;
        int width = (int) DisplayUtil.dp2px(getContext(), 110);
        int height = (int) DisplayUtil.dp2px(getContext(), 190);
        int flag = clickThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0;
        FloatWindow.with(service)
                .setLayout(this)
                .setTag(DisplayPreviewFloatView.class.getName())
                .setSpecial(true)
                .setDragAble(!clickThrough)
                .setAnimator(null)
                .setFlag(flag)
                .setSize(width, height)
                .setLocation(EAnchor.TOP_RIGHT, (int) DisplayUtil.dp2px(getContext(), 8), (int) DisplayUtil.dp2px(getContext(), 120))
                .show();
        // 预览是一个帧消费者：持有期间才拷贝整帧，关掉立即释放（C1/C3）
        runnable.addFrameConsumer(this);
        lastInteractionAt = SystemClock.uptimeMillis();
        handler.postDelayed(this::tick, INTERVAL_FOCUSED_MS);
    }

    private void tick() {
        if (dismissed) return;
        if (runnable.isFinished() || runnable.isStopped()) {
            dismiss();
            return;
        }
        Bitmap bitmap = runnable.getPreviewFrame();
        if (bitmap != null) {
            Bitmap old = lastBitmap;
            lastBitmap = bitmap;
            imageView.setImageBitmap(bitmap);
            if (old != null && !old.isRecycled()) old.recycle();
        }
        long sinceInteraction = SystemClock.uptimeMillis() - lastInteractionAt;
        handler.postDelayed(this::tick, sinceInteraction < FOCUS_WINDOW_MS ? INTERVAL_FOCUSED_MS : INTERVAL_BACKGROUND_MS);
    }

    // 双指缩放 + 放大后单指拖动；缩放到 1 倍时恢复整窗拖动
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        lastInteractionAt = SystemClock.uptimeMillis();
        if (clickThrough) return false;
        scaleDetector.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
            // 第二根手指按下后不再拖动窗口
            FloatWindow.setDragAble(DisplayPreviewFloatView.class.getName(), false);
        }
        if (scale > 1.01f && event.getPointerCount() == 1) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    FloatWindow.setDragAble(DisplayPreviewFloatView.class.getName(), false);
                    lastTouchX = event.getX();
                    lastTouchY = event.getY();
                }
                case MotionEvent.ACTION_MOVE -> {
                    translateX += event.getX() - lastTouchX;
                    translateY += event.getY() - lastTouchY;
                    lastTouchX = event.getX();
                    lastTouchY = event.getY();
                    applyTransform();
                }
                default -> {
                }
            }
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            if (scale <= 1.01f) {
                scale = 1f;
                translateX = 0;
                translateY = 0;
                applyTransform();
                FloatWindow.setDragAble(DisplayPreviewFloatView.class.getName(), true);
            }
        }
        return true;
    }

    private void applyScale(float newScale) {
        scale = Math.max(1f, Math.min(MAX_SCALE, newScale));
        if (scale <= 1.01f) {
            translateX = 0;
            translateY = 0;
        }
        applyTransform();
    }

    private void applyTransform() {
        imageView.setScaleX(scale);
        imageView.setScaleY(scale);
        imageView.setTranslationX(translateX);
        imageView.setTranslationY(translateY);
    }

    @Override
    public void dismiss() {
        if (dismissed) return;
        dismissed = true;
        handler.removeCallbacksAndMessages(null);
        runnable.removeFrameConsumer(this);
        try {
            FloatWindow.dismiss(DisplayPreviewFloatView.class.getName());
        } catch (Throwable ignored) {
        }
        imageView.setImageDrawable(null);
        if (lastBitmap != null && !lastBitmap.isRecycled()) lastBitmap.recycle();
        lastBitmap = null;
        if (current == this) current = null;
    }
}
