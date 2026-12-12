package top.bogey.touch_tool.ui.custom.float_view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.TextureView;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

import java.util.concurrent.atomic.AtomicBoolean;

// 虚拟屏实时预览（F3）：帧监听 + TextureView 硬件 Canvas 直绘，收帧线程绘制、主线程不参与，跟随系统最高帧率；
// 双指缩放、放大后单指拖动；可选点击穿透（设置页开关）。
public class DisplayPreviewFloatView extends FrameLayout implements FloatInterface {
    private static final String TAG = "虚拟屏";
    private static final long STATE_CHECK_INTERVAL_MS = 1000L;
    private static final float MAX_SCALE = 4f;
    private static volatile DisplayPreviewFloatView current;

    private final TaskRunnable runnable;
    private final TextureView textureView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ScaleGestureDetector scaleDetector;
    private final boolean clickThrough;
    private boolean dismissed;
    // 当前窗口尺寸（跟随虚拟屏横竖方向，旋转时用 FloatWindow.setSize 更新）
    private int lastWindowWidth;
    private int lastWindowHeight;
    private float scale = 1f;
    private float translateX = 0f;
    private float translateY = 0f;
    private float lastTouchX;
    private float lastTouchY;

    // 画面通道：TextureView 的 SurfaceTexture 包成 Surface，收帧线程用硬件 Canvas 直绘
    private Surface renderSurface;
    private volatile boolean textureReady;
    private final AtomicBoolean drawing = new AtomicBoolean(false);
    private final Rect dstRect = new Rect();
    private final DisplaySession.FrameListener frameListener = this::drawFrame;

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
        textureView = new TextureView(context);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
                renderSurface = new Surface(surfaceTexture);
                textureReady = true;
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
            }

            @Override
            public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
                textureReady = false;
                Surface old = renderSurface;
                renderSurface = null;
                if (old != null) {
                    try {
                        old.release();
                    } catch (Throwable ignored) {
                    }
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {
            }
        });
        addView(textureView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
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
        int[] size = windowSize();
        int flag = clickThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0;
        FloatWindow.with(service)
                .setLayout(this)
                .setTag(DisplayPreviewFloatView.class.getName())
                .setSpecial(true)
                .setDragAble(!clickThrough)
                .setAnimator(null)
                .setFlag(flag)
                .setSize(size[0], size[1])
                .setLocation(EAnchor.TOP_RIGHT, (int) DisplayUtil.dp2px(getContext(), 8), (int) DisplayUtil.dp2px(getContext(), 120))
                .show();
        lastWindowWidth = size[0];
        lastWindowHeight = size[1];
        // 预览是帧消费者：帧监听按系统最高帧率驱动直绘，不再定时轮询
        runnable.addFrameListener(frameListener);
        runnable.setMaxFps(0);
        handler.postDelayed(this::tick, STATE_CHECK_INTERVAL_MS);
    }

    // 窗口尺寸：跟随虚拟屏方向（横屏时预览窗横过来）
    private int[] windowSize() {
        int rotation = displayRotation();
        boolean landscape = rotation == 1 || rotation == 3;
        int width = (int) DisplayUtil.dp2px(getContext(), landscape ? 190 : 110);
        int height = (int) DisplayUtil.dp2px(getContext(), landscape ? 110 : 190);
        return new int[]{width, height};
    }

    // 虚拟屏当前显示旋转（0/1/2/3），取不到按 0
    private int displayRotation() {
        try {
            DisplayManager manager = (DisplayManager) getContext().getSystemService(Context.DISPLAY_SERVICE);
            Display display = manager == null ? null : manager.getDisplay(runnable.getDisplayId());
            return display == null ? 0 : display.getRotation();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    // 状态检查：任务结束就关窗；会话重建后旧监听随旧会话释放，这里重新挂一次（DisplaySession 去重）
    private void tick() {
        if (dismissed) return;
        if (runnable.isFinished() || runnable.isStopped()) {
            dismiss();
            return;
        }
        // 横竖屏切换：窗口尺寸跟随画面方向
        int[] size = windowSize();
        if (size[0] != lastWindowWidth || size[1] != lastWindowHeight) {
            lastWindowWidth = size[0];
            lastWindowHeight = size[1];
            try {
                FloatWindow.setSize(DisplayPreviewFloatView.class.getName(), size[0], size[1]);
            } catch (Throwable ignored) {
            }
        }
        // 虚拟屏静止时合成器不出新帧：首帧主动取一次缓存画面，避免预览一直空着
        if (!hasFrame()) {
            Bitmap frame = runnable.getPreviewFrame();
            if (frame != null) {
                drawFrame(frame, 0);
                if (!frame.isRecycled()) frame.recycle();
            }
        }
        runnable.addFrameListener(frameListener);
        runnable.setMaxFps(0);
        handler.postDelayed(this::tick, STATE_CHECK_INTERVAL_MS);
    }

    private boolean hasFrame() {
        return textureReady && renderSurface != null && renderSurface.isValid();
    }

    // 收帧线程直绘：等比缩放居中（保持整幅画面可见），上一帧没画完就丢新帧
    private void drawFrame(Bitmap frame, int version) {
        if (dismissed || frame == null || frame.isRecycled() || !textureReady) return;
        Surface surface = renderSurface;
        if (surface == null || !surface.isValid()) return;
        if (!drawing.compareAndSet(false, true)) return;
        Canvas canvas = null;
        try {
            try {
                canvas = surface.lockHardwareCanvas();
            } catch (Throwable ignored) {
            }
            if (canvas == null) {
                try {
                    canvas = surface.lockCanvas(null);
                } catch (Throwable ignored) {
                }
            }
            if (canvas == null) return;
            int viewWidth = canvas.getWidth();
            int viewHeight = canvas.getHeight();
            int frameWidth = frame.getWidth();
            int frameHeight = frame.getHeight();
            if (viewWidth <= 0 || viewHeight <= 0 || frameWidth <= 0 || frameHeight <= 0) return;
            int rotation = displayRotation();
            canvas.drawColor(android.graphics.Color.BLACK);
            if (rotation == 0) {
                // 完整显示：取 min 缩放比，比例不一致时居中留黑边（与旧 ImageView CENTER_INSIDE 一致）
                float ratio = Math.min(viewWidth / (float) frameWidth, viewHeight / (float) frameHeight);
                int width = Math.round(frameWidth * ratio);
                int height = Math.round(frameHeight * ratio);
                int left = (viewWidth - width) / 2;
                int top = (viewHeight - height) / 2;
                dstRect.set(left, top, left + width, top + height);
                canvas.drawBitmap(frame, null, dstRect, null);
            } else {
                // 帧是显示输出缓冲的自然方向：user-rotation 锁定后合成器按 rotation 把逻辑画面旋进缓冲，
                // 这里要反向补偿（画布顺时针为正，rotation=1 时转 -90°），否则画面会倒转 180°
                boolean swap = rotation == 1 || rotation == 3;
                // 旋转画布后视图可用宽高对调；dst 仍按帧原始宽高算，否则会再对调一次变成竖条
                float availableWidth = swap ? viewHeight : viewWidth;
                float availableHeight = swap ? viewWidth : viewHeight;
                float ratio = Math.min(availableWidth / (float) frameWidth,
                        availableHeight / (float) frameHeight);
                int width = Math.round(frameWidth * ratio);
                int height = Math.round(frameHeight * ratio);
                dstRect.set(-width / 2, -height / 2, width / 2, height / 2);
                canvas.save();
                canvas.translate(viewWidth / 2f, viewHeight / 2f);
                canvas.rotate(-rotation * 90f);
                canvas.drawBitmap(frame, null, dstRect, null);
                canvas.restore();
            }
        } catch (Throwable ignored) {
        } finally {
            if (canvas != null) {
                try {
                    surface.unlockCanvasAndPost(canvas);
                } catch (Throwable ignored) {
                }
            }
            drawing.set(false);
        }
    }

    // 双指缩放 + 放大后单指拖动；缩放到 1 倍时恢复整窗拖动
    @Override
    public boolean onTouchEvent(MotionEvent event) {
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
        textureView.setScaleX(scale);
        textureView.setScaleY(scale);
        textureView.setTranslationX(translateX);
        textureView.setTranslationY(translateY);
    }

    @Override
    public void dismiss() {
        if (dismissed) return;
        dismissed = true;
        handler.removeCallbacksAndMessages(null);
        runnable.removeFrameListener(frameListener);
        runnable.setMaxFps(0);
        try {
            FloatWindow.dismiss(DisplayPreviewFloatView.class.getName());
        } catch (Throwable ignored) {
        }
        Surface surface = renderSurface;
        renderSurface = null;
        if (surface != null) {
            try {
                surface.release();
            } catch (Throwable ignored) {
            }
        }
        textureReady = false;
        if (current == this) current = null;
    }
}
