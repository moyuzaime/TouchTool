package top.bogey.touch_tool.ui.custom.float_view;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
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
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.display.WindowedDisplaySession;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

// 窗口化 / 嵌入式虚拟屏（A6）：TextureView 的 SurfaceTexture 直接交给特权侧建屏，
// 第三方 App 的画面合成在自己的悬浮窗里；触摸按纹理坐标反算注入，窗口尺寸变化时同步 resize。
public class DisplayWindowFloatView extends FrameLayout implements FloatInterface {
    private static final String TAG = "虚拟屏";
    private static volatile DisplayWindowFloatView current;

    private final String packageName;
    private final TextureView textureView;
    private final TextView titleView;
    private WindowedDisplaySession session;
    private boolean dismissed;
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
        textureView = new TextureView(context);
        addView(textureView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        titleView = new TextView(context);
        titleView.setText(packageName);
        titleView.setTextSize(10);
        titleView.setTextColor(0xFFFFFFFF);
        titleView.setBackgroundColor(0x99000000);
        titleView.setPadding(6, 2, 6, 2);
        LayoutParams titleParams = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        addView(titleView, titleParams);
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
        FloatWindow.with(service)
                .setLayout(this)
                .setTag(DisplayWindowFloatView.class.getName())
                .setSpecial(true)
                .setDragAble(true)
                .setAnimator(null)
                .setSize(width, height)
                .setLocation(EAnchor.CENTER, 0, 0)
                .show();
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int w, int h) {
                setupSession(surfaceTexture, w, h);
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int w, int h) {
                WindowedDisplaySession currentSession = session;
                if (currentSession != null && !currentSession.isReleased()) {
                    int dpi = resolveDpi();
                    currentSession.resize(w, h, dpi);
                }
            }

            @Override
            public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
                dismiss();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {
            }
        });
        textureView.setOnTouchListener(this::onTouch);
        // 窗口可能已经完成 attach：SurfaceTexture 已可用时立即建屏，避免等不到回调
        if (textureView.isAvailable()) {
            setupSession(textureView.getSurfaceTexture(), textureView.getWidth(), textureView.getHeight());
        }
    }

    private void setupSession(SurfaceTexture surfaceTexture, int w, int h) {
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) {
            AppLog.e(TAG, "窗口化建屏失败：无显示通道");
            toast(R.string.display_window_no_channel);
            dismiss();
            return;
        }
        try {
            DisplayProfile profile = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
            DisplayProfile.Resolution resolution = profile.resolve(
                    DisplaySession.mainMetrics()[0], DisplaySession.mainMetrics()[1],
                    DisplaySession.mainMetrics()[2]);
            // 优先用窗口自身尺寸（横竖比由窗口决定），DPI 跟随 profile
            int width = w > 0 ? w : resolution.width;
            int height = h > 0 ? h : resolution.height;
            session = new WindowedDisplaySession(service, profile,
                    DisplayFlags.clampPreset(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get()),
                    surfaceTexture, width, height, resolveDpi());
            session.ensureDisplay();
            if (session.getDisplayId() <= 0) {
                AppLog.e(TAG, "窗口化建屏失败：displayId 无效");
                toast(R.string.display_window_build_failed);
                dismiss();
                return;
            }
            if (!session.startApp(packageName)) {
                AppLog.e(TAG, "窗口化启动应用失败：" + packageName);
                toast(getContext().getString(R.string.display_window_app_failed, packageName));
            }
            titleView.setText(packageName + " · displayId=" + session.getDisplayId());
        } catch (Throwable e) {
            AppLog.e(TAG, "窗口化虚拟屏启动失败", e);
            toast(R.string.display_window_build_failed);
            dismiss();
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

    private int resolveDpi() {
        DisplayProfile profile = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
        if (profile.getDensityDpi() > 0) return profile.getDensityDpi();
        return DisplaySession.mainMetrics()[2];
    }

    // 点击/滑动：按纹理坐标反算到屏坐标，再走特权注入
    private boolean onTouch(View view, MotionEvent event) {
        WindowedDisplaySession currentSession = session;
        if (currentSession == null || currentSession.isReleased()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                downTime = System.currentTimeMillis();
            }
            case MotionEvent.ACTION_UP -> {
                int[] start = currentSession.mapTouch(downX, downY, view.getWidth(), view.getHeight());
                int[] end = currentSession.mapTouch(event.getX(), event.getY(), view.getWidth(), view.getHeight());
                long duration = Math.max(50, System.currentTimeMillis() - downTime);
                float distance = (float) Math.hypot(end[0] - start[0], end[1] - start[1]);
                if (distance < DisplayUtil.dp2px(getContext(), 8)) {
                    currentSession.injectTap(end[0], end[1]);
                } else {
                    IDisplayService service = DisplayCapability.displayService();
                    if (service != null) {
                        service.injectStroke(currentSession.getDisplayId(),
                                new int[]{start[0], end[0]}, new int[]{start[1], end[1]},
                                new long[]{0, duration});
                    }
                }
            }
            default -> {
            }
        }
        return true;
    }

    @Override
    public void dismiss() {
        if (dismissed) return;
        dismissed = true;
        if (session != null) {
            session.release();
            session = null;
        }
        try {
            FloatWindow.dismiss(DisplayWindowFloatView.class.getName());
        } catch (Throwable ignored) {
        }
        if (current == this) current = null;
    }
}
