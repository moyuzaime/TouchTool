package top.bogey.touch_tool.bean.action.map;

import androidx.annotation.NonNull;

import com.google.gson.JsonObject;

import java.util.Collections;
import java.util.List;

import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.runtime.adapter.CollectionWrite;
import top.bogey.touch_tool.service.TaskRunnable;

public class MapClearAction extends MapExecuteAction implements CollectionWrite {
    private final transient Pin mapPin = new Pin(new PinMap());

    public MapClearAction() {
        super(ActionType.MAP_CLEAR);
        addPin(mapPin);
    }

    public MapClearAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPin(mapPin);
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
        map.clear();
    }

    @NonNull
    @Override
    public List<Pin> getDynamicTypePins() {
        return Collections.singletonList(mapPin);
    }

}
