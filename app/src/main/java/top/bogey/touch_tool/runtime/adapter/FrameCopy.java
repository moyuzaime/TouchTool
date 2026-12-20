package top.bogey.touch_tool.runtime.adapter;

import com.google.gson.JsonObject;

import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.base.FrameIdentity;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.GsonUtil;

/** 固定小图的隔离试验。树复制与标量恢复均保持每次运行的针脚、连线和日志对象独立。 */
final class FrameCopy {
    private static final AtomicLong COPIES = new AtomicLong();

    private FrameCopy() { }

    static long completed() { return COPIES.get(); }

    // 先检查整图。入口会写入应用信息，条件和延时也会被日志、调试器按原 ID 读取。
    private static boolean eligible(Task source) {
        if (source.getClass() != Task.class || source.getParent() != null || !source.getTasks().isEmpty()
                || !source.getVariables().isEmpty() || source.getActions().size() > 16
                || missing(source.getId()) || missing(source.getUid())) return false;
        int starts = 0, conditions = 0;
        for (Action action : source.getActions()) {
            if (!supported(action) || source.getAction(action.getId()) != action) return false;
            if (action instanceof ManualStartAction) starts++;
            if (action instanceof IfConditionAction) conditions++;
        }
        return starts == 1 && conditions > 0;
    }

    // 上一轮树复制对照保留原行为。
    static Task tryCopy(Task source) {
        if (!eligible(source)) return null;
        Task result = source.newExecutionShell();
        for (Action action : source.getActions()) {
            // 不直接 sync 原针脚。先序列化为单张卡的临时树，再用原构造器恢复独立值对象和 links。
            JsonObject data = GsonUtil.gson.toJsonTree(action).getAsJsonObject();
            Action target;
            if (action.getClass() == ManualStartAction.class) target = new ManualStartAction(data);
            else if (action.getClass() == IfConditionAction.class) target = new IfConditionAction(data);
            else if (action.getClass() == DelayAction.class) target = new DelayAction(data);
            else return null;
            if (!sameSlots(action, target)) return null;
            result.addAction(target);
        }
        COPIES.incrementAndGet();
        return result;
    }

    // 只有固定条件和延时的针脚是纯标量。手动入口含应用列表、坐标和可变配置，逐次走原构造器。
    static Task fixed(Task source) {
        if (!eligible(source)) return null;
        Task result = source.newExecutionShell();
        for (Action action : source.getActions()) {
            if (action.getClass() == ManualStartAction.class) {
                ManualStartAction start = new ManualStartAction(GsonUtil.gson.toJsonTree(action).getAsJsonObject());
                if (!sameSlots(action, start)) return null;
                result.addAction(start);
                continue;
            }
            // 动作构造时即被针脚监听器集合持有，必须先指定稳定的 ID 再挂接针脚。
            JsonObject identity = new JsonObject();
            identity.addProperty("id", action.getId());
            identity.addProperty("uid", action.getUid());
            identity.addProperty("type", action.getType().name());
            Action target;
            if (action.getClass() == IfConditionAction.class) target = new IfConditionAction(identity);
            else if (action.getClass() == DelayAction.class) target = new DelayAction(identity);
            else return null;
            if (!restore(action, target)) return null;
            result.addAction(target);
        }
        return result;
    }

