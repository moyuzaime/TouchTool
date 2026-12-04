package top.bogey.touch_tool.ui.blueprint.canvas;

import android.graphics.Point;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.task.Task;

/**
 * 画布的撤销/重做：命令只存「原对象引用 + 小快照」（位置、值拷贝、连线方向、展开/锁定标记），
 * 不做整任务序列化；栈上限 50，执行期间抑制重复记录。
 */
public final class CanvasUndoManager {
    public interface Command {
        String label();

        void undo();

        void redo();
    }

    private static final int LIMIT = 50;

    private final Deque<Command> undoStack = new ArrayDeque<>();
    private final Deque<Command> redoStack = new ArrayDeque<>();
    private final Runnable onChanged;
    private boolean applying;

    public CanvasUndoManager(Runnable onChanged) {
        this.onChanged = onChanged;
    }

    public void record(Command command) {
        if (command == null || applying) return;
        undoStack.push(command);
        while (undoStack.size() > LIMIT) undoStack.removeLast();
        redoStack.clear();
        notifyChanged();
    }

    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    public String undoLabel() {
        return undoStack.isEmpty() ? "" : undoStack.peek().label();
    }

    public String redoLabel() {
        return redoStack.isEmpty() ? "" : redoStack.peek().label();
    }

    public boolean undo() {
        if (undoStack.isEmpty()) return false;
        Command command = undoStack.pop();
        applying = true;
        try {
            command.undo();
        } finally {
            applying = false;
        }
        redoStack.push(command);
        notifyChanged();
        return true;
    }

    public boolean redo() {
        if (redoStack.isEmpty()) return false;
        Command command = redoStack.pop();
        applying = true;
        try {
            command.redo();
        } finally {
            applying = false;
        }
        undoStack.push(command);
        notifyChanged();
        return true;
    }

    public void clear() {
        undoStack.clear();
        redoStack.clear();
        notifyChanged();
    }

    public boolean isApplying() {
        return applying;
    }

    private void notifyChanged() {
        if (onChanged != null) onChanged.run();
    }

    // ===== 具体命令 =====

    // 卡片移动：只存 id → 网格坐标
    public static final class MoveCommand implements Command {
        private final Task task;
        private final Map<String, Point> before;
        private final Map<String, Point> after;
        private final Runnable refresh;

        public MoveCommand(Task task, Map<String, Point> before, Map<String, Point> after, Runnable refresh) {
            this.task = task;
            this.before = before;
            this.after = after;
            this.refresh = refresh;
        }

        @Override
        public String label() {
            return "移动卡片";
        }

        @Override
        public void undo() {
            apply(before);
        }

        @Override
        public void redo() {
            apply(after);
        }

        private void apply(Map<String, Point> positions) {
            for (Map.Entry<String, Point> entry : positions.entrySet()) {
                Action action = task.getAction(entry.getKey());
                if (action == null) continue;
                Point point = entry.getValue();
                action.setPos(point.x, point.y);
            }
            task.save();
            refresh.run();
        }
    }

    // 针脚值：存值对象的本类拷贝，sync 回原值对象
    public static final class ValueCommand implements Command {
        private final Task task;
        private final Pin pin;
        private final PinBase before;
        private final PinBase after;
        private final Runnable refresh;

        public ValueCommand(Task task, Pin pin, PinBase before, PinBase after, Runnable refresh) {
            this.task = task;
            this.pin = pin;
            this.before = before;
            this.after = after;
            this.refresh = refresh;
        }

        @Override
        public String label() {
            return "修改针脚值";
        }

        @Override
        public void undo() {
            apply(before);
        }

        @Override
        public void redo() {
            apply(after);
        }

        private void apply(PinBase value) {
            if (pin.getValue() == null || value == null) return;
            pin.getValue().sync(value);
            pin.notifyValueUpdated(task);
            task.save();
            refresh.run();
        }
    }

    // 连线：只记方向，恢复时走 mutualAddLink / mutualRemoveLink
    public static final class LinkCommand implements Command {
        private final Task task;
        private final Pin source;
        private final Pin target;
        private final boolean linked;
        private final Runnable refresh;

        public LinkCommand(Task task, Pin source, Pin target, boolean linked, Runnable refresh) {
            this.task = task;
            this.source = source;
            this.target = target;
            this.linked = linked;
            this.refresh = refresh;
        }

        @Override
        public String label() {
            return linked ? "连线" : "断开连线";
        }

        @Override
        public void undo() {
            apply(!linked);
        }

        @Override
        public void redo() {
            apply(linked);
        }

        private void apply(boolean add) {
            if (add) target.mutualAddLink(task, source);
            else target.mutualRemoveLink(task, source);
            task.save();
            refresh.run();
        }
    }

    // 增删卡片：保留原 Action 对象，撤销时加回同一实例（不动 id）
    public static final class ActionCommand implements Command {
        private final Task task;
        private final Action action;
        private final boolean added;
        private final Runnable refresh;

