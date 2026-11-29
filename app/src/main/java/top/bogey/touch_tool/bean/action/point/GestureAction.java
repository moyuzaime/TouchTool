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
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            service.runGesture(path.getStrokesList(time.getValue(), offsetX, offsetY), result -> {
                pause.set(false);
                runnable.resume();
            });
        } else {
            service.runGesture(path.getStrokes(time.getValue(), offsetX, offsetY), result -> {
                pause.set(false);
                runnable.resume();
            });
        }

        // 轨迹显示受针脚控制：开启时强制显示，关闭时不显示
        if (trace.getValue()) {
            List<PinTouchPath.PathPart> pathParts = path.getPathParts(EAnchor.TOP_LEFT);
            pathParts.forEach(pathPart -> pathPart.offset(offsetX, offsetY));
            TouchPathFloatView.showGesture(pathParts, time.getValue(), true);
        }
        if (pause.get()) runnable.await();
        executeNext(runnable, outPin);
    }

    public Pin getPathPin() {
        return pathPin;
    }
}
