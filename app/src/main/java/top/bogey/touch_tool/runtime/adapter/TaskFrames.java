package top.bogey.touch_tool.runtime.adapter;

import java.util.ArrayDeque;
import java.util.Map;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.logic.SequenceExecuteAction;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.logic.WaitConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.runtime.engine.ExecutionCapability;
import top.bogey.touch_tool.runtime.engine.PinStorage;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustError;
import top.bogey.touch_tool.runtime.nativecore.RustFrames;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

/** Java 保存参数、工作副本和日志层级，Rust 保留 PC、父帧、出口表及每个分支的请求编号。 */
public final class TaskFrames implements AutoCloseable {
    public static final class Branch {
        private final FramePlan graph;
        private final RustHandle parent;
        private final long ticket;
        private final int edge;

        private Branch(FramePlan graph, RustHandle parent, long ticket, int edge) {
            this.graph = graph;
            this.parent = parent;
            this.ticket = ticket;
            this.edge = edge;
        }
    }

    private final FramePlan graph;
    private final Task root;
    private final TaskRunnable run;
    private final StartAction start;
    private final ArrayDeque<ExecuteTaskAction> callers = new ArrayDeque<>();
    private RustHandle handle;
    private boolean entered;
    private long steps, ops;
    private int from, to, step;

    private TaskFrames(FramePlan graph, Task root, TaskRunnable run, StartAction start) {
        this.graph = graph;
        this.root = root;
        this.run = run;
        this.start = start;
    }

    // 由本次会话绑定缓存。表的唯一所有权交给启动方，后续不再修改。
    @FunctionalInterface
    public interface Starter {
        RustHandle start(Task copy, String entry, long[] table, int first);
    }

    // 仅固定图试验交付只读槽位，普通图仍走原完整预检与编译。
    @FunctionalInterface
    public interface LayoutStarter {
        RustHandle start(Task copy, String entry, long[] table, int first, FixedLayout layout);
    }

    // 直接调用以及关闭缓存时保留原有一次性建帧路径。
    public static TaskFrames prepare(Task task, TaskRunnable run, StartAction entry) {
        return prepare(task, run, entry, (copy, id, table, first) -> RustFrames.open(table, first));
    }

    // 常规入口沿用逐动作复制。
    public static TaskFrames prepare(Task task, TaskRunnable run, StartAction entry, Starter starter) {
        return prepare(task, run, entry, starter, false);
    }

    public static TaskFrames prepare(Task task, TaskRunnable run, StartAction entry, Starter starter, boolean fixedCopy) {
        return prepare(task, run, entry, starter, fixedCopy, null, null);
    }

    // 失配时保留一次性建帧能力，任何时候都不能把原任务交给调度器执行。
    public static TaskFrames prepareLayout(Task task, TaskRunnable run, StartAction entry,
                                           FixedLayout previous, LayoutStarter starter) {
        return prepare(task, run, entry, (copy, id, table, first) -> starter.start(copy, id, table, first, null),
                false, previous, starter);
    }

    // 仅带所属并行请求的分支共享调用者工作副本。排队被取消时不会创建子句柄。
    private static TaskFrames prepare(Task task, TaskRunnable run, StartAction entry, Starter starter,
                                      boolean fixedCopy, FixedLayout previous, LayoutStarter layoutStarter) {
        if (entry instanceof InnerStartAction inner && inner.getBranch() != null) {
            Branch branch = inner.getBranch();
            TaskFrames frames = new TaskFrames(branch.graph, task, run, inner);
            try {
                frames.handle = RustFrames.fork(branch.parent, branch.ticket, branch.edge);
            } catch (RustError failure) {
                // 过期或重复领取均只能停止该分支，不能换用 Java 再跑一遍。
                if (failure.code() != RustError.STALE) throw failure;
            }
            return frames;
        }
        if (!(entry instanceof ManualStartAction) || run.getRoot() != run || task.getParent() != null
                || run.getProgress() != 0 || !RustCore.capabilities().supports(RustCapabilities.FRAMES | RustCapabilities.CONTROL)) return null;
        int loops = 0;
        boolean needsFrames = false;
        for (Action action : task.getActions()) {
            if (action instanceof ExecuteTaskAction || action instanceof ParallelExecuteAction
                    || action instanceof SequenceExecuteAction || action instanceof IfConditionAction
                    || action instanceof ForLoopAction loop && (++loops > 1 || loop.getPins().get(2).isLinked()
                    || loop.getPins().get(7).isLinked())) {
                needsFrames = true;
                break;
            }
        }
        if (!needsFrames && (loops != 0 || !localWrites(task, entry))) return null;
        FramePlan.checkTree(task);
        if (layoutStarter != null) {
            Task fixed = FrameCopy.fixed(task);
            if (fixed != null) return bindFixed(fixed, run, entry, previous, layoutStarter);
        }
        Task copy = fixedCopy ? FrameCopy.tryCopy(task) : null;
        if (copy == null) copy = copyTask(task);
        ManualStartAction start = (ManualStartAction) copy.getAction(entry.getId());
        FramePlan graph = new FramePlan();
        TaskFrames frames = new TaskFrames(graph, copy, run, start);
        frames.handle = graph.compile(copy, start, starter);
        return frames;
    }

