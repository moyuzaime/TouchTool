package top.bogey.touch_tool.ui.blueprint.undo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.utils.GsonUtil;

// 只保留本次修改的值，针脚本身与连线始终复用。
public final class PinValuesCommand implements UndoCommand {
    private record Change(Action owner, Pin pin, PinBase before, PinBase after) {}

    private final Task task;
    private final List<Change> changes = new ArrayList<>();

    // 列表图片和下游识别参数可能属于不同卡片，任一针脚失效就丢弃整次修改。
    public PinValuesCommand(Task task, Map<Pin, PinBase> values) {
        this.task = task;
        for (var entry : values.entrySet()) {
            Pin pin = entry.getKey();
            Action owner = task.getAction(pin.getOwnerId());
            if (owner == null || owner.isLocked() || owner.getPinById(pin.getId()) != pin) {
                changes.clear();
                return;
            }
            PinBase value = entry.getValue();
            PinBase current = pin.getValue();
            // 图片由调用方按位图引用筛选，避免在主线程为比较而压缩整张图。
            if (current == value || (!(current instanceof PinImage)
                    && GsonUtil.toJson(current).equals(GsonUtil.toJson(value)))) continue;
            changes.add(new Change(owner, pin, current.copy(), value.copy()));
        }
    }

    public boolean isEmpty() { return changes.isEmpty(); }

    @Override public void undo() { apply(false); }
    @Override public void redo() { apply(true); }
    @Override public String getLabel() { return "修改卡片参数"; }

    // 先装入整组值，再通知视图，确保条件针脚始终按最终配置判断显隐。
    private void apply(boolean forward) {
        for (Change change : changes) {
            if (task.getAction(change.owner.getId()) != change.owner
                    || change.owner.getPinById(change.pin.getId()) != change.pin) return;
        }
        for (Change change : changes) {
            change.pin.setValue((forward ? change.after : change.before).copy());
        }
        for (Change change : changes) {
            change.pin.setValue(task, change.pin.getValue());
        }
    }
}
