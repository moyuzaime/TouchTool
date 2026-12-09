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
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.gesture.GesturePacing;

public class GestureAction extends ExecuteAction {
    private final transient Pin pathPin = new Pin(new PinTouchPath(), R.string.gesture_action_path);
    private final transient Pin timePin = new Pin(new PinFloat(1), R.string.gesture_action_time, false, false, true);
    private final transient Pin offsetPin = new Pin(new PinInteger(), R.string.gesture_action_offset, false, false, true);
    private final transient Pin tracePin = new Pin(new PinBoolean(true), R.string.gesture_action_trace, false, false, true);

    public GestureAction() {
        super(ActionType.GESTURE);
        addPins(pathPin, timePin, offsetPin, tracePin);
    }

    public GestureAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(pathPin, timePin, offsetPin, tracePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinTouchPath path = getPinValue(runnable, pathPin);
        PinFloat time = getPinValue(runnable, timePin);
        PinInteger offset = getPinValue(runnable, offsetPin);
        PinBoolean trace = getPinValue(runnable, tracePin);

        int offsetValue = offset.getValue();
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
            service.runGesture(displayId, path.getStrokesList(pacedParts, time.getValue(), offsetX, offsetY), result -> {
                gestureOk.set(result);
                pause.set(false);
                runnable.resume();
            });
        } else {
            service.runGesture(displayId, path.getStrokes(pacedParts, time.getValue(), offsetX, offsetY), result -> {
                gestureOk.set(result);
                pause.set(false);
                runnable.resume();
            });
        }

        // 轨迹显示受针脚控制：开启时强制显示，关闭时不显示
        if (trace.getValue()) {
            pacedParts.forEach(pathPart -> pathPart.offset(offsetX, offsetY));
            TouchPathFloatView.showGesture(pacedParts, time.getValue(), true);
        }
        if (pause.get()) runnable.await();
        // 无障碍手势失败：虚拟屏上用特权通道按轨迹逐点补一次
        if (!gestureOk.get() && displayId != android.view.Display.DEFAULT_DISPLAY) {
            runnable.injectDisplayStrokeFromPath(pacedParts, time.getValue(), 0, 0);
        }
        executeNext(runnable, outPin);
    }

    public Pin getPathPin() {
        return pathPin;
    }
}
