package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatImageView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.setting.SettingSave;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.ui.blueprint.picker.FloatBaseCallback;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindowHelper;

/**
 * 可拖动悬浮按钮：点击弹出任务列表执行，拖动移动（FloatViewParent 既有拖动机制），位置存 MMKV。
 */
@SuppressLint("ViewConstructor")
public class FloatingButtonFloatView extends AppCompatImageView implements FloatInterface {
    private final static String TAG = FloatingButtonFloatView.class.getName();
    private final static SettingSave<Point> POS_SAVE = new SettingSave<>("FLOATING_BUTTON_POS", new Point(-1, -1));
    private final static Handler handler = new Handler(Looper.getMainLooper());
    private final static int SHOW_RETRY = 20;

    // 设置开关或无障碍启停后刷新显示状态；KeepAliveFloatView 异步出现，做有限次重试
    public static void refresh() {
        handler.post(() -> refreshInternal(0));
    }

    private static void refreshInternal(int retry) {
        if (FloatWindow.getView(TAG) != null) dismissWindow();
        if (!SettingSaver.TASK_FLOATING_BUTTON.get()) return;

        KeepAliveFloatView keepView = (KeepAliveFloatView) FloatWindow.getView(KeepAliveFloatView.class.getName());
        if (keepView == null) {
            if (retry < SHOW_RETRY) handler.postDelayed(() -> refreshInternal(retry + 1), 500);
            return;
        }
        new FloatingButtonFloatView(keepView.getThemeContext()).show();
    }

    public static void dismissWindow() {
        FloatWindow.dismiss(TAG);
    }

    public FloatingButtonFloatView(@NonNull Context context) {
        super(context);
        int size = (int) DisplayUtil.dp2px(context, 48);
        DisplayUtil.setViewWidth(this, size);
        DisplayUtil.setViewHeight(this, size);
        setImageResource(R.drawable.icon_assignment);
        setColorFilter(DisplayUtil.getAttrColor(context, R.attr.colorPrimaryLight));
        int padding = (int) DisplayUtil.dp2px(context, 10);
        setPadding(padding, padding, padding, padding);
        setClickable(true);

        // 点击弹任务列表执行；拖动由 FloatViewParent 的位移阈值机制区分（位移小于阈值视为点击）
        setOnClickListener(v -> showTaskList());
    }

    // 列出全部启用手动执行任务，选中后运行
    private void showTaskList() {
        List<ChoiceExecuteFloatView.Choice> choices = new ArrayList<>();
        Map<String, TaskInfoSummary.ManualExecuteInfo> map = new LinkedHashMap<>();
        for (Task task : TaskSaver.getInstance().getOrderTasks(ManualStartAction.class)) {
            for (Action action : task.getActions(ManualStartAction.class)) {
                ManualStartAction startAction = (ManualStartAction) action;
                if (!startAction.isEnable()) continue;
                choices.add(new ChoiceExecuteFloatView.Choice(startAction.getId(), task.getTitle(), null));
                map.put(startAction.getId(), new TaskInfoSummary.ManualExecuteInfo(task, startAction));
            }
        }

        ChoiceExecuteFloatView.showChoice(getContext().getString(R.string.execute_task_action), choices, 0, id -> {
            TaskInfoSummary.ManualExecuteInfo info = map.get(id);
            if (info == null) return;
            MainAccessibilityService service = MainApplication.getInstance().getService();
            if (service == null || !service.isEnabled()) return;
            service.runTask(info.task(), info.action());
        });
    }

    @Override
    public void show() {
        Point point = POS_SAVE.get();
        Point location;
        if (point.x < 0 || point.y < 0) {
            // 默认位置：屏幕右侧中部
            android.graphics.Rect area = DisplayUtil.getScreenArea(getContext());
            location = new Point(area.right - (int) DisplayUtil.dp2px(getContext(), 72), area.centerY());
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
                .setCallback(new FloatingButtonCallback())
                .show();
    }

    @Override
    public void dismiss() {
        FloatWindow.dismiss(TAG);
    }

    // 拖动结束后保存位置
    private static class FloatingButtonCallback extends FloatBaseCallback {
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
