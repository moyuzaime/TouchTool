package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatTextView;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.save.variable.VariableSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

/**
 * 边缘抽屉面板：手动任务列表 + 全局变量值显示（打开时刷新），点任务运行并收起。
 */
@SuppressLint("ViewConstructor")
public class EdgeDrawerFloatView extends LinearLayout implements FloatInterface {
    private final static String TAG = EdgeDrawerFloatView.class.getName();
    private final static int WIDTH_DP = 240;

    private final LinearLayout contentBox;

    public static void toggle(Context context) {
        if (FloatWindow.getView(TAG) != null) {
            dismissWindow();
            return;
        }
        KeepAliveFloatView keepView = (KeepAliveFloatView) FloatWindow.getView(KeepAliveFloatView.class.getName());
        if (keepView == null) return;
        new EdgeDrawerFloatView(keepView.getThemeContext()).show();
    }

    public static void dismissWindow() {
        FloatWindow.dismiss(TAG);
    }

    public EdgeDrawerFloatView(@NonNull Context context) {
        super(context);
        setOrientation(VERTICAL);
        int padding = (int) DisplayUtil.dp2px(context, 12);
        setPadding(padding, padding, padding, padding);
        setBackgroundColor(DisplayUtil.getAttrColor(context, com.google.android.material.R.attr.colorSurface));

        AppCompatTextView title = new AppCompatTextView(context);
        title.setText(R.string.edge_drawer);
        title.setTextSize(16);
        title.setGravity(Gravity.CENTER);
        addView(title, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scrollView = new ScrollView(context);
        contentBox = new LinearLayout(context);
        contentBox.setOrientation(VERTICAL);
        scrollView.addView(contentBox, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(scrollView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
    }

    // 打开时刷新内容
    private void refreshContent() {
        Context context = getContext();
        contentBox.removeAllViews();

        // 任务列表
        AppCompatTextView taskTitle = new AppCompatTextView(context);
        taskTitle.setText(R.string.edge_drawer_tasks);
        taskTitle.setTextColor(DisplayUtil.getAttrColor(context, android.R.attr.textColorSecondary));
        taskTitle.setTextSize(13);
        contentBox.addView(taskTitle);

        List<Task> tasks = TaskSaver.getInstance().getOrderTasks(ManualStartAction.class);
        for (Task task : tasks) {
            for (Action action : task.getActions(ManualStartAction.class)) {
                ManualStartAction startAction = (ManualStartAction) action;
                if (!startAction.isEnable()) continue;
                AppCompatTextView item = new AppCompatTextView(context);
                item.setText(task.getTitle());
                item.setTextSize(14);
                int itemPadding = (int) DisplayUtil.dp2px(context, 8);
                item.setPadding(0, itemPadding, 0, itemPadding);
                item.setOnClickListener(v -> {
                    MainAccessibilityService service = MainApplication.getInstance().getService();
                    if (service != null && service.isEnabled()) {
                        service.runTask(task, startAction);
                    }
                    dismiss();
                });
                contentBox.addView(item);
            }
        }

        // 全局变量值（打开时取一次快照）
        AppCompatTextView varTitle = new AppCompatTextView(context);
        varTitle.setText(R.string.edge_drawer_variables);
        varTitle.setTextColor(DisplayUtil.getAttrColor(context, android.R.attr.textColorSecondary));
        varTitle.setTextSize(13);
        varTitle.setPadding(0, (int) DisplayUtil.dp2px(context, 12), 0, 0);
        contentBox.addView(varTitle);

        for (Variable variable : VariableSaver.getInstance().getVars()) {
            AppCompatTextView item = new AppCompatTextView(context);
            item.setText(variable.getTitle() + " : " + (variable.getSaveValue() == null ? "" : variable.getSaveValue().toString()));
            item.setTextSize(14);
            int itemPadding = (int) DisplayUtil.dp2px(context, 8);
            item.setPadding(0, itemPadding, 0, itemPadding);
            contentBox.addView(item);
        }
    }

    @Override
    public void show() {
        refreshContent();

        int width = (int) DisplayUtil.dp2px(getContext(), WIDTH_DP);
        int height = DisplayUtil.getScreenArea(getContext()).height();
        DisplayUtil.setViewWidth(this, width);
        DisplayUtil.setViewHeight(this, height);

        FloatWindow.with(MainApplication.getInstance().getService())
                .setLayout(this)
                .setTag(TAG)
                .setLocation(EAnchor.TOP_RIGHT, 0, 0)
                .setAnchor(EAnchor.TOP_RIGHT)
                .setDragAble(false)
                .setSpecial(true)
                .show();
    }

    @Override
    public void dismiss() {
        FloatWindow.dismiss(TAG);
    }
}
