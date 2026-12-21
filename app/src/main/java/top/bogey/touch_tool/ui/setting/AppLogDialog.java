package top.bogey.touch_tool.ui.setting;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.databinding.DialogLogBinding;
import top.bogey.touch_tool.databinding.ItemFilterChipBinding;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;

// 同一布局内固定标题和操作栏，只有日志列表随剩余高度伸缩。
final class AppLogDialog {
    private final DialogLogBinding binding;
    private final LogAdapter adapter = new LogAdapter();

    // 使用弹窗主题创建控件，关闭弹窗不改变记录状态。
    static AlertDialog show(Context context, Runnable export) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context);
        AppLogDialog content = new AppLogDialog(builder.getContext());
        AlertDialog dialog = builder.setView(content.binding.getRoot()).create();
        content.binding.closeButton.setOnClickListener(v -> dialog.dismiss());
        content.binding.exportButton.setOnClickListener(v -> {
            dialog.dismiss();
            export.run();
        });
        Window window = dialog.getWindow();
        if (window != null) {
            WindowManager.LayoutParams params = window.getAttributes();
            params.width = Math.min(DisplayUtil.getScreenArea(context).width(), Math.round(DisplayUtil.dp2px(context, 640)));
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            window.setAttributes(params);
        }
        dialog.show();
        return dialog;
    }

    // 停录时同步最后一批记录，保留独立的界面事件偏好。
    private AppLogDialog(Context context) {
        binding = DialogLogBinding.inflate(LayoutInflater.from(context));
        binding.recyclerView.setAdapter(adapter);
        binding.recordSwitch.setChecked(AppLog.isRecording());
        binding.eventLogSwitch.setEnabled(AppLog.isRecording());
        binding.eventLogSwitch.setChecked(SettingSaver.APP_LOG_EVENT.get());
        binding.eventLogSwitch.setOnCheckedChangeListener((button, checked) -> SettingSaver.APP_LOG_EVENT.set(checked));
        binding.recordSwitch.setOnCheckedChangeListener((button, checked) -> {
            AppLog.setRecording(checked);
            SettingSaver.APP_LOG_ENABLED.set(checked);
            binding.eventLogSwitch.setEnabled(checked);
            refresh();
        });
        binding.clearButton.setOnClickListener(v -> {
            AppLog.clear();
            refresh();
        });
        refresh();
    }

    // 重建当前快照和筛选项，清除后不保留已经失效的分类。
    private void refresh() {
        Context context = binding.getRoot().getContext();
        List<AppLog.Entry> logs = AppLog.getLogs();
        binding.logTitle.setText(context.getString(R.string.app_log_count, logs.size()));
        adapter.setLogs(logs);
        binding.categoryGroup.removeAllViews();
        Set<String> categories = new LinkedHashSet<>();
        categories.add(null);
        for (AppLog.Entry entry : logs) categories.add(entry.category());
        for (String category : categories) {
            Chip chip = ItemFilterChipBinding.inflate(LayoutInflater.from(context), binding.categoryGroup, false).getRoot();
            chip.setText(category == null ? context.getString(R.string.app_setting_log_filter_all) : category);
            binding.categoryGroup.addView(chip);
            chip.setChecked(category == null);
            chip.setOnClickListener(v -> adapter.setCategoryFilter(category));
        }
        binding.emptyText.setVisibility(logs.isEmpty() ? View.VISIBLE : View.GONE);
    }
}
