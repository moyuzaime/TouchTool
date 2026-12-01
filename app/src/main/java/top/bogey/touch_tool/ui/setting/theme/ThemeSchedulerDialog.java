package top.bogey.touch_tool.ui.setting.theme;

import android.content.Context;
import android.view.LayoutInflater;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.databinding.DialogThemeSchedulerBinding;
import top.bogey.touch_tool.utils.theme.ThemeScheduler;

// 智能主题策略弹窗（C11）：策略可组合勾选，时段切换开启时编辑日间/夜间起点，确认后立即应用
public class ThemeSchedulerDialog {
    private final Context context;
    private final DialogThemeSchedulerBinding binding;

    private ThemeSchedulerDialog(Context context) {
        this.context = context;
        binding = DialogThemeSchedulerBinding.inflate(LayoutInflater.from(context));
    }

    public static void show(Context context) {
        if (context == null) return;
        new ThemeSchedulerDialog(context).show();
    }

    private void show() {
        int strategy = SettingSaver.THEME_SCHEDULER_STRATEGY.get();
        binding.wallpaperCheck.setChecked(ThemeScheduler.hasStrategy(strategy, ThemeScheduler.STRATEGY_WALLPAPER));
        binding.periodCheck.setChecked(ThemeScheduler.hasStrategy(strategy, ThemeScheduler.STRATEGY_TIME_PERIOD));
        binding.powerCheck.setChecked(ThemeScheduler.hasStrategy(strategy, ThemeScheduler.STRATEGY_DEVICE_STATE));
        binding.dayStartEdit.setText(SettingSaver.THEME_PERIOD_DAY_START.get());
        binding.nightStartEdit.setText(SettingSaver.THEME_PERIOD_NIGHT_START.get());

        // 时段编辑区只在勾选时段切换时可用
        Runnable refreshPeriodBox = () -> {
            boolean enabled = binding.periodCheck.isChecked();
            binding.dayStartEdit.setEnabled(enabled);
            binding.nightStartEdit.setEnabled(enabled);
            binding.periodBox.setAlpha(enabled ? 1f : 0.4f);
        };
        binding.periodCheck.setOnCheckedChangeListener((button, checked) -> refreshPeriodBox.run());
        refreshPeriodBox.run();

        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.preference_setting_theme_scheduler)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.enter, (dialog, which) -> {
                    int newStrategy = ThemeScheduler.STRATEGY_OFF;
                    if (binding.wallpaperCheck.isChecked()) newStrategy |= ThemeScheduler.STRATEGY_WALLPAPER;
                    if (binding.periodCheck.isChecked()) newStrategy |= ThemeScheduler.STRATEGY_TIME_PERIOD;
                    if (binding.powerCheck.isChecked()) newStrategy |= ThemeScheduler.STRATEGY_DEVICE_STATE;

                    String dayStart = normalizeTime(binding.dayStartEdit.getText());
                    String nightStart = normalizeTime(binding.nightStartEdit.getText());

                    SettingSaver.THEME_SCHEDULER_STRATEGY.set(newStrategy);
                    SettingSaver.THEME_PERIOD_DAY_START.set(dayStart);
                    SettingSaver.THEME_PERIOD_NIGHT_START.set(nightStart);
                    // 保存后立即应用：取色/时段排程/省电判定全部重新计算
                    ThemeScheduler.apply();
                })
                .show();
    }

    // HH:mm 归一化：非法输入回退默认值
    private String normalizeTime(CharSequence text) {
        if (text == null) return "00:00";
        String value = text.toString().trim();
        if (!value.matches("\\d{1,2}:\\d{2}")) return "00:00";
        String[] parts = value.split(":");
        int hour = Integer.parseInt(parts[0]);
        int minute = Integer.parseInt(parts[1]);
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return "00:00";
        return String.format("%02d:%02d", hour, minute);
    }
}
