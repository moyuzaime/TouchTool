package top.bogey.touch_tool.runtime.adapter;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.runtime.nativecore.RustFrames;

/** 固定帧只读槽位。构造时仅保留不可变的入口、动作和出口标识，运行时每次从新副本重算控制表。 */
public final class FixedLayout {
    final FramePlan graph;
    private final int words;
    private final int entryIndex;
    private final long bytes;

    FixedLayout(FramePlan graph, int words, int entryIndex) {
        this.graph = graph.freeze();
        this.words = words;
        this.entryIndex = entryIndex;
        long size = 256;
        for (int i = 0; i < graph.size(); i++) {
            var row = graph.at(i);
            // 覆盖行对象、两个只读列表的引用及各字符串，重复任务 ID 也逐行计入。
            size += 192L + text(row.task()) + text(row.action()) + text(row.input());
            for (String out : row.outputs()) size += 8L + text(out);
        }
        bytes = size;
    }

    private static long text(String value) { return 64L + 2L * value.length(); }

    public long retainedBytes() { return bytes; }

    record Bound(long[] table, int first) { }

    // 仅在固定卡副本检查成功后使用。任何槽位不符均退回完整编译，不可以旧布局驱动新任务。
    Bound bind(Task copy, ManualStartAction start) {
        var actions = copy.getActions();
        if (start == null || actions.size() != graph.size() + 1 || entryIndex < 0 || entryIndex >= actions.size()
                || actions.get(entryIndex) != start) return null;
        long[] table = new long[words];
        int pos = 0;
        for (int i = 0; i < graph.size(); i++) {
            Action action = actions.get(i < entryIndex ? i : i + 1);
            var row = graph.at(i);
            boolean condition = action.getClass() == IfConditionAction.class;
            int count = condition ? 2 : 1;
            if (!(condition || action.getClass() == DelayAction.class)
                    || !row.task().equals(copy.getId()) || !row.action().equals(action.getId())
                    || copy.getAction(action.getId()) != action || row.outputs().size() != count
                    || !row.input().equals(((ExecuteAction) action).getInPin().getId())) return null;
            table[pos++] = 0;
            table[pos++] = condition ? RustFrames.CONDITION : RustFrames.ACTION;
            table[pos++] = count;
            for (int slot = 0; slot < count; slot++) {
                Pin out = action.getPins().get(slot == 0 ? 1 : 3);
                if (!row.outputs().get(slot).equals(out.getUid())) return null;
                int next = next(copy, out);
                if (next < -1) return null;
                table[pos++] = next;
            }
        }
        int first = next(copy, start.getExecutePin());
        return first < -1 || pos != words ? null : new Bound(table, first);
    }

    // 固定图至多十五行。直接比对新针脚对象和所属入口，无需按行再分配反查表。
    private int next(Task task, Pin output) {
        if (!output.isVertical() || !output.isOut()) return -2;
        Pin target = output.getLinkedPin(task);
        if (target == null) return -1;
        if (target.isOut() || !target.isVertical()) return -2;
        for (int i = 0; i < graph.size(); i++) {
            Action action = task.getActions().get(i < entryIndex ? i : i + 1);
            if (action instanceof ExecuteAction execute && execute.getInPin() == target) return i;
        }
        return -2;
    }
}
