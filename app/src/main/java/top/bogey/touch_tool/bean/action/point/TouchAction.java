package top.bogey.touch_tool.bean.action.point;

import android.os.Build;

import com.google.gson.JsonObject;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.gesture.GesturePacing;

public class TouchAction extends ExecuteAction {
    private final transient Pin touchPin = new Pin(new PinTouchPath(), R.string.pin_touch);
    private final transient Pin timePin = new Pin(new PinFloat(1), R.string.touch_action_time, false, false, true);
    private final transient Pin offsetPin = new Pin(new PinInteger(), R.string.touch_action_offset);

    public TouchAction() {
        super(ActionType.TOUCH);
        addPins(touchPin, timePin, offsetPin);
    }

    public TouchAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(touchPin, timePin, offsetPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinTouchPath path = getPinValue(runnable, touchPin);
        PinNumber<?> time = getPinValue(runnable, timePin);
        PinNumber<?> offset = getPinValue(runnable, offsetPin);

        int offsetValue = offset.intValue();
        int offsetX = (int) (Math.random() * offsetValue * 2 - offsetValue);
        int offsetY = (int) (Math.random() * offsetValue * 2 - offsetValue);

        AtomicBoolean pause = new AtomicBoolean(true);
        AtomicBoolean gestureOk = new AtomicBoolean(true);
        MainAccessibilityService service = MainApplication.getInstance().getService();
        // 按任务路由取屏：虚拟屏模式下把轨迹下发到副屏
        int displayId = runnable.requireDisplay();
        GesturePacing.beforeGesture(runnable);
        java.util.List<PinTouchPath.PathPart> pacedParts = GesturePacing.pacePath(path.getPathParts(EAnchor.TOP_LEFT));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            service.runGesture(displayId, path.getStrokesList(pacedParts, time.floatValue(), offsetX, offsetY), result -> {
                gestureOk.set(result);
                pause.set(false);
                runnable.resume();
            });
        } else {
            service.runGesture(displayId, path.getStrokes(pacedParts, time.floatValue(), offsetX, offsetY), result -> {
                gestureOk.set(result);
                pause.set(false);
                runnable.resume();
            });
        }

        pacedParts.forEach(pathPart -> pathPart.offset(offsetX, offsetY));
        TouchPathFloatView.showGesture(pacedParts, time.floatValue());
        if (pause.get()) runnable.await();
        // 无障碍手势失败：虚拟屏上用特权通道按轨迹逐点补一次
        if (!gestureOk.get() && displayId != android.view.Display.DEFAULT_DISPLAY) {
            runnable.injectDisplayStrokeFromPath(pacedParts, time.floatValue(), 0, 0);
        }
        executeNext(runnable, outPin);
    }

    public Pin getTouchPin() {
        return touchPin;
    }
}
