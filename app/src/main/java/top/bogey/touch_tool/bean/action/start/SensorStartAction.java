package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.sensor.FlipDetector;

/**
 * 传感器开始动作：摇一摇/翻转/接近/光线。类型码与 MonitorService 的 SENSOR_* 常量一致。
 * 翻转按「翻转方向」下拉过滤，方向掩码由 FlipDetector 随事件带出。
 */
public class SensorStartAction extends StartAction {
    private final transient Pin typePin = new NotLinkAblePin(new PinSingleSelect(R.array.sensor_type), R.string.sensor_start_action_type);
    // 仅「翻转」类型显示，其余类型隐藏但保留取值
    private final transient Pin directionPin = new FlipDirectionPin(new PinSingleSelect(R.array.sensor_flip_direction, 2), R.string.sensor_start_action_direction);
    private final transient Pin thresholdPin = new NotLinkAblePin(new PinFloat(), R.string.sensor_start_action_threshold, false, false, true);
    private final transient Pin valuePin = new Pin(new PinFloat(), R.string.sensor_start_action_value, true);

    public SensorStartAction() {
        super(ActionType.SENSOR_START);
        addPins(typePin, directionPin, thresholdPin, valuePin);
    }

    public SensorStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, directionPin, thresholdPin, valuePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        TaskInfoSummary.SensorInfo info = TaskInfoSummary.getInstance().getSensorInfo();
        if (info == null) return;

        valuePin.getValue(PinFloat.class).setValue(info.value());
        executeNext(runnable, executePin);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.SensorInfo info = TaskInfoSummary.getInstance().getSensorInfo();
        if (info == null) return false;

        int type = typePin.getValue(PinSingleSelect.class).getIndex();
        if (type != info.type()) return false;

        // 翻转按所选方向过滤；其它类型按阈值，0 用各类型默认（摇一摇 20 / 接近 1 / 光线 100）
        if (type == 1) return (info.direction() & getFlipDirectionMask()) != 0;

        float threshold = thresholdPin.getValue(PinFloat.class).getValue();
        return switch (type) {
            case 0 -> info.value() >= (threshold > 0 ? threshold : 20f);
            case 2 -> info.value() >= (threshold > 0 ? threshold : 1f);
            case 3 -> info.value() >= (threshold > 0 ? threshold : 100f);
            default -> false;
        };
    }

    // 翻转方向掩码：下拉索引（0 朝上→朝下、1 朝下→朝上、2 任意→朝下）与 FlipDetector 的方向位对应
    private int getFlipDirectionMask() {
        return switch (directionPin.getValue(PinSingleSelect.class).getIndex()) {
            case 0 -> FlipDetector.UP_TO_DOWN;
            case 1 -> FlipDetector.DOWN_TO_UP;
            default -> FlipDetector.ANY_TO_DOWN;
        };
    }

    private boolean isFlipType() {
        return typePin.getValue(PinSingleSelect.class).getIndex() == 1;
    }

    // 方向针脚只在翻转类型下显示：类型下拉变更会经 onPinChanged 重新展开针脚视图
    private static class FlipDirectionPin extends NotLinkAblePin {
        public FlipDirectionPin(PinBase value, int titleId) {
            super(value, titleId);
        }

        @Override
        public boolean showAble(Task context) {
            Action action = context == null ? null : context.getAction(getOwnerId());
            return !(action instanceof SensorStartAction sensor) || sensor.isFlipType();
        }
    }
}
