package top.bogey.touch_tool.ui.shortcut;

import android.content.Context;
import android.widget.Toast;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.mcp.McpToolRegistry;

// 任务选择对话框：桌面快捷方式与 Tasker 插件配置共用同一套「手动任务」列表
public class TaskPickerDialog {
    private TaskPickerDialog() {
    }

    public interface Callback {
        void onTaskSelected(Task task);
    }

    public static void show(Context context, String title, Callback callback) {
        List<Task> tasks = selectableTasks();
        if (tasks.isEmpty()) {
            Toast.makeText(context, R.string.shortcut_no_task, Toast.LENGTH_SHORT).show();
            return;
        }

        String[] titles = new String[tasks.size()];
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            String name = task.getTitle();
            titles[i] = name == null || name.isEmpty() ? task.getId() : name;
        }

        new MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setItems(titles, (dialog, which) -> callback.onTaskSelected(tasks.get(which)))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // 只列有手动执行入口的任务
    public static List<Task> selectableTasks() {
        List<Task> tasks = new ArrayList<>();
        for (Task task : TaskSaver.getInstance().getTasks(ManualStartAction.class)) {
            if (task == null) continue;
            if (McpToolRegistry.findStartAction(task) == null) continue;
            tasks.add(task);
        }
        return tasks;
    }
}
