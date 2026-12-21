package top.bogey.touch_tool.ui.setting;

import android.content.res.Configuration;
import android.graphics.Point;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.save.setting.SettingSave;
import top.bogey.touch_tool.ui.setting.widget.SettingWidgetSelect;
import top.bogey.touch_tool.ui.setting.widget.SettingWidgetSlider;
import top.bogey.touch_tool.ui.setting.widget.SettingWidgetSwitch;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.databinding.ViewSettingPlayViewBinding;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.play.PlayFloatView;
import top.bogey.touch_tool.utils.DisplayUtil;

public class SettingPlayView extends Fragment {
    private ViewSettingPlayViewBinding binding;
    private String testText;

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        getParentFragmentManager().beginTransaction().detach(this).commitAllowingStateLoss();
        getParentFragmentManager().beginTransaction().attach(this).commitAllowingStateLoss();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        MainActivity activity = (MainActivity) requireActivity();
        testText = getString(R.string.preference_setting_manual_play_size_test_text);

        binding = ViewSettingPlayViewBinding.inflate(inflater, container, false);
        binding.toolBar.setNavigationOnClickListener(v -> activity.getOnBackPressedDispatcher().onBackPressed());

        // 手动执行
        binding.manualPlaySelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                View view = group.findViewById(checkedId);
                int index = group.indexOfChild(view);
                SettingSaver.MANUAL_PLAY_VIEW_SHOW_TYPE.set(index);
            }
        });
        binding.manualPlaySelect.checkIndex(SettingSaver.MANUAL_PLAY_VIEW_SHOW_TYPE.get());

        // 暂停/停止
        binding.manualPlayPauseSelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                View view = group.findViewById(checkedId);
                int index = group.indexOfChild(view);
                SettingSaver.MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE.set(index);
            }
        });
        binding.manualPlayPauseSelect.checkIndex(SettingSaver.MANUAL_PLAY_VIEW_BUTTON_PAUSE_TYPE.get());

        // 跳转任务
        binding.manualPlayGotoTaskSwitch.setOnSwitchClickListener(v -> SettingSaver.MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP.set(binding.manualPlayGotoTaskSwitch.isChecked()));
        binding.manualPlayGotoTaskSwitch.setChecked(SettingSaver.MANUAL_PLAY_VIEW_BUTTON_LONG_PRESS_JUMP.get());

        // 隐藏悬浮窗
        binding.hideManualPlaySelect.setOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                View view = group.findViewById(checkedId);
                int index = group.indexOfChild(view);
                SettingSaver.MANUAL_PLAY_VIEW_HIDE_TYPE.set(index);
            }
        });
        binding.hideManualPlaySelect.checkIndex(SettingSaver.MANUAL_PLAY_VIEW_HIDE_TYPE.get());

        // 对截图录屏隐藏
        binding.hideManualPlaySelectWhenScreenShot.setOnSwitchClickListener(v -> SettingSaver.MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT.set(binding.hideManualPlaySelectWhenScreenShot.isChecked()));
        binding.hideManualPlaySelectWhenScreenShot.setChecked(SettingSaver.MANUAL_PLAY_VIEW_HIDE_WHEN_SCREENSHOT.get());

        // 执行时隐藏悬浮窗
        binding.manualPlayingHideSwitch.setOnSwitchClickListener(v -> SettingSaver.MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE.set(binding.manualPlayingHideSwitch.isChecked()));
        binding.manualPlayingHideSwitch.setChecked(SettingSaver.MANUAL_PLAY_VIEW_BUTTON_HIDE_WHEN_EXECUTE.get());

        // 未使用时淡化
        binding.notPlayHideSwitch.setOnSwitchClickListener(v -> SettingSaver.MANUAL_PLAY_VIEW_NOT_USED_FADE.set(binding.notPlayHideSwitch.isChecked()));
        binding.notPlayHideSwitch.setChecked(SettingSaver.MANUAL_PLAY_VIEW_NOT_USED_FADE.get());

        // 未使用时淡化透明度
        binding.notPlayHideAlpha.setValueFormat("%d%%");
        binding.notPlayHideAlpha.setSliderOnChangeListener((slider, value, fromUser) -> SettingSaver.MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL.set((int) value));
        binding.notPlayHideAlpha.setValue(SettingSaver.MANUAL_PLAY_VIEW_NOT_USED_FADE_LEVEL.get());

        var panel = binding.panelOptions;
        bindSwitch(panel.panelIdle, SettingSaver.MANUAL_PANEL_IDLE);
        bindSlider(panel.panelSeconds, SettingSaver.MANUAL_PANEL_SECONDS, "%d 秒");
        bindSwitch(panel.panelRun, SettingSaver.MANUAL_PANEL_RUN);
        bindSwitch(panel.panelResume, SettingSaver.MANUAL_PANEL_RESUME);
        bindSelect(panel.panelSwipe, SettingSaver.MANUAL_PANEL_SWIPE);
        bindSlider(panel.panelDistance, SettingSaver.MANUAL_PANEL_DISTANCE, "%d dp");
        bindSlider(panel.panelLength, SettingSaver.MANUAL_PANEL_LENGTH, "%d dp");
        bindSlider(panel.panelThickness, SettingSaver.MANUAL_PANEL_THICKNESS, "%d dp");
        bindSelect(panel.panelSide, SettingSaver.MANUAL_PANEL_SIDE);
        bindSwitch(panel.panelLock, SettingSaver.MANUAL_PANEL_LOCK);
        bindSwitch(panel.panelCustom, SettingSaver.MANUAL_PANEL_CUSTOM);
        bindSlider(panel.panelPortrait, SettingSaver.MANUAL_PANEL_PORTRAIT, "%d%%");
        bindSlider(panel.panelLandscape, SettingSaver.MANUAL_PANEL_LANDSCAPE, "%d%%");

        // 重置位置
        binding.manualPlayReset.setOnClickListener(v -> {
            SettingSaver.MANUAL_PLAY_VIEW_POS.set(new Point());
            SettingSaver.MANUAL_PANEL_SIDE.set(0);
            SettingSaver.MANUAL_PANEL_LOCK.set(false);
            SettingSaver.MANUAL_PANEL_CUSTOM.set(false);
            panel.panelSide.checkIndex(0);
            panel.panelLock.setChecked(false);
            panel.panelCustom.setChecked(false);
            SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.set(true);
            updatePanel();
            PlayFloatView.resetPosition();
            Toast.makeText(activity, R.string.preference_setting_manual_play_reset_tips, Toast.LENGTH_SHORT).show();
        });

        // 手动执行悬浮窗偏移
        binding.manualPlayPadding.setSliderOnChangeListener((slider, value, fromUser) -> {
            SettingSaver.MANUAL_PLAY_VIEW_PADDING.set((int) value);
            refreshExpandView();
            refreshCloseView();
        });
        binding.manualPlayPadding.setValue(SettingSaver.MANUAL_PLAY_VIEW_PADDING.get());

        // 手动执行悬浮窗展开宽度
        binding.manualPlaySize.setSliderOnChangeListener((slider, value, fromUser) -> {
            SettingSaver.MANUAL_PLAY_VIEW_BUTTON_WIDTH.set((int) value);
            refreshExpandView();
        });
        binding.manualPlaySize.setValue(SettingSaver.MANUAL_PLAY_VIEW_BUTTON_WIDTH.get());

        // 手动执行悬浮窗按钮高度
        binding.manualPlayHeight.setSliderOnChangeListener((slider, value, fromUser) -> {
            SettingSaver.MANUAL_PLAY_VIEW_BUTTON_HEIGHT.set((int) value);
            refreshExpandView();
        });
        binding.manualPlayHeight.setValue(SettingSaver.MANUAL_PLAY_VIEW_BUTTON_HEIGHT.get());

        // 手动执行悬浮窗独立按钮大小
        binding.manualPlaySingleSize.setSliderOnChangeListener((slider, value, fromUser) -> {
            SettingSaver.MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE.set((int) value);
            refreshSingleView();
        });
        binding.manualPlaySingleSize.setValue(SettingSaver.MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE.get());

        // 手动执行悬浮窗关闭宽度
        binding.manualPlayCloseSize.setSliderOnChangeListener((slider, value, fromUser) -> {
            SettingSaver.MANUAL_PLAY_VIEW_ZOOM_SIZE.set((int) value);
            refreshCloseView();
        });
        binding.manualPlayCloseSize.setValue(SettingSaver.MANUAL_PLAY_VIEW_ZOOM_SIZE.get());

        refreshExpandView();
        refreshSingleView();
        updatePanel();

        return binding.getRoot();
    }

    // 切换后同步相关选项和已显示的集合悬浮窗。
    private void updatePanel() {
        var panel = binding.panelOptions;
        panel.panelSeconds.setVisibility(SettingSaver.MANUAL_PANEL_IDLE.get() ? View.VISIBLE : View.GONE);
        panel.panelResume.setVisibility(SettingSaver.MANUAL_PANEL_RUN.get() ? View.VISIBLE : View.GONE);
        panel.panelDistance.setVisibility(SettingSaver.MANUAL_PANEL_SWIPE.get() != 0 ? View.VISIBLE : View.GONE);
        int position = SettingSaver.MANUAL_PANEL_CUSTOM.get() ? View.VISIBLE : View.GONE;
        panel.panelPortrait.setVisibility(position);
        panel.panelLandscape.setVisibility(position);
        refreshCloseView();
        PlayFloatView.refreshOptions();
    }

    // 初始化开关后再监听，避免初始化时写入配置。
    private void bindSwitch(SettingWidgetSwitch row, SettingSave<Boolean> key) {
        row.setChecked(key.get());
        row.setOnSwitchClickListener(v -> {
            key.set(row.isChecked());
            updatePanel();
        });
    }

    // 单选项按资源数组下标保存。
    private void bindSelect(SettingWidgetSelect row, SettingSave<Integer> key) {
        row.checkIndex(key.get());
        row.setOnButtonCheckedListener((group, id, checked) -> {
            if (checked) {
                key.set(group.indexOfChild(group.findViewById(id)));
                updatePanel();
            }
        });
    }

    // 滑动时同步更新预览。
    private void bindSlider(SettingWidgetSlider row, SettingSave<Integer> key, String format) {
        row.setValueFormat(format);
        row.setValue(key.get());
        row.setSliderOnChangeListener((slider, value, fromUser) -> {
            if (fromUser) {
                key.set((int) value);
                updatePanel();
            }
        });
    }

    private void refreshExpandView() {
        int padding = SettingSaver.MANUAL_PLAY_VIEW_PADDING.get();
        int width = SettingSaver.MANUAL_PLAY_VIEW_BUTTON_WIDTH.get();
        int height = SettingSaver.MANUAL_PLAY_VIEW_BUTTON_HEIGHT.get();

        int px = (int) DisplayUtil.dp2px(requireContext(), PlayFloatView.UNIT_DP_SIZE * padding);
        DisplayUtil.setViewMargin(binding.playButtonBox, px, 0, px, 0);
        String testText = this.testText.substring(0, Math.min(this.testText.length(), width));
        binding.playTitle.setText(testText);

        binding.circleProgress.setVisibility(width == height ? View.VISIBLE : View.GONE);
        binding.circleProgress.setIndeterminate(true);
        binding.lineProgress.setVisibility(width == height ? View.GONE : View.VISIBLE);
        binding.lineProgress.setIndeterminate(true);

        int sizePx = (int) DisplayUtil.dp2px(requireContext(), PlayFloatView.BUTTON_DP_SIZE + PlayFloatView.UNIT_GROW_DP_SIZE * (width - 1));
        int heightPx = (int) DisplayUtil.dp2px(requireContext(), PlayFloatView.BUTTON_DP_SIZE + PlayFloatView.UNIT_GROW_DP_SIZE * (height - 1));
        binding.circleProgress.setIndicatorSize(sizePx);
        DisplayUtil.setViewWidth(binding.lineProgress, sizePx);
        DisplayUtil.setViewWidth(binding.playButton, sizePx);
        DisplayUtil.setViewHeight(binding.playButton, heightPx);
    }

    private void refreshCloseView() {
        int size = SettingSaver.MANUAL_PLAY_VIEW_ZOOM_SIZE.get();
        int buttonDpSize = PlayFloatView.BUTTON_DP_SIZE * 2 / 3;
        int growDpSize = (PlayFloatView.BUTTON_DP_SIZE - buttonDpSize) / 2;
        int px = (int) DisplayUtil.dp2px(requireContext(), buttonDpSize + growDpSize * (size - 1));
        DisplayUtil.setViewWidth(binding.dragButton, px);
        PlayFloatView.styleHandle(binding.dragButton);
    }

    private void refreshSingleView() {
        int size = SettingSaver.MANUAL_PLAY_VIEW_SINGLE_BUTTON_SIZE.get();

        String testText = this.testText.substring(0, Math.min(this.testText.length(), size));
        binding.singleTitle.setText(testText);

        int px = (int) DisplayUtil.dp2px(requireContext(), PlayFloatView.BUTTON_DP_SIZE + PlayFloatView.UNIT_GROW_DP_SIZE * (size - 1));
        DisplayUtil.setViewWidth(binding.singleButtonCard, px);
        DisplayUtil.setViewHeight(binding.singleButtonCard, px);

        binding.singleProgress.setIndicatorSize(px);
        binding.singleProgress.setIndeterminate(true);
    }
}
