package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSave;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindowHelper;

/**
 * 边缘抽屉手柄：窄条贴在屏幕右缘，拖动改位置（位置存 MMKV），点击展开/收起抽屉面板。
 */
@SuppressLint("ViewConstructor")
public class EdgeDrawerHandleFloatView extends LinearLayout implements FloatInterface {
    private final static String TAG = EdgeDrawerHandleFloatView.class.getName();
    private final static SettingSave<Point> POS_SAVE = new SettingSave<>("EDGE_DRAWER_POS", new Point(-1, -1));

    public static void toggle(Context context) {
        if (FloatWindow.getView(TAG) != null) {
            dismissWindow();
            return;
        }
        KeepAliveFloatView keepView = (KeepAliveFloatView) FloatWindow.getView(KeepAliveFloatView.class.getName());
        if (keepView == null) return;
        new EdgeDrawerHandleFloatView(keepView.getThemeContext()).show();
    }

    public static void dismissWindow() {
        FloatWindow.dismiss(TAG);
        EdgeDrawerFloatView.dismissWindow();
    }

    public EdgeDrawerHandleFloatView(@NonNull Context context) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);

        // 圆角窄条
        GradientDrawable background = new GradientDrawable();
        background.setColor(DisplayUtil.getAttrColor(context, R.attr.colorPrimaryLight));
        background.setCornerRadius(DisplayUtil.dp2px(context, 12));
        setBackground(background);

        int width = (int) DisplayUtil.dp2px(context, 14);
        int height = (int) DisplayUtil.dp2px(context, 96);
        DisplayUtil.setViewWidth(this, width);
        DisplayUtil.setViewHeight(this, height);

        setOnClickListener(v -> EdgeDrawerFloatView.toggle(context));
    }

    @Override
    public void show() {
        Point point = POS_SAVE.get();
        Point location;
        if (point.x < 0 || point.y < 0) {
            // 默认：屏幕右缘垂直居中
            android.graphics.Rect area = DisplayUtil.getScreenArea(getContext());
            location = new Point(area.right - (int) DisplayUtil.dp2px(getContext(), 7), area.centerY());
        } else {
            location = new Point(point);
        }

        FloatWindow.with(MainApplication.getInstance().getService())
                .setLayout(this)
                .setTag(TAG)
                .setLocation(EAnchor.CENTER, location.x, location.y)
                .setAnchor(EAnchor.CENTER)
                .setDragAble(true)
                .setSpecial(true)
                .setCallback(new HandleCallback())
                .show();
    }

    @Override
    public void dismiss() {
        FloatWindow.dismiss(TAG);
    }

    private static class HandleCallback extends top.bogey.touch_tool.ui.blueprint.picker.FloatBaseCallback {
        @Override
        public void onDragEnd() {
            super.onDragEnd();
            FloatWindowHelper helper = FloatWindow.getHelper(TAG);
            if (helper != null) {
                POS_SAVE.set(helper.getRelativePoint());
            }
        }
    }
}
