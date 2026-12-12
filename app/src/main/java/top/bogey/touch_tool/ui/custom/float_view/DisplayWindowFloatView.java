package top.bogey.touch_tool.ui.custom.float_view;

import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplayRotation;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.DisplayTouchMap;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

import java.util.concurrent.atomic.AtomicBoolean;

// 窗口化预览（A6 修正）：不再单独建第二块屏，而是把「当前那一块虚拟屏」的画面镜像到悬浮窗里，
// 触摸按窗口坐标反算成屏坐标注入同一块屏；窗口与任务共用一块屏，因此不会再出现「小窗模式的第二块虚拟屏」。
// 帧走 DisplaySession 的帧监听 + TextureView 硬件 Canvas 直绘：绘制在收帧线程，主线程不参与，跟随系统最高帧率。
public class DisplayWindowFloatView extends FrameLayout implements FloatInterface {
    private static final String TAG = "虚拟屏";
    // 会话状态兜底检查（画面走帧回调，这里只处理重建/释放）
    private static final long STATE_CHECK_INTERVAL_MS = 1000L;
    // 屏失效后最多重建几次，避免通道一直不可用时无限重试
    private static final int MAX_REBIND_ATTEMPTS = 3;
    private static volatile DisplayWindowFloatView current;

    private final String packageName;
    private final TextureView textureView;
    private final TextView titleView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // 只有「窗口自己建屏」时才持有租约，关窗时归还；复用任务屏时不持有
    private DisplaySessionPool.Leased ownedLease;
    private volatile DisplaySession session;
    private boolean dismissed;
    private int rebindAttempts;
    // 当前窗口尺寸（跟随虚拟屏横竖方向，旋转时用 FloatWindow.setSize 更新）
    private int lastWindowWidth;
    private int lastWindowHeight;
    private long lastInteractionAt;
    private float downX;
    private float downY;
    private long downTime;
    // 逐点注入状态：DOWN 成功后才发 MOVE/UP；失败时在 UP 回退整段 tap/stroke
    private boolean touchDownOk;
    private long lastMoveTs;

    // 画面通道：TextureView 的 SurfaceTexture 包成 Surface，收帧线程用硬件 Canvas 直绘
    private Surface renderSurface;
    private volatile boolean textureReady;
    private volatile boolean hasDrawnFrame;
    private final AtomicBoolean drawing = new AtomicBoolean(false);
    private final Rect dstRect = new Rect();
    private final DisplaySession.FrameListener frameListener = this::drawFrame;

