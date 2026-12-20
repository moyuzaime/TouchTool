package top.bogey.touch_tool.runtime.adapter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.logic.SequenceExecuteAction;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.logic.WaitConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.runtime.engine.EngineSession;
import top.bogey.touch_tool.runtime.engine.ExecutionCapability;
import top.bogey.touch_tool.runtime.nativecore.RustFrames;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;

/** 只收录隔离任务副本内的静态执行出口。运行副本按原 ID 找动作、按 UID 绑定参数及返回针脚。 */
final class FramePlan {
    record Entry(String task, String action, String input, List<String> outputs) {
        int edge(Pin pin) {
            int index = outputs.indexOf(pin.getUid());
            if (index < 0) throw new IllegalStateException("未知执行出口 " + action);
            return index;
        }
    }

    private final List<Entry> entries;

    FramePlan() { entries = new ArrayList<>(); }

    // 已验证的固定图仅冻结字符串和出口序号，不带运行副本、回调或服务引用。
    private FramePlan(List<Entry> entries) { this.entries = entries; }

    FramePlan freeze() {
        List<Entry> rows = new ArrayList<>(entries.size());
        for (Entry row : entries)
            rows.add(new Entry(row.task, row.action, row.input, Collections.unmodifiableList(new ArrayList<>(row.outputs))));
        return new FramePlan(Collections.unmodifiableList(rows));
    }

    int size() { return entries.size(); }

    Entry at(int index) { return entries.get(index); }

    private record Row(Task task, int owner, Action action, Pin pin, int kind, List<Pin> outputs) { }

    // 在收录每个入口时检查 Rust 解码上限和 JNI 表大小，避免大批动态出口先撑满堆。
    private static final class Rows {
        final List<Row> list = new ArrayList<>();
        int words;

        void add(Row row) {
            if (list.size() >= 500_000) throw new EngineSession.Rejected("执行入口数量超限");
            if (row.outputs.size() > 65_536) throw rejected(row.action);
            words += 3 + row.outputs.size();
            if (words > 64 * 1024 * 1024 / Long.BYTES) throw new EngineSession.Rejected("执行出口表超限");
            list.add(row);
        }
    }