    // 没有条件跳转的直写图只接收一个手动入口。按实际执行边遍历，游离值卡不改变原路由。
    private static boolean localWrites(Task task, StartAction entry) {
        if (task.getVariables().isEmpty() || !task.getTasks().isEmpty()
                || entry.getClass() != ManualStartAction.class) return false;
        Action source = task.getAction(entry.getId());
        if (source == null || source.getClass() != ManualStartAction.class) return false;
        int writes = 0;
        for (Action action : task.getActions()) {
            if (action == source) continue;
            if (action.getClass() == SetVariableAction.class) {
                writes++;
            } else if (action.getClass() == GetVariableAction.class) {
                if (action.getPins().size() != 1 || !action.getPins().get(0).isOut()
                        || !localVariable(task, action, ((GetVariableAction) action).getVarId(), 0)) return false;
            } else {
                ExecutionCapability capability = ExecutionCapability.of(action);
                if (capability != ExecutionCapability.VALUE && capability != ExecutionCapability.FORMULA) return false;
            }
            for (Pin pin : action.getPins()) if (pin.getValue() == null) return false;
        }

        if (writes == 0) return false;
        Pin output = ((ManualStartAction) source).getExecutePin();
        while (output.isLinked()) {
            if (--writes < 0 || output.getLinks().size() != 1) return false;
            Pin input = output.getLinkedPin(task);
            Action next = input == null ? null : task.getAction(input.getOwnerId());
            if (next == null || next.getClass() != SetVariableAction.class) return false;
            SetVariableAction set = (SetVariableAction) next;
            if (input != set.getInPin() || input.getLinks().size() != 1 || input.getLinkedPin(task) != output
                    || !localWrite(task, set)) return false;
            output = set.getOutPin();
        }
        return writes == 0;
    }

    // 沿用快照的具体类型判定。非有限数、文本值为 null 和异种数值同步仍由原路径处理。
    private static boolean scalar(PinBase value) {
        return switch (PinStorage.classify(value)) {
            case BOOL, I32, I64, RANGE, TEXT -> true;
            case F32, F64 -> Double.isFinite(((PinNumber<?>) value).doubleValue());
            default -> false;
        };
    }

    // 不读取全局存档。要求变量、UID、声明值与当前值均绑定在同一任务和同一针脚类型上。
    private static boolean localVariable(Task task, Action action, String id, int slot) {
        if (id == null || id.isEmpty()) return false;
        Variable variable = task.getVariable(id);
        Pin pin = action.getPins().get(slot);
        return variable != null && variable.getParent() == task && action.getPinByUid(id) == pin
                && pin.isSameClass(variable.getValue()) && pin.isSameClass(variable.getSaveValue())
                && scalar(variable.getValue()) && scalar(variable.getSaveValue()) && scalar(pin.getValue());
    }

