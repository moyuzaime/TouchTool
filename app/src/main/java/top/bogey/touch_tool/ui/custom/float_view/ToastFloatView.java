package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.LayoutInflater;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.databinding.FloatToastBinding;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;


@SuppressLint("ViewConstructor")
public class ToastFloatView extends FrameLayout implements FloatInterface {
    private final FloatToastBinding binding;
    private final Handler handler;

    public static void showToast(String msg, EAnchor anchor, EAnchor gravity, Point pos) {
        showToast(msg, anchor, gravity, pos, 1500);
    }

    // 底部居中的浮窗 Toast，带时长（毫秒）；默认 2 秒，供日志/提示类浮窗复用
    public static void showToast(String msg, long durationMs) {
        Size size = DisplayUtil.getScreenSize(MainApplication.getInstance());
        showToast(msg, EAnchor.BOTTOM_CENTER, EAnchor.BOTTOM_CENTER, new Point(0, -size.getHeight() / 5), durationMs);
    }

    public static void showToast(String msg) {
        showToast(msg, 2000);
    }

    // 按提示框上的锚点定位到屏幕绝对坐标（屏幕基准固定左上角，pos 直接就是锚点的屏幕坐标）
    public static void showToastAt(String msg, EAnchor anchor, Point absoluteAnchorPoint) {
        showToast(msg, anchor, EAnchor.TOP_LEFT, absoluteAnchorPoint);
    }

    private static void showToast(String msg, EAnchor anchor, EAnchor gravity, Point pos, long durationMs) {
        // 悬浮窗体系依赖无障碍服务；服务不在时直接返回，由调用方退化到系统 Toast
        if (MainApplication.getInstance().getService() == null) return;
        KeepAliveFloatView keepView = (KeepAliveFloatView) FloatWindow.getView(KeepAliveFloatView.class.getName());
        // 主题上下文优先取保活悬浮窗，不存在时退回应用上下文，不能因此吞掉提示
        Context context = keepView != null ? keepView.getThemeContext() : MainApplication.getInstance();
        new Handler(Looper.getMainLooper()).post(() -> {
            ToastFloatView toastView = (ToastFloatView) FloatWindow.getView(ToastFloatView.class.getName());
            if (toastView == null) {
                toastView = new ToastFloatView(context);
                toastView.show();
            }
            toastView.innerShowToast(msg, anchor, gravity, pos, durationMs);
        });
    }

    private ToastFloatView(@NonNull Context context) {
        super(context);
        binding = FloatToastBinding.inflate(LayoutInflater.from(context), this, true);
        handler = new Handler(Looper.getMainLooper());
    }

    private void innerShowToast(String msg, EAnchor anchor, EAnchor gravity, Point pos, long durationMs) {
        binding.title.setText(msg);
        post(() -> FloatWindow.setLocation(ToastFloatView.class.getName(), anchor, gravity, pos));
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(this::dismiss, durationMs);
    }

    @Override
    public void show() {
        Size screenSize = DisplayUtil.getScreenSize(getContext());
        FloatWindow.with(MainApplication.getInstance().getService())
                .setLayout(this)
                .setTag(ToastFloatView.class.getName())
                .setLocation(EAnchor.BOTTOM_CENTER, 0, -screenSize.getHeight() / 5)
                .setSpecial(true)
                .setDragAble(false)
                .show();
    }

    @Override
    public void dismiss() {
        // 先停掉延时任务，避免窗口关闭后回调仍在跑
        handler.removeCallbacksAndMessages(null);
        FloatWindow.dismiss(ToastFloatView.class.getName());
    }
}
