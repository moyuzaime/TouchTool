package top.bogey.touch_tool.ui.blueprint.undo;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;

// 加卡：记录加入后的原对象；撤销按单入口移除，重做复用 addCard（含唯一卡/同步检查）
public class AddCardsCommand implements UndoCommand {
    private final CardLayoutView layout;
    private final Task task;
    private final List<Action> actions;

    public AddCardsCommand(CardLayoutView layout, Task task, List<Action> actions) {
        this.layout = layout;
        this.task = task;
        this.actions = new ArrayList<>(actions);
    }

    @Override
    public void undo() {
        if (layout.getTask() != task) return;
        for (int i = actions.size() - 1; i >= 0; i--) {
            layout.removeActionForUndo(actions.get(i));
        }
    }

    @Override
    public void redo() {
        if (layout.getTask() != task) return;
        for (Action action : actions) {
            if (task.getAction(action.getId()) != null) continue;
            // 加回原对象而不是走 addCard 的同步副本替换，否则后续连线命令会引用不到
            layout.redoAddAction(action);
        }
    }

    @Override
    public String getLabel() {
        return "添加卡片";
    }
}
