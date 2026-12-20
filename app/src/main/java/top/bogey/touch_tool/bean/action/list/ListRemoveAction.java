package top.bogey.touch_tool.bean.action.list;

import androidx.annotation.NonNull;

import com.google.gson.JsonObject;

import java.util.Arrays;
import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.CollectionOutput;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.runtime.adapter.CollectionWrite;
import top.bogey.touch_tool.service.TaskRunnable;

public class ListRemoveAction extends ListExecuteAction implements CollectionWrite {
    private final transient Pin listPin = new Pin(new PinList());
    private final transient Pin indexPin = new Pin(new PinInteger(-1), R.string.list_action_index);
    private final transient Pin resultPin = new Pin(new PinBoolean(), R.string.pin_boolean_result, true);
    private final transient Pin objectPin = new Pin(new PinObject(PinSubType.DYNAMIC), R.string.pin_object, true);

    public ListRemoveAction() {
        super(ActionType.LIST_REMOVE);
        addPins(listPin, indexPin, resultPin, objectPin);
    }

    public ListRemoveAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(listPin, indexPin, resultPin);
        reAddPin(objectPin, true);
    }
    // 上一次返回的集合仍归其持有者使用。
    @Override
    public void resetReturnValue(TaskRunnable runnable, Pin pin) {
        if (pin == inPin) CollectionOutput.detachMember(objectPin);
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
        PinList list = getPinValue(runnable, listPin);
        PinNumber<?> index = getPinValue(runnable, indexPin);
        int indexValue = index.intValue();
        if (indexValue == 0) indexValue = 1;
        int size = list.size();
        boolean removed = false;
        if (indexValue >= 1 && indexValue <= size) {
            objectPin.setValue(list.remove(indexValue - 1));
            removed = true;
        } else if (indexValue < 0 && indexValue >= -size) {
            objectPin.setValue(list.remove(size + indexValue));
            removed = true;
        }
        resultPin.getValue(PinBoolean.class).setValue(removed);
    }

    @NonNull
    @Override
    public List<Pin> getDynamicTypePins() {
        return Arrays.asList(listPin, objectPin);
    }

}