    // 保存开关必须显式关闭。常量、同型局部读取及条件结果沿用 SetVariableAction.assign 逐次通知。
    private static boolean localWrite(Task task, SetVariableAction set) {
        var pins = set.getPins();
        if (pins.size() != 4 || pins.get(0) != set.getInPin() || pins.get(1) != set.getOutPin()
                || !localVariable(task, set, set.getVarId(), 2)) return false;
        Pin save = pins.get(3), value = pins.get(2);
        if (!save.isSameClass(PinBoolean.class) || save.isLinked() || save.getValue(PinBoolean.class).getValue()
                || value.isOut()) return false;
        if (!value.isLinked()) return true;
        if (value.getLinks().size() != 1) return false;
        Pin result = value.getLinkedPin(task);
        if (result == null || !result.isOut() || !value.isSameClass(result)
                || !set.getId().equals(result.getLinks().get(value.getId()))) return false;
        Action leaf = task.getAction(result.getOwnerId());
        if (leaf == null) return false;
        // 所有 GET 已在同一轮结构检查中验证过本地作用域、唯一输出和初始值。
        if (leaf.getClass() == GetVariableAction.class) return leaf.getPins().get(0) == result;
        if (ExecutionCapability.of(leaf) != ExecutionCapability.VALUE) return false;
        return switch (leaf.getType()) {
            case BOOLEAN_AND, BOOLEAN_NOT, NUMBER_GREATER, CHECK_NUMBER_IN_VALUE_AREA -> value.isSameClass(PinBoolean.class);
            case NUMBER_TO_VALUE_AREA -> value.isSameClass(PinValueArea.class);
            default -> false;
        };
    }

    // 热启动重建可写状态和完整出口表。冷启动或布局变化时先执行标准编译，再冻结验证过的行。
    private static TaskFrames bindFixed(Task copy, TaskRunnable run, StartAction entry,
                                        FixedLayout previous, LayoutStarter starter) {
        ManualStartAction start = (ManualStartAction) copy.getAction(entry.getId());
        FixedLayout.Bound bound = previous == null ? null : previous.bind(copy, start);
        if (bound != null) {
            TaskFrames frames = new TaskFrames(previous.graph, copy, run, start);
            frames.handle = starter.start(copy, start.getId(), bound.table(), bound.first(), previous);
            return frames;
        }
        FramePlan graph = new FramePlan();
        TaskFrames frames = new TaskFrames(graph, copy, run, start);
        frames.handle = graph.compile(copy, start, (task, id, table, first) -> starter.start(task, id, table, first,
                new FixedLayout(graph, table.length, copy.getActions().indexOf(start))));
        return frames;
    }

    // 保留带子任务的整树恢复，以及无子任务时的逐变量、逐动作副本。
    static Task copyTask(Task task) {
        if (!task.getTasks().isEmpty()) return task.copy();
        Task copy = task.newExecutionShell();
        task.getVariables().forEach(v -> copy.addVariable(v.copy()));
        task.getActions().forEach(action -> copy.addAction(action.copy()));
        return copy;
    }

    public long steps() { return steps; }
    public long ops() { return ops; }

    public void execute(BooleanResultCallback callback) {
        if (entered) throw new IllegalStateException("执行器已启动");
        entered = true;
        if (handle == null) {
            run.stop();
            return;
        }
        run.pushCompiledStack(root, start);
        callback.onResult(true);
        if (start instanceof ManualStartAction manual) {
            manual.beginExecution(run, null);
            manual.beforeExecuteNext(run, manual.getExecutePin());
        }
        int edge = 0;
        long ticket = 0;
        int pc = -1;
        try {
            while (!run.isCurrentInterrupt()) {
                RustFrames.Event event = RustFrames.control(handle, ticket, edge, from, to, step);
                ticket = event.ticket();
                pc = event.pc() < 0 ? event.caller() : event.pc();
                steps = event.steps();
                ops++;
                if (event.depth() != callers.size() + 1) throw new IllegalStateException("任务帧层级不符");
                if (event.kind() == RustFrames.DONE) return;
                edge = event.kind() == RustFrames.LEAVE ? leave(event, null, null) : perform(event);
            }
        } catch (RustError | LinkageError error) {
            // 只记录最后一次已领取的入口，不打印任务正文、针脚内容或用户参数。
            FramePlan.Entry node = pc < 0 ? null : graph.at(pc);
            String position = node == null ? "task=" + root.getId() + " action=" + start.getId()
                    : "task=" + node.task() + " action=" + node.action() + " pin=" + node.input();
            throw new IllegalStateException("module=touch-runtime/frames " + position
                    + " ticket=" + ticket + " steps=" + steps
                    + (error instanceof RustError rust ? " code=" + rust.code() : ""), error);
        } finally {
            while (!callers.isEmpty()) {
                callers.pop();
                run.popStack();
            }
        }
    }

