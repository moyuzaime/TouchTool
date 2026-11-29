package top.bogey.touch_tool.ui.custom.float_view;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.other.UiStep;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatInterface;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

/**
 * UI 序列录制捕获层：全屏透明，每次按下记录一步（坐标 + 与上一步的间隔）；
 * 右上角「停止」按钮结束录制并回调步骤列表（按钮自身的触摸不会被记录）。
 */
@SuppressLint("ViewConstructor")
public class UiClickCaptureView extends FrameLayout implements FloatInterface {
    private final static String TAG = UiClickCaptureView.class.getName();

    private final List<UiStep> steps = new ArrayList<>();
    private final ResultCallback<List<UiStep>> callback;
    private long lastTime;

    public UiClickCaptureView(@NonNull Context context, ResultCallback<List<UiStep>> callback) {
        super(context);
        this.callback = callback;
        setBackgroundColor(Color.TRANSPARENT);
        lastTime = System.currentTimeMillis();

        MaterialButton stopButton = new MaterialButton(context);
        stopButton.setText(R.string.replay_ui_record_stop);
        int margin = (int) DisplayUtil.dp2px(context, 24);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        params.topMargin = margin;
        params.rightMargin = margin;
        addView(stopButton, params);
        stopButton.setOnClickListener(v -> finish());
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            long now = System.currentTimeMillis();
            steps.add(new UiStep((int) event.getRawX(), (int) event.getRawY(), (int) (now - lastTime)));
            lastTime = now;
            return true;
        }
        return super.onTouchEvent(event);
    }

    private void finish() {
        if (callback != null) callback.onResult(new ArrayList<>(steps));
        dismiss();
    }

    @Override
    public void show() {
        FloatWindow.with(MainApplication.getInstance().getService())
                .setLayout(this)
                .setTag(TAG)
                .setDragAble(false)
                .setSpecial(true)
                .show();
    }

    @Override
    public void dismiss() {
        FloatWindow.dismiss(TAG);
    }
}
