package top.bogey.touch_tool.runtime.adapter;

import com.google.gson.JsonObject;

import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.GsonUtil;

/** 固定小图的隔离试验。仅跳过 JSON 文本往返，保持每次运行的针脚、连线和日志对象独立。 */
final class FrameCopy {
    private static final AtomicLong COPIES = new AtomicLong();

    private FrameCopy() { }

    static long completed() { return COPIES.get(); }

    // 先检查整图。入口会写入应用信息，条件和延时也会被日志、调试器按原 ID 读取。
    static Task tryCopy(Task source) {
        if (source.getParent() != null || !source.getTasks().isEmpty() || !source.getVariables().isEmpty()
                || source.getActions().size() > 16) return null;
        int starts = 0, conditions = 0;
        for (Action action : source.getActions()) {
            if (!supported(action)) return null;
            if (action instanceof ManualStartAction) starts++;
            if (action instanceof IfConditionAction) conditions++;
        }
        if (starts != 1 || conditions == 0) return null;
        Task result = source.newExecutionShell();
        for (Action action : source.getActions()) {
            // 不直接 sync 原针脚。先序列化为单张卡的临时树，再用原构造器恢复独立值对象和 links。
            JsonObject data = GsonUtil.gson.toJsonTree(action).getAsJsonObject();
            if (action.getClass() == ManualStartAction.class) result.addAction(new ManualStartAction(data));
            else if (action.getClass() == IfConditionAction.class) result.addAction(new IfConditionAction(data));
            else if (action.getClass() == DelayAction.class) result.addAction(new DelayAction(data));
            else return null;
        }
        COPIES.incrementAndGet();
        return result;
    }

    // 排除动态输入、范围延时和非标准卡片。读取原始端点，避免排序改写存档。
    private static boolean supported(Action action) {
        for (Pin pin : action.getPins()) if (!pin.isVertical() && pin.isLinked()) return false;
        int count = action.getPins().size();
        if (action.getClass() == ManualStartAction.class)
            return action.getType() == ActionType.MANUAL_START && count == 13;
        if (action.getClass() == IfConditionAction.class)
            return action.getType() == ActionType.IF_LOGIC && count == 4
                    && action.getPins().get(2).getValue() instanceof PinBoolean value && value.getClass() == PinBoolean.class;
        if (action.getClass() != DelayAction.class || action.getType() != ActionType.DELAY || count != 3
                || !(action.getPins().get(2).getValue() instanceof PinValueArea delay)
                || delay.getClass() != PinValueArea.class) return false;
        long bounds = delay.packedEndpoints();
        return (int) bounds == (int) (bounds >>> 32);
    }
}