    // 领取一次动作后不回放。父调用的日志和参数等待子任务选定返回出口后再完成。
    private int perform(RustFrames.Event event) {
        FramePlan.Entry node = graph.at(event.pc());
        Task task = run.getTask();
        if (!task.getId().equals(node.task())) throw new IllegalStateException("任务作用域不符");
        Action action = task.getAction(node.action());
        Pin pin = action.getPinById(node.input());
        if (event.kind() == RustFrames.ENTER) {
            CustomStartAction child = (CustomStartAction) action;
            child.beforeExecuteNext(run, child.enter(run, pin));
            return 0;
        }
        // 继续和完成事件不增加业务步。循环的最后一次值留在输出针脚上。
        if (event.kind() == RustFrames.REPEAT) {
            action.getPins().get(6).getValue(PinInteger.class).setValue(event.current());
            return 0;
        }
        if (event.kind() == RustFrames.COMPLETE) {
            action.beforeExecuteNext(run, action.getPins().get(action.getPins().size() - 1));
            return 0;
        }
        run.addExecuteProgress(action);
        run.addDebugLog(action, 1);
        action.resetReturnValue(run, pin);
        switch (event.kind()) {
            case RustFrames.SEQUENCE -> { return 0; }
            case RustFrames.BREAK -> {
                run.addDebugLog(action, -1);
                return 0;
            }
            case RustFrames.LOOP -> {
                PinNumber<?> first = action.getPinValue(run, action.getPins().get(3));
                PinNumber<?> last = action.getPinValue(run, action.getPins().get(4));
                PinNumber<?> stride = action.getPinValue(run, action.getPins().get(5));
                from = first.intValue();
                to = last.intValue();
                step = stride.intValue();
                return 0;
            }
            case RustFrames.CONDITION -> {
                // 仅混合帧任务使用，轮询不增加执行步数。停止时不确认任一出口。
                if (action instanceof WaitConditionAction wait) {
                    Pin output = wait.awaitCondition(run);
                    if (output == null) return 0;
                    wait.beforeExecuteNext(run, output);
                    return output == wait.getOutPin() ? 1 : 0;
                }
                PinBoolean condition = action.getPinValue(run, action.getPins().get(2));
                boolean yes = condition.getValue();
                action.beforeExecuteNext(run, action.getPins().get(yes ? 1 : 3));
                return yes ? 1 : 0;
            }
        }
        if (event.kind() == RustFrames.CALL) {
            ExecuteTaskAction call = (ExecuteTaskAction) action;
            Task template = task.getTask(call.getTaskId());
            Map<String, PinObject> params = call.arguments(run, template);
            Task child = template.copy();
            CustomStartAction begin = (CustomStartAction) child.getActions(CustomStartAction.class).get(0);
            begin.setParams(params);
            run.pushStack(child, begin);
            callers.push(call);
            return 0;
        }
        if (event.kind() == RustFrames.RETURN) {
            return leave(event, pin, ((CustomEndAction) action).results(run));
        }

        Pin output;
        if (event.kind() == RustFrames.PARALLEL) {
            ParallelExecuteAction parallel = (ParallelExecuteAction) action;
            output = parallel.perform(run, (branch, name) -> new InnerStartAction(branch, name,
                    new Branch(graph, handle, event.ticket(), node.edge(branch))));
        } else if (action instanceof DelayAction delay) {
            PinValueArea duration = delay.getPinValue(run, delay.getDelay());
            run.sleep(duration.getRandomValue());
            output = delay.getOutPin();
        } else if (action instanceof SetVariableAction set) {
            set.assign(run);
            output = set.getOutPin();
        } else if (action instanceof CollectionWrite write) {
            write.performWrite(run);
            output = write.getOutPin();
        } else {
            output = ((BusinessAction) action).dispatch(run, event.ticket(), event.steps());
            if (output == null) {
                action.beforeExecuteNext(run, null);
                if (!run.isCurrentInterrupt()) run.stop();
                return 0;
            }
        }
        action.beforeExecuteNext(run, output);
        return node.edge(output);
    }

    // 按返回 UID 回到正确出口，缺省结束使用第一个执行出口。不同步修改存档。
    private int leave(RustFrames.Event event, Pin exit, Map<String, PinObject> values) {
        ExecuteTaskAction caller = callers.pop();
        run.popStack();
        caller.setParams(values);
        Pin output = exit == null ? caller.getFirstOutExecutePin() : caller.getPinByUid(exit.getUid());
        caller.beforeExecuteNext(run, output);
        return graph.at(event.caller()).edge(output);
    }

    @Override public void close() {
        if (handle == null) return;
        try {
            RustFrames.cancel(handle);
        } finally {
            handle.close();
            handle = null;
        }
    }
}