    // 只恢复精确的构造器槽位和原始字段。新针脚自身拥有空 links 和监听器，不复用任何可变集合。
    private static boolean restore(Action action, Action target) {
        if (action.getExpandType() == null || action.getPos() == null
                || action.getPins().size() != target.getPins().size()) return false;
        FrameIdentity.restoreText(action, target);
        target.setLocked(action.isLocked());
        target.setExpandType(action.getExpandType());
        target.setPos(action.getPos().x, action.getPos().y);
        for (int i = 0; i < action.getPins().size(); i++) {
            Pin from = action.getPins().get(i);
            Pin to = target.getPins().get(i);
            if (from.getClass() != Pin.class || from.getTitleId() != to.getTitleId()
                    || from.isOut() != to.isOut() || from.getPinClass() != to.getPinClass()
                    || !(from.getValue() instanceof PinExecute || from.getValue() instanceof PinBoolean
                    || from.getValue() instanceof PinValueArea)) return false;
            FrameIdentity.restoreText(from, to);
            to.setId(from.getId());
            to.setUid(from.getUid());
            to.setOwnerId(target.getId());
            to.setHide(from.isHide());
            to.getValue().sync(from.getValue());
            for (var link : from.getLinks().entrySet()) to.getLinks().put(link.getKey(), link.getValue());
        }
        return true;
    }

    // 与本次已恢复的动作比较，无需为每次启动另造入口模板。相同类型的配置针脚也按原槽位核对。
    private static boolean sameSlots(Action source, Action restored) {
        if (source.getPins().size() != restored.getPins().size()) return false;
        for (int i = 0; i < source.getPins().size(); i++) {
            Pin pin = source.getPins().get(i);
            Pin copy = restored.getPins().get(i);
            if (pin.getClass() != copy.getClass() || pin.getPinClass() != copy.getPinClass()
                    || pin.getTitleId() != copy.getTitleId() || !pin.getUid().equals(copy.getUid())
                    || !pin.getId().equals(copy.getId()) || !pin.getOwnerId().equals(copy.getOwnerId())) return false;
        }
        return true;
    }

    private static boolean missing(String id) { return id == null || id.isEmpty(); }

    // 严格验证固定槽位。只凭数量和类型无法区分同为执行输出的真、假出口。
    private static boolean supported(Action action) {
        if (missing(action.getId()) || missing(action.getUid())) return false;
        var pins = action.getPins();
        int count = pins.size();
        boolean manual = action.getClass() == ManualStartAction.class;
        boolean condition = action.getClass() == IfConditionAction.class;
        if (manual) {
            if (action.getType() != ActionType.MANUAL_START || count != 13
                    || ((ManualStartAction) action).getExecutePin() != pins.get(4)) return false;
        } else {
            if (condition) {
                if (action.getType() != ActionType.IF_LOGIC || count != 4
                        || pins.get(2).getPinClass() != PinBoolean.class) return false;
            } else {
                if (action.getClass() != DelayAction.class || action.getType() != ActionType.DELAY
                        || count != 3 || ((DelayAction) action).getDelay() != pins.get(2)
                        || pins.get(2).getPinClass() != PinValueArea.class) return false;
                // 直接读取原始端点，不能为判断试验资格而原地排序或截断旧任务的范围。
                long bounds = pins.get(2).getValue(PinValueArea.class).packedEndpoints();
                if ((int) bounds < 0 || (int) bounds != (int) (bounds >>> 32)) return false;
            }
            ExecuteAction execute = (ExecuteAction) action;
            if (execute.getInPin() != pins.get(0) || execute.getOutPin() != pins.get(1)) return false;
        }
        for (int i = 0; i < count; i++) {
            Pin pin = pins.get(i);
            boolean vertical = manual ? i == 4 : i != 2;
            boolean out = manual ? i == 4 || i == 12 : i == 1 || i == 3;
            if (missing(pin.getId()) || missing(pin.getUid()) || !action.getId().equals(pin.getOwnerId())
                    || pin.isDynamic() || pin.isOut() != out || pin.getValue() == null
                    || pin.isVertical() != vertical || (vertical && pin.getPinClass() != PinExecute.class)
                    || (!vertical && pin.isLinked()) || (out && pin.getLinks().size() > 1)) return false;
            // 固定动作最多十三针。小范围线性核对，避免每次为每张卡额外分配两个集合。
            for (int j = 0; j < i; j++) {
                Pin other = pins.get(j);
                if (pin.getId().equals(other.getId()) || pin.getUid().equals(other.getUid())) return false;
            }
        }
        return true;
    }
}
