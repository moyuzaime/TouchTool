package top.bogey.touch_tool.bean.action;

import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;

/** 集合输出可能仍被输入、变量或上次调用引用。清空输出前仅替换该针脚的容器。 */
public final class CollectionOutput {
    private CollectionOutput() { }

    // 删除和替换卡直接交出原成员。下一次重置前也要隔离拼接时浅共享的标量。
    public static void detachMember(Pin pin) {
        if (pin.getValue() instanceof PinObject value && !(value instanceof PinList || value instanceof PinMap)) {
            pin.setValue(value.copy());
        } else {
            detach(pin);
        }
    }

    // 迭代中的空引用仍占一个位置，不能沿用上一个成员的值。
    public static PinObject empty(PinObject template) {
        if (template instanceof PinMap map) return new PinMap(map.getKeyType(), map.getValueType());
        if (template instanceof PinList list && list.getClass() == PinList.class)
            return new PinList(list.getType(), list.getSubType(), list.getValueType());
        return (PinObject) template.newCopy();
    }

    // 普通集合只继承类型模板。特殊列表沿用自身的复制规则，保留选项等附加配置。
    public static void detach(Pin pin) {
        if (pin.getValue() instanceof PinMap map) {
            pin.setValue(new PinMap(map.getKeyType(), map.getValueType()));
        } else if (pin.getValue() instanceof PinList list) {
            pin.setValue(list.getClass() == PinList.class
                    ? new PinList(list.getType(), list.getSubType(), list.getValueType()) : list.copy());
        }
    }
}