        public ActionCommand(Task task, Action action, boolean added, Runnable refresh) {
            this.task = task;
            this.action = action;
            this.added = added;
            this.refresh = refresh;
        }

        @Override
        public String label() {
            return added ? "添加卡片" : "删除卡片";
        }

        @Override
        public void undo() {
            apply(!added);
        }

        @Override
        public void redo() {
            apply(added);
        }

        private void apply(boolean add) {
            if (add) task.addAction(action);
            else task.removeAction(action.getId());
            task.save();
            refresh.run();
        }
    }

    // 展开 / 锁定这类布尔标记
    public static final class FlagCommand implements Command {
        public static final int FLAG_LOCKED = 0;
        public static final int FLAG_EXPAND = 1;

        private final Task task;
        private final Action action;
        private final int kind;
        private final Object before;
        private final Object after;
        private final Runnable refresh;

        public FlagCommand(Task task, Action action, int kind, Object before, Object after, Runnable refresh) {
            this.task = task;
            this.action = action;
            this.kind = kind;
            this.before = before;
            this.after = after;
            this.refresh = refresh;
        }

        @Override
        public String label() {
            return kind == FLAG_LOCKED ? "锁定卡片" : "展开状态";
        }

        @Override
        public void undo() {
            apply(before);
        }

        @Override
        public void redo() {
            apply(after);
        }

        private void apply(Object value) {
            if (kind == FLAG_LOCKED) action.setLocked((Boolean) value);
            else if (value instanceof Action.ExpandType type) action.setExpandType(type);
            task.save();
            refresh.run();
        }
    }

    // 一个针脚的多条连线快照：断开后按原键值逐条 mutualAddLink 恢复
    public static final class LinksCommand implements Command {
        private final Task task;
        private final Pin pin;
        private final Map<String, String> links;
        private final Runnable refresh;

        public LinksCommand(Task task, Pin pin, Map<String, String> links, Runnable refresh) {
            this.task = task;
            this.pin = pin;
            this.links = new HashMap<>(links);
            this.refresh = refresh;
        }

        @Override
        public String label() {
            return "断开连线";
        }

        @Override
        public void undo() {
            for (Map.Entry<String, String> entry : links.entrySet()) {
                Pin other = find(entry);
                if (other != null) pin.mutualAddLink(task, other);
            }
            task.save();
            refresh.run();
        }

        @Override
        public void redo() {
            for (Map.Entry<String, String> entry : links.entrySet()) {
                Pin other = find(entry);
                if (other != null) pin.mutualRemoveLink(task, other);
            }
            task.save();
            refresh.run();
        }

        private Pin find(Map.Entry<String, String> entry) {
            Action action = task.getAction(entry.getValue());
            return action == null ? null : action.getPinById(entry.getKey());
        }
    }

    // 针脚排序：只存 id 顺序，恢复时按 id 重建列表再 reorderPins
    public static final class OrderCommand implements Command {
        private final Task task;
        private final Action action;
        private final List<String> before;
        private final List<String> after;
        private final Runnable refresh;

        public OrderCommand(Task task, Action action, List<String> before, List<String> after, Runnable refresh) {
            this.task = task;
            this.action = action;
            this.before = new ArrayList<>(before);
            this.after = new ArrayList<>(after);
            this.refresh = refresh;
        }

        @Override
        public String label() {
            return "针脚排序";
        }

        @Override
        public void undo() {
            apply(before);
        }

        @Override
        public void redo() {
            apply(after);
        }

        private void apply(List<String> ids) {
            List<Pin> order = new ArrayList<>();
            for (String id : ids) {
                Pin pin = action.getPinById(id);
                if (pin != null) order.add(pin);
            }
            action.reorderPins(order);
            task.save();
            refresh.run();
        }
    }

    // 组合命令：拖针脚到空白建卡 = 加卡 + 连线，撤销要作为一个整体
    public static final class CompositeCommand implements Command {
        private final String label;
        private final List<Command> commands;

        public CompositeCommand(String label, List<Command> commands) {
            this.label = label;
            this.commands = new ArrayList<>(commands);
        }

        @Override
        public String label() {
            return label;
        }

        @Override
        public void undo() {
            // 逆序撤销：先断连线再删卡
            for (int i = commands.size() - 1; i >= 0; i--) commands.get(i).undo();
        }

        @Override
        public void redo() {
            for (Command command : commands) command.redo();
        }
    }

    // 小工具：复制坐标表
    public static Map<String, Point> copyPositions(Map<String, Point> source) {
        Map<String, Point> copy = new HashMap<>();
        for (Map.Entry<String, Point> entry : source.entrySet()) {
            copy.put(entry.getKey(), new Point(entry.getValue()));
        }
        return copy;
    }
}
