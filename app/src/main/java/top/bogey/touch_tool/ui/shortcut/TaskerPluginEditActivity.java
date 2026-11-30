package top.bogey.touch_tool.ui.shortcut;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskerPluginReceiver;

// Tasker/Locale 插件配置页：选一个手动任务，把任务 id 写进插件 Bundle
public class TaskerPluginEditActivity extends Activity {
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        List<Task> tasks = TaskPickerDialog.selectableTasks();
        if (tasks.isEmpty()) {
            TextView textView = new TextView(this);
            textView.setText(R.string.shortcut_no_task);
            setContentView(textView);
            setResult(RESULT_CANCELED);
            return;
        }

        String[] titles = new String[tasks.size()];
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            String name = task.getTitle();
            titles[i] = name == null || name.isEmpty() ? task.getId() : name;
        }

        ListView listView = new ListView(this);
        listView.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, titles));
        listView.setOnItemClickListener((parent, view, position, id) -> {
            Task task = tasks.get(position);
            setResult(RESULT_OK, buildResult(task));
            finish();
        });
        setContentView(listView);
    }

    // 回传 Tasker 需要的 Bundle 与摘要文案
    private Intent buildResult(Task task) {
        String title = task.getTitle();
        if (title == null || title.isEmpty()) title = task.getId();

        Bundle bundle = new Bundle();
        bundle.putString(TaskerPluginReceiver.KEY_TASK_ID, task.getId());

        // Locale 旧版按组件名过滤插件，写入后部分版本仍依赖 Intent 的 component
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(this, TaskerPluginReceiver.class));
        intent.putExtra(TaskerPluginReceiver.EXTRA_BUNDLE, bundle);
        intent.putExtra(TaskerPluginReceiver.EXTRA_STRING_BLURB, title);
        return intent;
    }
}
