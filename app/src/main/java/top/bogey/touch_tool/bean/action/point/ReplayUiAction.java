package top.bogey.touch_tool.bean.action.point;

import android.graphics.Rect;
import android.view.Display;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.UiStep;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.gesture.GesturePacing;

/**
 * UI 序列回放节点：按录制序列（坐标 + 间隔）逐步点击；文本定位回放后续版本再做。
 */
public class ReplayUiAction extends ExecuteAction {
    private final transient Pin stepsPin = new NotLinkAblePin(new PinString(PinSubType.UI_RECORD), R.string.replay_ui_action_steps);

    public ReplayUiAction() {
        super(ActionType.REPLAY_UI);
        addPins(stepsPin);
    }

    public ReplayUiAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(stepsPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString stepsValue = stepsPin.getValue(PinString.class);
        List<UiStep> steps = UiStep.parse(stepsValue.getValue());

        if (steps.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.replay_ui_action_fail, "没有可回放的步骤"));
            executeNext(runnable, outPin);
            return;
        }
        // 逐步：先等待间隔，再点击该坐标（阻塞到手势完成）
        int displayId = runnable.requireDisplay();
        MainApplication application = MainApplication.getInstance();
        Rect source = DisplayUtil.getScreenArea(application);
        Rect target = DisplayUtil.getScreenArea(application, displayId);
        if (source.isEmpty() || target.isEmpty()) return;
        for (UiStep step : steps) {
            if (runnable.isCurrentInterrupt()) return;
            if (step.getDelay() > 0) runnable.sleep(step.getDelay());

            int x = step.getX();
            int y = step.getY();
            if (displayId != Display.DEFAULT_DISPLAY) {
                x = Math.round(x * (float) target.width() / source.width());
                y = Math.round(y * (float) target.height() / source.height());
            }
            GesturePacing.press(runnable, displayId, x, y, 50);
        }
        executeNext(runnable, outPin);
    }
}
