package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.other.UiStep;
import top.bogey.touch_tool.databinding.FloatUiRecordBinding;
import top.bogey.touch_tool.ui.blueprint.picker.FloatBaseCallback;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

/**
 * UI 序列录制面板：开始（隐藏面板、开全屏捕获层）→ 捕获层停止回调步骤 → 面板复显；完成回传 JSON 序列。
 */
@SuppressLint("ViewConstructor")
public class UiRecordFloatView extends android.widget.FrameLayout implements FloatInterface {
    private final FloatUiRecordBinding binding;
    private final ResultCallback<String> callback;

    private List<UiStep> steps = new ArrayList<>();

    public UiRecordFloatView(@NonNull Context context, ResultCallback<String> callback) {
        super(context);
        this.callback = callback;
        binding = FloatUiRecordBinding.inflate(LayoutInflater.from(context), this, true);
        binding.countText.setText("0");

        binding.startButton.setOnClickListener(v -> startCapture());
        binding.finishButton.setOnClickListener(v -> {
            if (callback != null) callback.onResult(UiStep.serialize(steps));
            dismiss();
        });
        binding.cancelButton.setOnClickListener(v -> dismiss());
    }

    private void startCapture() {
        // 隐藏面板，显示全屏捕获层
        FloatWindow.hide(UiRecordFloatView.class.getName());
        new UiClickCaptureView(getContext(), result -> {
            steps = result == null ? new ArrayList<>() : result;
            binding.countText.setText(String.valueOf(steps.size()));
            FloatWindow.show(UiRecordFloatView.class.getName());
        }).show();
    }

    @Override
    public void show() {
        FloatWindow.with(MainApplication.getInstance().getService())
                .setLayout(this)
                .setTag(UiRecordFloatView.class.getName())
                .setCallback(new FloatBaseCallback())
                .setSpecial(true)
                .show();
    }

    @Override
    public void dismiss() {
        FloatWindow.dismiss(UiRecordFloatView.class.getName());
    }
}
