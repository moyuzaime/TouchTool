package top.bogey.touch_tool.ui.setting;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.Nullable;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.databinding.ActivityDisplaySettingBinding;
import top.bogey.touch_tool.service.display.DisplayCapability;
import top.bogey.touch_tool.service.display.DisplayFlags;
import top.bogey.touch_tool.service.display.DisplayKeepAlivePolicy;
import top.bogey.touch_tool.service.display.DisplayProfile;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.DisplaySessionPool;
import top.bogey.touch_tool.service.display.IDisplayService;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.ui.BaseActivity;
import top.bogey.touch_tool.utils.DisplayUtil;

// 虚拟屏二级设置：运行位置、建屏参数（A1）、flags 预设（A4）、屏生命周期（A3）、并发上限（A2）、
// 主屏接管（D1）、挂机保活（E1）、预览（F3）、特权通道与诊断集中在这里。
public class DisplaySettingActivity extends BaseActivity {
    private ActivityDisplaySettingBinding binding;
    private boolean refreshing;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityDisplaySettingBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        binding.toolBar.setNavigationOnClickListener(v -> finish());

        // 任务默认运行屏幕：没有 Root/Shizuku 或系统版本低时不允许选虚拟屏，提示原因并退回主屏
        binding.taskDisplayModeSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            if (index == 1 && !DisplayCapability.isAvailable()) {
                Toast.makeText(this, unavailableReason(), Toast.LENGTH_SHORT).show();
                binding.taskDisplayModeSelect.checkIndex(0);
                return;
            }
            SettingSaver.TASK_DISPLAY_MODE.set(index == 1 ? 1 : 0);
            // 系统未声明支持副屏只作提示，不作硬门槛（方案阶段 0）
            if (index == 1 && !DisplayCapability.hasSecondaryDisplayFeature(this)) {
                Toast.makeText(this, R.string.display_secondary_not_declared, Toast.LENGTH_SHORT).show();
            }
        });

        // A1 建屏参数：跟随主屏 / 预设 / 自定义
        binding.displayProfileSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            if (index == 0) {
                SettingSaver.TASK_DISPLAY_PROFILE.set("");
            } else if (index <= DisplayProfile.PRESETS.length) {
                SettingSaver.TASK_DISPLAY_PROFILE.set(DisplayProfile.preset(index - 1).toJson());
            } else {
                showCustomProfileDialog();
                return;
            }
            Toast.makeText(this, R.string.display_profile_saved, Toast.LENGTH_SHORT).show();
            refreshProfile();
        });

        // A3 屏生命周期
        binding.displayKeepAliveSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MODE.set(Math.min(index, DisplayKeepAlivePolicy.MODE_KEEP_MINUTES));
            refreshKeepAlive();
        });
        binding.displayKeepAliveMinutes.setOnClickListener(v -> showNumberDialog(
                R.string.display_keep_alive_minutes, SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MINUTES.get(),
                1, 120, value -> {
                    SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MINUTES.set(value);
                    refreshKeepAlive();
                }));

        // A2 并发上限
        binding.displayMaxScreensSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            SettingSaver.TASK_DISPLAY_MAX_SCREENS.set(index + 1);
            refreshScreenLimit();
        });

        // D1 主屏接管超时与自动挪回
        binding.displayTakeoverTimeout.setOnClickListener(v -> showNumberDialog(
                R.string.display_main_takeover_timeout,
                SettingSaver.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT.get(), 0, 120, value -> {
                    SettingSaver.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT.set(value);
                    refreshTakeover();
                }));
        binding.displayAutoMoveBackSwitch.setOnSwitchClickListener(v ->
                SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.set(binding.displayAutoMoveBackSwitch.isChecked()));

        // 预览与点击穿透（F3）
        binding.displayPreviewSwitch.setOnSwitchClickListener(v ->
                SettingSaver.TASK_DISPLAY_PREVIEW.set(binding.displayPreviewSwitch.isChecked()));
        binding.displayPreviewClickThroughSwitch.setOnSwitchClickListener(v ->
                SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(
                        binding.displayPreviewClickThroughSwitch.isChecked()));
        // C4 录制（默认关闭，含隐私提示）
        binding.displayRecordSwitch.setOnSwitchClickListener(v ->
                SettingSaver.TASK_DISPLAY_RECORD.set(binding.displayRecordSwitch.isChecked()));

        // A4 flags 预设与恢复默认
        binding.displayFlagsPresetSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            SettingSaver.TASK_DISPLAY_FLAGS_PRESET.set(DisplayFlags.clampPreset(index));
            refreshFlags();
        });
        binding.displayFlagsReset.setOnClickListener(v -> {
            SettingSaver.TASK_DISPLAY_FLAGS_PRESET.set(DisplayFlags.PRESET_DEFAULT);
            Toast.makeText(this, R.string.display_flags_reset_done, Toast.LENGTH_SHORT).show();
            refreshFlags();
        });

        // E1 挂机保活与电池优化白名单
        binding.displayActivityKeepSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (refreshing || !isChecked) return;
            int index = group.indexOfChild(group.findViewById(checkedId));
            if (index < 0) return;
            SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP.set(index);
            refreshActivityKeep();
        });
        binding.displayActivityKeepInterval.setOnClickListener(v -> showNumberDialog(
                R.string.display_activity_keep_interval,
                SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL.get(), 1, 120, value -> {
                    SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL.set(value);
                    refreshActivityKeep();
                }));
        binding.displayBatteryWhitelist.setOnClickListener(v -> requestBatteryWhitelist());
        // A6 窗口化：选一个应用投到可触摸的悬浮窗
        binding.displayWindowMode.setOnClickListener(v -> showWindowedAppPicker());

        binding.displayRefreshStatus.setOnClickListener(v -> refreshStatus());
        binding.displayReleaseAll.setOnClickListener(v -> releaseAll());
        binding.displayCompatibilityCheck.setOnClickListener(v -> CompatibilityCheckDialog.show(this));
        binding.displaySuperUserStatus.setOnClickListener(v ->
                Toast.makeText(this, R.string.display_super_user_switch_hint, Toast.LENGTH_SHORT).show());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void refreshStatus() {
        if (binding == null) return;
        refreshing = true;
        binding.taskDisplayModeSelect.checkIndex(SettingSaver.TASK_DISPLAY_MODE.get() == 1 ? 1 : 0);
        refreshing = false;
        // 无特权通道时整行置灰（仍可展开，点虚拟屏会提示原因并回退）
        binding.taskDisplayModeSelect.setAlpha(DisplayCapability.isAvailable() ? 1f : 0.5f);
        binding.displayPreviewSwitch.setChecked(SettingSaver.TASK_DISPLAY_PREVIEW.get());
        binding.displayPreviewClickThroughSwitch.setChecked(SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get());
        binding.displayRecordSwitch.setChecked(SettingSaver.TASK_DISPLAY_RECORD.get());
        binding.displayAutoMoveBackSwitch.setChecked(SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.get());
        binding.displaySuperUserStatus.setDescription(superUserStatus());
        binding.displayCapabilityStatus.setDescription(capabilityStatus());
        refreshProfile();
        refreshKeepAlive();
        refreshScreenLimit();
        refreshTakeover();
        refreshFlags();
        refreshActivityKeep();
        binding.displayBuildInfo.setDescription(buildInfo());
        int alpha = DisplayCapability.isAvailable() ? 1 : 0;
        binding.displayProfileSelect.setAlpha(alpha == 0 ? 0.5f : 1f);
        binding.displayKeepAliveSelect.setAlpha(alpha == 0 ? 0.5f : 1f);
        binding.displayFlagsPresetSelect.setAlpha(alpha == 0 ? 0.5f : 1f);
    }

    private void refreshProfile() {
        DisplayProfile profile = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
        int index = 0;
        if (profile.getMode() == DisplayProfile.MODE_PRESET) {
            for (int i = 0; i < DisplayProfile.PRESETS.length; i++) {
                DisplayProfile.Preset preset = DisplayProfile.PRESETS[i];
                if (preset.width == profile.getWidth() && preset.height == profile.getHeight()
                        && preset.densityDpi == profile.getDensityDpi()) {
                    index = i + 1;
                    break;
                }
            }
        } else if (profile.getMode() == DisplayProfile.MODE_CUSTOM) {
            index = DisplayProfile.PRESETS.length + 1;
        }
        refreshing = true;
        binding.displayProfileSelect.checkIndex(index);
        refreshing = false;
    }

    private void refreshKeepAlive() {
        int mode = SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MODE.get();
        refreshing = true;
        binding.displayKeepAliveSelect.checkIndex(Math.max(0, Math.min(2, mode)));
        refreshing = false;
        binding.displayKeepAliveMinutes.setDescription(
                getString(R.string.display_keep_alive_minutes_value,
                        SettingSaver.TASK_DISPLAY_KEEP_ALIVE_MINUTES.get()));
    }

    private void refreshScreenLimit() {
        int max = SettingSaver.TASK_DISPLAY_MAX_SCREENS.get();
        refreshing = true;
        binding.displayMaxScreensSelect.checkIndex(Math.max(0, Math.min(4, max - 1)));
        refreshing = false;
        // 选择控件没有 setDescription：把池内实时数量放到行尾小按钮上
        binding.displayMaxScreensSelect.setCornerText(
                getString(R.string.display_pool_count, DisplaySessionPool.getInstance().size()));
    }

    private void refreshTakeover() {
        int minutes = SettingSaver.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT.get();
        binding.displayTakeoverTimeout.setDescription(minutes <= 0
                ? getString(R.string.display_main_takeover_timeout_desc)
                : getString(R.string.display_keep_alive_minutes_value, minutes));
    }

    private void refreshFlags() {
        refreshing = true;
        binding.displayFlagsPresetSelect.checkIndex(DisplayFlags.clampPreset(
                SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get()));
        refreshing = false;
        int actual = DisplaySession.getLastCreatedFlags();
        if (actual == 0) {
            binding.displayActualFlags.setDescription(getString(R.string.display_actual_flags_none));
        } else {
            String preset = DisplayFlags.presetName(SettingSaver.TASK_DISPLAY_FLAGS_PRESET.get());
            binding.displayActualFlags.setDescription(String.format("0x%08X", actual)
                    + " · " + preset + " · " + DisplaySession.getLastCreatedProfile());
        }
    }

    private void refreshActivityKeep() {
        int mode = SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP.get();
        refreshing = true;
        binding.displayActivityKeepSelect.checkIndex(Math.max(0, Math.min(3, mode)));
        refreshing = false;
        binding.displayActivityKeepInterval.setDescription(getString(
                R.string.display_activity_keep_interval_desc)
                + "（" + SettingSaver.TASK_DISPLAY_ACTIVITY_KEEP_INTERVAL.get() + " 分钟）");
        binding.displayBatteryWhitelist.setDescription(isIgnoringBatteryOptimizations()
                ? getString(R.string.display_battery_whitelist_done)
                : getString(R.string.display_battery_whitelist_desc));
    }

    private boolean isIgnoringBatteryOptimizations() {
        try {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            return powerManager != null && powerManager.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable e) {
            return false;
        }
    }

    private void requestBatteryWhitelist() {
        if (isIgnoringBatteryOptimizations()) {
            Toast.makeText(this, R.string.display_battery_whitelist_done, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Throwable e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable ignored) {
                Toast.makeText(this, R.string.display_battery_whitelist_failed, Toast.LENGTH_SHORT).show();
            }
        }
    }

    // A6 窗口化：选一个第三方应用投到悬浮窗（TextureView 承载虚拟屏 Surface）
    private void showWindowedAppPicker() {
        if (!DisplayCapability.isAvailable()) {
            Toast.makeText(this, unavailableReason(), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            java.util.List<android.content.pm.PackageInfo> apps =
                    top.bogey.touch_tool.service.TaskInfoSummary.getInstance().findApps("", false);
            if (apps == null || apps.isEmpty()) return;
            String[] labels = new String[apps.size()];
            String[] packages = new String[apps.size()];
            android.content.pm.PackageManager packageManager = getPackageManager();
            for (int i = 0; i < apps.size(); i++) {
                packages[i] = apps.get(i).packageName;
                try {
                    labels[i] = packageManager.getApplicationLabel(
                            packageManager.getApplicationInfo(packages[i], 0)).toString();
                } catch (Throwable e) {
                    labels[i] = packages[i];
                }
            }
            new android.app.AlertDialog.Builder(this)
                    .setTitle(R.string.display_window_select_app)
                    .setItems(labels, (dialog, which) -> {
                        top.bogey.touch_tool.ui.custom.float_view.DisplayWindowFloatView.show(packages[which]);
                        Toast.makeText(this, R.string.display_window_started, Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        } catch (Throwable e) {
            Toast.makeText(this, R.string.display_capability_unavailable_generic, Toast.LENGTH_SHORT).show();
        }
    }

    private String superUserStatus() {
        int selected = SettingSaver.PERMISSION_SUPER_USER.get();        if (selected == 0) return getString(R.string.display_super_user_disabled);
        String mode = selected == 1 ? "Shizuku模式" : "Root模式";
        ISuperUser superUser = SuperUser.getInstance();
        boolean valid = superUser != null && superUser.isValid();
        return mode + " · " + getString(valid ? R.string.display_super_user_connected
                : R.string.display_super_user_disconnected);
    }

    private String capabilityStatus() {
        if (!DisplayCapability.isAvailable()) {
            return getString(R.string.display_capability_unavailable, unavailableReason());
        }
        IDisplayService service = DisplayCapability.displayService();
        String channel = service == null ? "" : "（" + service.getClass().getSimpleName() + "）";
        return getString(R.string.display_capability_available) + channel;
    }

    private String buildInfo() {
        DisplayProfile profile = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
        int[] metrics = DisplaySession.mainMetrics();
        return getString(R.string.display_profile) + "：" + profile.label()
                + " · 主屏 " + metrics[0] + "×" + metrics[1] + "@" + metrics[2] + "dpi"
                + " · " + getString(R.string.display_build_info_detail);
    }

    private void releaseAll() {
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.display_release_all)
                .setMessage(R.string.display_release_confirm)
                .setPositiveButton(R.string.display_release_confirm_ok, (dialog, which) -> doReleaseAll())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void doReleaseAll() {
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) {
            Toast.makeText(this, R.string.display_release_none, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            service.releaseAllDisplays();
            DisplaySessionPool.getInstance().destroyAll();
            DisplaySession.invalidateAll();
            Toast.makeText(this, R.string.display_release_done, Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(this, R.string.display_release_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private String unavailableReason() {
        int res = DisplayCapability.reasonRes();
        return res == 0 ? getString(R.string.display_capability_unavailable_generic) : getString(res);
    }

    // 自定义建屏参数：宽/高/DPI 三个输入框
    private void showCustomProfileDialog() {
        DisplayProfile current = DisplayProfile.fromJson(SettingSaver.TASK_DISPLAY_PROFILE.get());
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) DisplayUtil.dp2px(this, 20);
        container.setPadding(padding, padding, padding, padding);
        EditText widthInput = numberInput(
                current.getWidth() <= 0 ? 1280 : current.getWidth(), R.string.display_custom_width);
        EditText heightInput = numberInput(
                current.getHeight() <= 0 ? 720 : current.getHeight(), R.string.display_custom_height);
        EditText dpiInput = numberInput(
                current.getDensityDpi() <= 0 ? 240 : current.getDensityDpi(), R.string.display_custom_dpi);
        container.addView(widthInput);
        container.addView(heightInput);
        container.addView(dpiInput);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.display_custom_title)
                .setView(container)
                .setPositiveButton(R.string.display_custom_apply, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    int width = parsePositive(widthInput.getText().toString());
                    int height = parsePositive(heightInput.getText().toString());
                    int dpi = parsePositive(dpiInput.getText().toString());
                    if (width <= 0 || height <= 0 || dpi <= 0) {
                        Toast.makeText(this, R.string.display_custom_invalid, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    SettingSaver.TASK_DISPLAY_PROFILE.set(
                            DisplayProfile.custom(width, height, dpi).toJson());
                    Toast.makeText(this, R.string.display_custom_applied, Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                    refreshProfile();
                }));
        dialog.setOnDismissListener(d -> refreshProfile());
        dialog.show();
    }

    private EditText numberInput(int value, int hintRes) {
        EditText input = new EditText(this);
        input.setHint(hintRes);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(value));
        return input;
    }

    private int parsePositive(String text) {
        try {
            int value = Integer.parseInt(text.trim());
            return value > 0 ? value : 0;
        } catch (Throwable e) {
            return 0;
        }
    }

    // 数字输入弹窗：分钟数等设置项复用
    private void showNumberDialog(int titleRes, int value, int min, int max, IntSetter setter) {
        EditText input = numberInput(value, 0);
        new android.app.AlertDialog.Builder(this)
                .setTitle(titleRes)
                .setView(input)
                .setPositiveButton(R.string.display_custom_apply, (dialog, which) -> {
                    int parsed;
                    try {
                        parsed = Integer.parseInt(input.getText().toString().trim());
                    } catch (Throwable e) {
                        Toast.makeText(this, R.string.display_custom_invalid, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (parsed < min || parsed > max) {
                        Toast.makeText(this, R.string.display_custom_invalid, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    setter.set(parsed);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private interface IntSetter {
        void set(int value);
    }
}