    public static void show(String packageName) {
        if (packageName == null || packageName.isEmpty()) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            if (current != null) current.dismiss();
            MainAccessibilityService service = MainApplication.getInstance().getService();
            if (service == null) {
                Toast.makeText(MainApplication.getInstance(),
                        R.string.display_window_a11y_missing, Toast.LENGTH_SHORT).show();
                return;
            }
            DisplayWindowFloatView view = new DisplayWindowFloatView(service, packageName);
            current = view;
            view.show();
        });
    }

    public static void dismissWindow() {
        DisplayWindowFloatView view = current;
        if (view != null) new Handler(Looper.getMainLooper()).post(view::dismiss);
    }

    private DisplayWindowFloatView(@NonNull Context context, String packageName) {
        super(context);
        this.packageName = packageName;
        textureView = new TextureView(context);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
                // buffer 尺寸必须跟视图一致，否则硬件 Canvas 只有一小块可画区
                surfaceTexture.setDefaultBufferSize(Math.max(1, width), Math.max(1, height));
                renderSurface = new Surface(surfaceTexture);
                textureReady = true;
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
                surfaceTexture.setDefaultBufferSize(Math.max(1, width), Math.max(1, height));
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
        titleView = new TextView(context);
        titleView.setText(packageName);
        titleView.setTextSize(10);
        titleView.setTextColor(0xFFFFFFFF);
        titleView.setBackgroundColor(0x99000000);
        titleView.setPadding(6, 2, 6, 2);
        addView(titleView, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
        TextView close = new TextView(context);
        close.setText("×");
        close.setTextSize(18);
        close.setTextColor(0xFFFFFFFF);
        close.setBackgroundColor(0x99000000);
        close.setPadding(10, 0, 10, 0);
        close.setOnClickListener(v -> dismiss());
        addView(close, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
        setBackgroundColor(0xFF000000);
    }

    @Override
    public void show() {
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) return;
        DisplaySession initial = DisplaySessionPool.getInstance().peekLive();
        int[] size = windowSize(initial);
        FloatWindow.with(service)
                .setLayout(this)
                .setTag(DisplayWindowFloatView.class.getName())
                .setSpecial(true)
                .setDragAble(true)
                .setAnimator(null)
                .setSize(size[0], size[1])
                .setLocation(EAnchor.CENTER, 0, 0)
                .show();
        lastWindowWidth = size[0];
        lastWindowHeight = size[1];
        textureView.setOnTouchListener(this::onTouch);
        if (!bindSession()) return;
        lastInteractionAt = SystemClock.uptimeMillis();
        handler.postDelayed(this::tick, STATE_CHECK_INTERVAL_MS);
    }

    // 窗口尺寸：跟随虚拟屏当前方向（横屏时窗口横过来），比例取旋转后的逻辑宽高
    private int[] windowSize(DisplaySession target) {
        int screenWidth = DisplayUtil.getScreenArea(getContext()).width();
        int rotation = target == null ? 0 : target.getDisplayRotation();
        int[] oriented = target == null ? new int[]{1440, 3200}
                : DisplayRotation.orientedSize(target.getWidth(), target.getHeight(), rotation);
        int logicalWidth = Math.max(1, oriented[0]);
        int logicalHeight = Math.max(1, oriented[1]);
        boolean landscape = logicalWidth > logicalHeight;
        int width = landscape
                ? (int) Math.min(DisplayUtil.dp2px(getContext(), 560), screenWidth * 0.85f)
                : (int) Math.min(DisplayUtil.dp2px(getContext(), 300), screenWidth * 0.7f);
        int height = Math.max(1, (int) (width * (float) logicalHeight / logicalWidth));
        return new int[]{width, height};
    }

    // 方向变化（应用横竖屏切换）时同步窗口尺寸
    private void updateWindowSize(DisplaySession target) {
        if (target == null) return;
        int[] size = windowSize(target);
        if (size[0] == lastWindowWidth && size[1] == lastWindowHeight) return;
        lastWindowWidth = size[0];
        lastWindowHeight = size[1];
        try {
            FloatWindow.setSize(DisplayWindowFloatView.class.getName(), size[0], size[1]);
        } catch (Throwable ignored) {
        }
    }

    // 读取目标应用声明的方向，把虚拟屏锁到对应显示方向（只改 user-rotation，不改屏尺寸）
    private void applyAppOrientation(DisplaySession target, String targetPackage) {
        if (target == null || targetPackage == null) return;
        try {
            PackageManager manager = getContext().getPackageManager();
            Intent launch = manager.getLaunchIntentForPackage(targetPackage);
            if (launch == null || launch.getComponent() == null) return;
            ComponentName component = launch.getComponent();
            ActivityInfo info = manager.getActivityInfo(component, 0);
            int rotation = DisplayRotation.fromScreenOrientation(info.screenOrientation);
            if (rotation == DisplayRotation.ROTATION_UNKNOWN) return;
            boolean landscape = rotation == DisplayRotation.ROTATION_90 || rotation == DisplayRotation.ROTATION_270;
            boolean portrait = rotation == DisplayRotation.ROTATION_0 || rotation == DisplayRotation.ROTATION_180;
            if (!landscape && !portrait) return;
            target.applyRotationLock(landscape ? DisplayRotation.ROTATION_90 : DisplayRotation.ROTATION_0);
        } catch (Throwable e) {
            AppLog.e(TAG, "读取应用方向失败：" + targetPackage, e);
        }
    }

    // 绑定「唯一那一块」虚拟屏：有在用的就复用，没有才临时租一块（关窗归还）
    private boolean bindSession() {
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) {
            AppLog.e(TAG, "窗口化预览失败：无显示通道");
            toast(R.string.display_window_no_channel);
            dismiss();
            return false;
        }
        DisplaySession live = DisplaySessionPool.getInstance().peekLive();
        if (live == null) {
            try {
                // 窗口自己建屏时用「用完销毁」：关窗就把这块屏收掉，不留下第二块屏
                ownedLease = DisplaySessionPool.getInstance().acquire(
                        DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get()),
                        DisplayFlags.clampPreset(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get()),
                        DisplayKeepAlivePolicy.destroy());
            } catch (Throwable e) {
                AppLog.e(TAG, "窗口化预览建屏异常", e);
            }
            if (ownedLease == null) {
                AppLog.e(TAG, "窗口化预览建屏失败");
                toast(R.string.display_window_build_failed);
                dismiss();
                return false;
            }
            live = ownedLease.session;
        }
        // 目标应用不再被虚拟屏静音：启动后把历史遗留的 PLAY_AUDIO=ignore 修回默认值
        // （root 命令不能占主线程，放到后台；修完 App 也不会被打断）
        final String target = packageName;
        top.bogey.touch_tool.utils.ThreadUtil.execute(() -> {
            try {
                top.bogey.touch_tool.utils.audio.AppMuter.ensureAudible(target);
            } catch (Throwable e) {
                AppLog.e(TAG, "恢复应用声音失败：" + target, e);
            }
        });
        int code = service.startApp(live.getDisplayId(), packageName);
        // 应用方向：横屏应用把虚拟屏锁横屏，窗口跟随画面横过来
        applyAppOrientation(live, packageName);
        if (code == IDisplayService.START_IN_USE_ON_MAIN) {
            AppLog.d(TAG, "目标应用正在主屏前台，窗口先只显示当前屏：" + packageName);
        } else if (code != IDisplayService.START_OK) {
            AppLog.e(TAG, "窗口化启动应用失败：" + packageName + " code=" + code);
            toast(getContext().getString(R.string.display_window_app_failed, packageName));
        }
        DisplaySession old = session;
        if (old != null) old.removeFrameListener(frameListener);
        session = live;
        // 窗口方向跟随虚拟屏（应用横屏时窗口横过来）
        updateWindowSize(live);
        // 预览走系统最高帧率（虚拟屏合成帧率），不再人为压到 30fps
        live.addFrameListener(frameListener);
        titleView.setText(packageName + " · 屏 #" + live.getDisplayId());
        return true;
    }

    // 状态兜底：画面由帧监听直接绘制，这里只处理「屏失效/被释放」后的改绑与重建
    private void tick() {
        if (dismissed) return;
        DisplaySession currentSession = session;
        // 虚拟屏静止时合成器不出新帧：首帧主动取一次缓存画面，避免悬浮窗一直黑着
        if (!hasDrawnFrame && currentSession != null && currentSession.isUsable()) {
            Bitmap frame = currentSession.latestFrameBitmap();
            if (frame != null) {
                drawFrame(frame, 0);
                if (!frame.isRecycled()) frame.recycle();
            }
        }
        if (currentSession == null || !currentSession.isUsable()) {
            if (currentSession != null) currentSession.removeFrameListener(frameListener);
            session = null;
            // 旧租约多半已经随通道断开失效，先归还再重建，避免池里堆死会话
            DisplaySessionPool.Leased stale = ownedLease;
            ownedLease = null;
            if (stale != null) {
                try {
                    DisplaySessionPool.getInstance().release(stale);
                } catch (Throwable ignored) {
                }
            }
            if (rebindAttempts < MAX_REBIND_ATTEMPTS && bindSession()) {
                rebindAttempts++;
            } else {
                if (!dismissed) {
                    toast(R.string.display_window_released);
                    dismiss();
                }
                return;
            }
        }
        // 横竖屏切换：窗口尺寸跟随画面方向
        DisplaySession active = session;
        if (active != null) updateWindowSize(active);
        handler.postDelayed(this::tick, STATE_CHECK_INTERVAL_MS);
    }

    // 收帧线程直绘到 TextureView：硬件 Canvas 零拷贝 blit，主线程不参与；上一帧没画完就丢新帧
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
            int rotation = 0;
            DisplaySession active = session;
            if (active != null) rotation = active.getDisplayRotation();
            if (rotation == 0) {
                dstRect.set(0, 0, viewWidth, viewHeight);
                canvas.drawBitmap(frame, null, dstRect, null);
            } else {
                // 帧是显示输出缓冲的自然方向：user-rotation 锁定后合成器按 rotation 把逻辑画面旋进缓冲，
                // 这里要反向补偿（画布顺时针为正，rotation=1 时转 -90°），否则画面会倒转 180°
                boolean swap = rotation == 1 || rotation == 3;
                // 旋转画布后视图可用宽高对调；dst 仍按帧原始宽高算，否则会再对调一次变成竖条
                float availableWidth = swap ? viewHeight : viewWidth;
                float availableHeight = swap ? viewWidth : viewHeight;
                float ratio = Math.min(availableWidth / (float) frame.getWidth(),
                        availableHeight / (float) frame.getHeight());
                int width = Math.round(frame.getWidth() * ratio);
                int height = Math.round(frame.getHeight() * ratio);
                dstRect.set(-width / 2, -height / 2, width / 2, height / 2);
                canvas.save();
                canvas.translate(viewWidth / 2f, viewHeight / 2f);
                canvas.rotate(-rotation * 90f);
                canvas.drawBitmap(frame, null, dstRect, null);
                canvas.restore();
            }
            hasDrawnFrame = true;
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

    // 点击/滑动：按窗口坐标反算到屏坐标，注入同一块屏。
    // 优先逐点注入（DOWN/MOVE/UP）保证拖动跟手；通道不支持时在 UP 用整段 tap/stroke 回退。
    private boolean onTouch(View view, MotionEvent event) {
        lastInteractionAt = SystemClock.uptimeMillis();
        DisplaySession currentSession = session;
        if (currentSession == null || currentSession.isReleased()) return false;
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) return false;
        int displayId = currentSession.getDisplayId();
        int rotation = displayRotation(displayId);
        int width = currentSession.getWidth();
        int height = currentSession.getHeight();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                downTime = System.currentTimeMillis();
                lastMoveTs = 0L;
                int[] point = DisplayTouchMap.map(downX, downY, view.getWidth(), view.getHeight(),
                        width, height, rotation);
                touchDownOk = service.injectDown(displayId, point[0], point[1]);
            }
            case MotionEvent.ACTION_MOVE -> {
                long now = System.currentTimeMillis();
                // ~120fps 节流：注入单次约 1~2ms，8ms 足够跟手且不堆积
                if (now - lastMoveTs < 8L) return true;
                lastMoveTs = now;
                if (!touchDownOk) return true;
                int[] point = DisplayTouchMap.map(event.getX(), event.getY(), view.getWidth(), view.getHeight(),
                        width, height, rotation);
                service.injectMove(displayId, point[0], point[1]);
            }
            case MotionEvent.ACTION_UP -> {
                int[] start = DisplayTouchMap.map(downX, downY, view.getWidth(), view.getHeight(),
                        width, height, rotation);
                int[] end = DisplayTouchMap.map(event.getX(), event.getY(), view.getWidth(), view.getHeight(),
                        width, height, rotation);
                boolean upOk = false;
                if (touchDownOk) {
                    upOk = service.injectUp(displayId, end[0], end[1]);
                    touchDownOk = false;
                }
                if (!upOk) {
                    // 分步通道不可用/失败：退回整段注入（与旧行为一致）
                    long duration = Math.max(50, System.currentTimeMillis() - downTime);
                    float distance = (float) Math.hypot(end[0] - start[0], end[1] - start[1]);
                    if (distance < DisplayUtil.dp2px(getContext(), 8)) {
                        service.injectTap(displayId, end[0], end[1]);
                    } else {
                        service.injectStroke(displayId, new int[]{start[0], end[0]},
                                new int[]{start[1], end[1]}, new long[]{0, duration});
                    }
                }
            }
            case MotionEvent.ACTION_CANCEL -> {
                if (touchDownOk) {
                    int[] end = DisplayTouchMap.map(event.getX(), event.getY(), view.getWidth(), view.getHeight(),
                            width, height, rotation);
                    service.injectUp(displayId, end[0], end[1]);
                    touchDownOk = false;
                }
            }
            default -> {
            }
        }
        return true;
    }

    // 副屏实际旋转（MIUI 横屏副屏会转 90/270，注入坐标要换成物理方向）；取不到按 0 处理
    private int displayRotation(int displayId) {
        try {
            android.hardware.display.DisplayManager manager =
                    (android.hardware.display.DisplayManager) getContext()
                            .getSystemService(android.content.Context.DISPLAY_SERVICE);
            android.view.Display display = manager == null ? null : manager.getDisplay(displayId);
            return display == null ? 0 : display.getRotation();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private void toast(int res) {
        toast(getContext().getString(res));
    }

    private void toast(String message) {
        try {
            Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        // 窗口被系统（无障碍重启/后台清理）移出窗口树时也把屏还掉，
        // 否则池里的屏会一直挂着、应用继续在后台跑
        if (!dismissed) dismiss();
    }

    @Override
    public void dismiss() {
        if (dismissed) return;
        dismissed = true;
        handler.removeCallbacksAndMessages(null);
        DisplaySession currentSession = session;
        session = null;
        if (currentSession != null) {
            currentSession.removeFrameListener(frameListener);
            currentSession.setMaxFps(0);
        }
        DisplaySessionPool.Leased leased = ownedLease;
        ownedLease = null;
        if (leased != null) {
            try {
                DisplaySessionPool.getInstance().release(leased);
            } catch (Throwable e) {
                AppLog.e(TAG, "关闭窗口化预览时释放虚拟屏失败", e);
            }
        }
        try {
            FloatWindow.dismiss(DisplayWindowFloatView.class.getName());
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