    // 递归调用、跨存档调用、实时计算调用以及尚未适配的卡片都在任何业务开始前交给 Java。
    static void checkTree(Task root) {
        List<Task> tasks = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        tasks.add(root);
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            if (!ids.add(task.getId())) throw new EngineSession.Rejected("重复任务 ID");
            int depth = 0;
            for (Task p = task; p != null; p = p.getParent())
                if (++depth > 64) throw new EngineSession.Rejected("子任务层级过深");
            tasks.addAll(task.getTasks());
            for (Action action : task.getActions()) {
                checkSource(task, action);
                if (action instanceof ExecuteTaskAction call) {
                    Task child = task.getTask(call.getTaskId());
                    if (child == null || child.getParent() != task) throw rejected(action);
                }
            }
        }
    }

    // 原图先检查，避免副本恢复或运行前参数同步掩盖缺失入口。只读检查不触发业务日志。
    private static void checkSource(Task task, Action action) {
        if (task.getAction(action.getId()) != action || ExecutionCapability.of(action) == ExecutionCapability.JAVA)
            throw rejected(action);
        if (action instanceof WaitConditionAction wait && !wait.hasFixedWaitPins()) throw rejected(action);
        if (action instanceof CollectionWrite && !(action instanceof ExecuteAction write && singleExit(write)))
            throw rejected(action);
        for (Pin pin : action.getPins()) {
            if (!action.getId().equals(pin.getOwnerId()) || action.getPinById(pin.getId()) != pin)
                throw invalid(task, action, pin);
            for (var link : pin.getLinks().entrySet()) {
                Action owner = task.getAction(link.getValue());
                Pin target = owner == null ? null : owner.getPinById(link.getKey());
                if (target == null || pin.isOut() == target.isOut() || pin.isVertical() != target.isVertical())
                    throw invalid(task, action, pin);
            }
        }
    }

    // 集合动态输入和成员仍由 Java 按需处理，计划只确认真实执行针脚和唯一后继。
    private static boolean singleExit(ExecuteAction action) {
        List<Pin> pins = action.getPins();
        Pin in = action.getInPin(), out = action.getOutPin();
        if (ExecutionCapability.of(action) != ExecutionCapability.CONTROL || pins.size() < 2
                || pins.get(0) != in || pins.get(1) != out || in.isOut() || !out.isOut()
                || in.isDynamic() || out.isDynamic() || !in.isSameClass(PinExecute.class)
                || !out.isSameClass(PinExecute.class)) return false;
        for (int i = 2; i < pins.size(); i++) if (pins.get(i).isVertical()) return false;
        return true;
    }

    private static EngineSession.Rejected invalid(Task task, Action action, Pin pin) {
        return new EngineSession.Rejected("任务连线失效 task=" + task.getId() + " action=" + action.getId()
                + " pin=" + pin.getId());
    }

    // 只处理调用层本身，数据求值继续由现有 Java 针脚与变量作用域处理。
    RustHandle compile(Task root, ManualStartAction entry, TaskFrames.Starter starter) {
        if (entry == null || entry.getClass() != ManualStartAction.class || root.getAction(entry.getId()) != entry)
            throw new EngineSession.Rejected("手动入口无效 task=" + root.getId());
        Rows rows = new Rows();
        List<Task> tasks = new ArrayList<>();
        tasks.add(root);
        for (int i = 0; i < tasks.size(); i++) {
            Task task = tasks.get(i);
            tasks.addAll(task.getTasks());
            for (Action action : task.getActions()) {
                if (task.getAction(action.getId()) != action) throw rejected(action);
                // 其余根手动入口不会自动执行，按本次明确指定的入口绑定第一个 PC。
                if (i == 0 && action.getClass() == ManualStartAction.class) continue;
                if (action instanceof ExecuteTaskAction call) {
                    Task child = task.getTask(call.getTaskId());
                    List<Action> begins = child.getActions(CustomStartAction.class);
                    if (begins.size() != 1 || call.isRealTimeMode(task)) throw rejected(action);
                    call.sync(task, child);
                    for (Pin pin : call.getDynamicPins()) {
                        if (!pin.isVertical() || pin.isOut()) continue;
                        Pin enter = begins.get(0).getPinByUid(pin.getUid());
                        if (enter == null || !enter.isVertical() || !enter.isOut()) throw rejected(action);
                        List<Pin> outputs = new ArrayList<>();
                        outputs.add(enter);
                        for (Pin p : call.getDynamicPins()) if (p.isVertical() && p.isOut()) outputs.add(p);
                        if (outputs.size() < 2) throw rejected(action);
                        rows.add(new Row(task, i, action, pin, RustFrames.CALL, outputs));
                    }
                } else if (i > 0 && action instanceof CustomStartAction start) {
                    for (Pin pin : start.getDynamicPins()) if (pin.isVertical() && pin.isOut())
                        rows.add(new Row(task, i, action, pin, RustFrames.ENTER, Collections.singletonList(pin)));
                } else if (i > 0 && action instanceof CustomEndAction end && !end.isRealTimeMode()) {
                    for (Pin pin : end.getDynamicPins()) if (pin.isVertical() && !pin.isOut())
                        rows.add(new Row(task, i, action, pin, RustFrames.RETURN, Collections.emptyList()));
                } else if (action instanceof SequenceExecuteAction sequence) {
                    List<Pin> pins = sequence.getPins();
                    List<Pin> outputs = sequence.getDynamicPins();
                    outputs.add(pins.get(pins.size() - 1));
                    rows.add(new Row(task, i, action, pins.get(0), RustFrames.SEQUENCE, outputs));
                } else if (action instanceof ForLoopAction loop) {
                    List<Pin> pins = loop.getPins();
                    if (pins.size() != 8 || !loop.getOutPin().isLinked()) throw rejected(action);
                    List<Pin> outputs = new ArrayList<>();
                    outputs.add(loop.getOutPin());
                    outputs.add(pins.get(7));
                    rows.add(new Row(task, i, action, loop.getInPin(), RustFrames.LOOP, outputs));
                    rows.add(new Row(task, i, action, pins.get(2), RustFrames.BREAK, Collections.singletonList(loop.getInPin())));
                } else if (action instanceof IfConditionAction condition) {
                    List<Pin> pins = condition.getPins();
                    if (pins.size() != 4) throw rejected(action);
                    List<Pin> outputs = new ArrayList<>();
                    outputs.add(condition.getOutPin());
                    outputs.add(pins.get(3));
                    rows.add(new Row(task, i, action, condition.getInPin(), RustFrames.CONDITION, outputs));
                } else if (action instanceof WaitConditionAction wait) {
                    if (!wait.hasFixedWaitPins()) throw rejected(action);
                    rows.add(new Row(task, i, action, wait.getInPin(), RustFrames.CONDITION,
                            List.of(wait.getOutPin(), wait.getPins().get(2))));
                } else if (action instanceof ParallelExecuteAction parallel) {
                    List<Pin> pins = parallel.getPins();
                    List<Pin> outputs = new ArrayList<>();
                    outputs.add(pins.get(pins.size() - 1));
                    outputs.addAll(parallel.getDynamicPins());
                    rows.add(new Row(task, i, action, parallel.getInPin(), RustFrames.PARALLEL, outputs));
                } else if (action instanceof ExecuteAction execute) {
                    ActionAdapters adapter = ActionAdapters.find(action);
                    if (!(action instanceof DelayAction || action instanceof SetVariableAction
                            || action instanceof CollectionWrite && singleExit(execute)
                            || adapter != null && adapter.invalidPin(execute) == null)) throw rejected(action);
                    List<Pin> outputs = new ArrayList<>();
                    for (Pin pin : action.getPins()) if (pin.isOut() && pin.isVertical()) outputs.add(pin);
                    rows.add(new Row(task, i, action, execute.getInPin(), RustFrames.ACTION, outputs));
                } else if (!(action instanceof GetVariableAction)) {
                    // 按需求值仍由 Java 负责，随机与时间不能在编译时预读。
                    ExecutionCapability capability = ExecutionCapability.of(action);
                    if (capability != ExecutionCapability.FORMULA && capability != ExecutionCapability.VALUE)
                        throw rejected(action);
                }
            }
        }

        Map<Pin, Integer> indices = new IdentityHashMap<>(rows.list.size());
        for (Row row : rows.list) {
            if (indices.put(row.pin, indices.size()) != null) throw rejected(row.action);
        }
        long[] table = new long[rows.words];
        int pos = 0;
        for (Row row : rows.list) {
            table[pos++] = row.owner;
            table[pos++] = row.kind;
            table[pos++] = row.outputs.size();
            List<String> uids = new ArrayList<>(row.outputs.size());
            Set<String> unique = row.outputs.size() > 8 ? new HashSet<>() : null;
            for (Pin output : row.outputs) {
                if (row.kind == RustFrames.BREAK) {
                    table[pos++] = indices.get(output);
                    continue;
                }
                if (!output.isOut() || !output.isVertical()
                        || (unique == null ? uids.contains(output.getUid()) : !unique.add(output.getUid())))
                    throw rejected(row.action);
                boolean enter = row.kind == RustFrames.CALL && uids.isEmpty();
                uids.add(output.getUid());
                table[pos++] = enter ? indices.get(output) : next(row.task, output, indices);
            }
            entries.add(new Entry(row.task.getId(), row.action.getId(), row.pin.getId(), uids));
        }
        return starter.start(root, entry.getId(), table, next(root, entry.getExecutePin(), indices));
    }

    private static int next(Task task, Pin output, Map<Pin, Integer> indices) {
        Pin target = output.getLinkedPin(task);
        if (target == null) return -1;
        Integer index = indices.get(target);
        if (target.isOut() || index == null) throw new EngineSession.Rejected("执行入口无效 " + target.getId());
        return index;
    }

    private static IllegalArgumentException rejected(Action action) {
        return new EngineSession.Rejected("需要 Java 任务帧 " + action.getId() + " " + action.getType());
    }
}
