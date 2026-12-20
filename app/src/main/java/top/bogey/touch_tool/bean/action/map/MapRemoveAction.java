package top.bogey.touch_tool.bean.action.map;

import androidx.annotation.NonNull;

import com.google.gson.JsonObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.CollectionOutput;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.runtime.adapter.CollectionWrite;
import top.bogey.touch_tool.service.TaskRunnable;

public class MapRemoveAction extends MapExecuteAction implements CollectionWrite {
    private final transient Pin mapPin = new Pin(new PinMap());
    private final transient Pin keyPin = new Pin(new PinObject(PinSubType.DYNAMIC), R.string.map_action_key);
    private final transient Pin lastPin = new Pin(new PinObject(PinSubType.DYNAMIC), R.string.map_remove_action_pre_value, true);

    public MapRemoveAction() {
        super(ActionType.MAP_REMOVE);
        addPins(mapPin, keyPin, lastPin);
    }

    public MapRemoveAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPin(mapPin);
        reAddPin(keyPin, true);
        reAddPin(lastPin, true);
    }

    // 上一次返回的集合仍归其持有者使用。
    @Override
    public void resetReturnValue(TaskRunnable runnable, Pin pin) {
        if (pin == inPin) CollectionOutput.detachMember(lastPin);
        super.resetReturnValue(runnable, pin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        performWrite(runnable);
        executeNext(runnable, outPin);
    }

    // 仅完成本卡的取值与写入，保留集合和成员原有的引用关系。
    @Override
    public void performWrite(TaskRunnable runnable) {
        PinMap map = getPinValue(runnable, mapPin);
        PinObject key = getPinValue(runnable, keyPin);
        lastPin.setValue(map.remove(key));
    }

    @NonNull
    @Override
    public List<Pin> getDynamicTypePins() {
        return Arrays.asList(mapPin, keyPin, lastPin);
    }

    @NonNull
    @Override
    public List<Pin> getDynamicKeyTypePins() {
        return Collections.singletonList(keyPin);
    }

    @NonNull
    @Override
    public List<Pin> getDynamicValueTypePins() {
        return Collections.singletonList(lastPin);
    }
}
