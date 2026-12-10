package top.bogey.touch_tool.ui.custom.float_view;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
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
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.DisplayTouchMap;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 窗口化预览（A6 修正）：不再单独建第二块屏，而是把「当前那一块虚拟屏」的画面镜像到悬浮窗里，
// 触摸按窗口坐标反算成屏坐标注入同一块屏；窗口与任务共用一块屏，因此不会再出现「小窗模式的第二块虚拟屏」。
public class DisplayWindowFloatView extends FrameLayout implements FloatInterface {
    private static final String TAG = "虚拟屏";
    private static final long INTERVAL_FOCUSED_MS = 100;
    private static final long INTERVAL_BACKGROUND_MS = 500;
    private static final long FOCUS_WINDOW_MS = 5_000;
    // 屏失效后最多重建几次，避免通道一直不可用时无限重试
    private static final int MAX_REBIND_ATTEMPTS = 3;
    private static volatile DisplayWindowFloatView current;

    private final String packageName;
    private final ImageView imageView;
    private final TextView titleView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // 只有「窗口自己建屏」时才持有租约，关窗时归还；复用任务屏时不持有
    private DisplaySessionPool.Leased ownedLease;
    private volatile DisplaySession session;
    private Bitmap lastBitmap;
    private boolean dismissed;
    private int lastFrameVersion = -1;
    private int rebindAttempts;
    private long lastInteractionAt;
    private float downX;
    private float downY;
    private long downTime;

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
        imageView = new ImageView(context);
        imageView.setScaleType(ImageView.ScaleType.FIT_XY);
        imageView.setBackgroundColor(0xFF000000);
        addView(imageView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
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
        int screenWidth = DisplayUtil.getScreenArea(getContext()).width();
        int width = (int) Math.min(DisplayUtil.dp2px(getContext(), 300), screenWidth * 0.7f);
        int height = (int) (width * 16f / 9f);
        // 窗口比例与屏幕比例不一致：按屏比例收缩，避免画面被拉变形
        DisplaySession initial = DisplaySessionPool.getInstance().peekLive();
        if (initial != null && initial.getWidth() > 0 && initial.getHeight() > 0) {
            height = (int) (width * (float) initial.getHeight() / initial.getWidth());
        }
        FloatWindow.with(service)
                .setLayout(this)
                .setTag(DisplayWindowFloatView.class.getName())
                .setSpecial(true)
                .setDragAble(true)
                .setAnimator(null)
                .setSize(width, height)
                .setLocation(EAnchor.CENTER, 0, 0)
                .show();
        imageView.setOnTouchListener(this::onTouch);
        if (!bindSession()) return;
        lastInteractionAt = SystemClock.uptimeMillis();
        handler.postDelayed(this::tick, INTERVAL_FOCUSED_MS);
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
        if (code == IDisplayService.START_IN_USE_ON_MAIN) {
            AppLog.d(TAG, "目标应用正在主屏前台，窗口先只显示当前屏：" + packageName);
        } else if (code != IDisplayService.START_OK) {
            AppLog.e(TAG, "窗口化启动应用失败：" + packageName + " code=" + code);
            toast(getContext().getString(R.string.display_window_app_failed, packageName));
        }
        session = live;
        live.addConsumer(this);
        titleView.setText(packageName + " · 屏 #" + live.getDisplayId());
        return true;
    }

    // 画面镜像：只在帧序号变化时取一帧（consumer 引用计数保证没人看时不拷贝整帧）
    private void tick() {
        if (dismissed) return;
        DisplaySession currentSession = session;
        if (currentSession == null || !currentSession.isUsable()) {
            // 屏被释放 / 特权通道断开：先尝试改绑池里的在屏，没有就重建一次同一块屏并重开应用，
            // 仍然不行才关窗（不允许悄悄留黑窗，也不允许另建第二块屏）
            if (currentSession != null) currentSession.removeConsumer(this);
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
                currentSession = session;
            } else {
                if (!dismissed) {
                    toast(R.string.display_window_released);
                    dismiss();
                }
                return;
            }
        }
        if (currentSession.getFrameVersion() != lastFrameVersion) {
            lastFrameVersion = currentSession.getFrameVersion();
            Bitmap bitmap = currentSession.latestFrameBitmap();
            if (bitmap != null) {
                Bitmap old = lastBitmap;
                lastBitmap = bitmap;
                imageView.setImageBitmap(bitmap);
                if (old != null && !old.isRecycled()) old.recycle();
            }
        }
        long sinceInteraction = SystemClock.uptimeMillis() - lastInteractionAt;
        handler.postDelayed(this::tick, sinceInteraction < FOCUS_WINDOW_MS
                ? INTERVAL_FOCUSED_MS : INTERVAL_BACKGROUND_MS);
    }

    // 点击/滑动：按窗口坐标反算到屏坐标，注入同一块屏
    private boolean onTouch(View view, MotionEvent event) {
        lastInteractionAt = SystemClock.uptimeMillis();
        DisplaySession currentSession = session;
        if (currentSession == null || currentSession.isReleased()) return false;
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) return false;
        int displayId = currentSession.getDisplayId();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                downTime = System.currentTimeMillis();
            }
            case MotionEvent.ACTION_UP -> {
                int[] start = DisplayTouchMap.map(downX, downY, view.getWidth(), view.getHeight(),
                        currentSession.getWidth(), currentSession.getHeight());
                int[] end = DisplayTouchMap.map(event.getX(), event.getY(), view.getWidth(), view.getHeight(),
                        currentSession.getWidth(), currentSession.getHeight());
                long duration = Math.max(50, System.currentTimeMillis() - downTime);
                float distance = (float) Math.hypot(end[0] - start[0], end[1] - start[1]);
                if (distance < DisplayUtil.dp2px(getContext(), 8)) {
                    service.injectTap(displayId, end[0], end[1]);
                } else {
                    service.injectStroke(displayId, new int[]{start[0], end[0]},
                            new int[]{start[1], end[1]}, new long[]{0, duration});
                }
            }
            default -> {
            }
        }
        return true;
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
        if (currentSession != null) currentSession.removeConsumer(this);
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
        imageView.setImageDrawable(null);
        if (lastBitmap != null && !lastBitmap.isRecycled()) lastBitmap.recycle();
        lastBitmap = null;
        if (current == this) current = null;
    }
}
