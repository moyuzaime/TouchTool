package top.bogey.touch_tool.bean.action.list;

import androidx.annotation.NonNull;

import com.google.gson.JsonObject;

import java.util.Collections;
import java.util.List;

import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.runtime.adapter.CollectionWrite;
import top.bogey.touch_tool.service.TaskRunnable;

public class ListReverseAction extends ListExecuteAction implements CollectionWrite {
    private final transient Pin listPin = new Pin(new PinList());

    public ListReverseAction() {
        super(ActionType.LIST_REVERSE);
        addPin(listPin);
    }

    public ListReverseAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPin(listPin);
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
        Collections.reverse(list);
    }

    @NonNull
    @Override
    public List<Pin> getDynamicTypePins() {
        return Collections.singletonList(listPin);
    }
}
