package top.bogey.touch_tool.bean.action.start;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;

/**
 * 传感器开始动作：摇一摇/翻转/接近/光线。类型码与 MonitorService 的 SENSOR_* 常量一致。
 */
public class SensorStartAction extends StartAction {
    private final transient Pin typePin = new NotLinkAblePin(new PinSingleSelect(R.array.sensor_type), R.string.sensor_start_action_type);
    private final transient Pin thresholdPin = new NotLinkAblePin(new PinFloat(), R.string.sensor_start_action_threshold, false, false, true);
    private final transient Pin valuePin = new Pin(new PinFloat(), R.string.sensor_start_action_value, true);

    public SensorStartAction() {
        super(ActionType.SENSOR_START);
        addPins(typePin, thresholdPin, valuePin);
    }

    public SensorStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, thresholdPin, valuePin);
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

        // 阈值：0 用各类型默认（摇一摇 20 / 翻转不校验 / 接近 1 / 光线 100）
        float threshold = thresholdPin.getValue(PinFloat.class).getValue();
        return switch (type) {
            case 0 -> info.value() >= (threshold > 0 ? threshold : 20f);
            case 1 -> true;
            case 2 -> info.value() >= (threshold > 0 ? threshold : 1f);
            case 3 -> info.value() >= (threshold > 0 ? threshold : 100f);
            default -> false;
        };
    }
}
