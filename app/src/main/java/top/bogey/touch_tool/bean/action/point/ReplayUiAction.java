package top.bogey.touch_tool.bean.action.point;

import com.google.gson.JsonObject;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.UiStep;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;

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
        MainAccessibilityService service = MainApplication.getInstance().getService();

        if (steps.isEmpty()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.replay_ui_action_fail, "没有可回放的步骤"));
            executeNext(runnable, outPin);
            return;
        }
        if (service == null) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.replay_ui_action_fail, "无障碍服务不可用"));
            executeNext(runnable, outPin);
            return;
        }

        // 逐步：先等待间隔，再点击该坐标（阻塞到手势完成）
        int displayId = runnable.requireDisplay();
        for (UiStep step : steps) {
            if (runnable.isCurrentInterrupt()) return;
            if (step.getDelay() > 0) runnable.sleep(step.getDelay());

            AtomicBoolean pause = new AtomicBoolean(true);
            service.runGesture(displayId, step.getX(), step.getY(), 50, result -> {
                pause.set(false);
                runnable.resume();
            });
            if (pause.get()) runnable.await();
        }
        executeNext(runnable, outPin);
    }
}
