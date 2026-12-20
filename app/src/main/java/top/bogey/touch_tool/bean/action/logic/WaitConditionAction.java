package top.bogey.touch_tool.bean.action.logic;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.FindExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.service.TaskRunnable;

public class WaitConditionAction extends FindExecuteAction {
    private final transient Pin conditionPin = new Pin(new PinBoolean(), R.string.pin_boolean_condition);

    public WaitConditionAction() {
        super(ActionType.WAIT_IF_LOGIC);
        timeoutPin.setHide(false);
        intervalPin.setHide(false);
        addPin(conditionPin);
    }

    public WaitConditionAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPin(conditionPin);
    }

    // 复制前核对真实针脚，特别是相邻的超时与间隔。重排、替换或动态布局留给原执行器。
    public boolean hasFixedWaitPins() {
        var pins = getPins();
        if (pins.size() != 6 || pins.get(0) != inPin || pins.get(1) != outPin || pins.get(2) != elsePin
                || pins.get(3) != timeoutPin || pins.get(4) != intervalPin || pins.get(5) != conditionPin)
            return false;
        for (Pin pin : pins)
            if (pin.isDynamic() || pin.isOut() != (pin == outPin || pin == elsePin)) return false;
        return inPin.isSameClass(PinExecute.class) && outPin.isSameClass(PinExecute.class)
                && elsePin.isSameClass(PinExecute.class) && timeoutPin.isSameClass(PinInteger.class)
                && intervalPin.isSameClass(PinInteger.class) && conditionPin.isSameClass(PinBoolean.class);
    }

    // 与 FindExecuteAction.execute 同序，保留睡眠后的最后一次取值。条件仍为假且已中断时不报正常退出。
    public Pin awaitCondition(TaskRunnable runnable) {
        PinNumber<?> timeout = getPinValue(runnable, timeoutPin);
        PinNumber<?> interval = getPinValue(runnable, intervalPin);
        long startTime = System.currentTimeMillis();
        while (!find(runnable)) {
            if (runnable.isCurrentInterrupt()) return null;
            if (timeout.intValue() < System.currentTimeMillis() - startTime) return elsePin;
            runnable.sleep(interval.intValue());
        }
        return outPin;
    }

    @Override
    public boolean find(TaskRunnable runnable) {
        PinBoolean condition = getPinValue(runnable, conditionPin);
        return condition.getValue();
    }
}
