package top.bogey.touch_tool.bean.pin.pin_objects.pin_list;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;

// 组合条件的「条件列表」：每个元素是一个 PinMap（key=类型内部名，value=参数）
public class PinNodeFilterList extends PinList {
    public PinNodeFilterList() {
        super(new PinMap(new PinString(), new PinString()));
    }

    public PinNodeFilterList(JsonObject jsonObject) {
        super(jsonObject);
    }
}
