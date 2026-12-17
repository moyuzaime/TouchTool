package top.bogey.touch_tool.runtime.engine;

import java.text.DecimalFormat;
import java.util.Locale;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.NumberAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.number.NumberDivAction;
import top.bogey.touch_tool.bean.action.number.NumberModAction;
import top.bogey.touch_tool.bean.action.number.NumberMulAction;
import top.bogey.touch_tool.bean.action.number.NumberSubAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.bean.task.VariableChangeBus;
import top.bogey.touch_tool.runtime.nativecore.RustVm;
import top.bogey.touch_tool.service.TaskRunnable;

/** 单层闭合数值循环。仅接受无调试、无监听器的独立任务，复杂分支和持久化由 Java 处理。 */
final class ComputeContext {
    private final TaskRunnable run;
    private final Task task;
    private final ForLoopAction loop;
    private final NotificationText text = new NotificationText();

    // 与 PinDouble.toString 使用相同模式。格式器只在本实例的执行线程上使用，语言区域变化时重建。
    static final class NotificationText {
        private Locale locale;
        private DecimalFormat formatter;

        String format(PinObject value) {
            if (value.getClass() != PinDouble.class) return value.toString();
            Locale current = Locale.getDefault(Locale.Category.FORMAT);
            if (!current.equals(locale)) {
                formatter = new DecimalFormat("#.####");
                locale = current;
            }
            return formatter.format(((PinDouble) value).getValue());
        }
    }
    long steps;
    long ops;
    boolean done;

    private ComputeContext(TaskRunnable run, Task task, ForLoopAction loop) {
        this.run = run;
        this.task = task;
        this.loop = loop;
    }

    // 变量动作业务依赖 varId，协议通过针脚 UID 引用变量，编译前必须核实二者一致。
    static ComputeContext inspect(TaskRunnable run, Task task) {
        if (task.getParent() != null || !task.getTasks().isEmpty() || run.isDebug() || run.hasListeners())
            throw new EngineSession.Rejected("循环需要 Java 上下文");
        ForLoopAction loop = null;
        for (Action action : task.getActions()) {
            Class<?> type = action.getClass();
            if (type == ForLoopAction.class) loop = (ForLoopAction) action;
            else if (type == SetVariableAction.class) verify(task, action, ((SetVariableAction) action).getVarId(), 2);
            else if (type == GetVariableAction.class) verify(task, action, ((GetVariableAction) action).getVarId(), 0);
            else if (type != ManualStartAction.class && type != NumberAddAction.class &&
                    type != NumberMulAction.class && type != NumberSubAction.class &&
                    type != NumberDivAction.class && type != NumberModAction.class)
                throw new EngineSession.Rejected("不支持的循环动作 action=" + action.getId());
        }
        if (loop == null) throw new EngineSession.Rejected("无闭合循环");
        return new ComputeContext(run, task, loop);
    }

    private static void verify(Task task, Action action, String id, int slot) {
        if (task.getVariable(id) == null || action.getPinByUid(id) != action.getPins().get(slot))
            throw new EngineSession.Rejected("变量引用不匹配 action=" + action.getId());
    }

    // 每批只取一次轨迹。每一次变量通知都保留，停止后未交付的步骤直接丢弃。
    void commit(DelayContext host, RustVm.Event event, long[] trace) {
        if (trace.length % 4 != 0 || event.steps() != steps + trace.length / 4 ||
                (event.status() != RustVm.END && event.status() != RustVm.YIELD && event.status() != RustVm.STOPPED))
            throw new IllegalStateException("计算轨迹无效");
        ops = event.ops();
        for (int i = 0; i < trace.length; i += 4) {
            if (host.interrupted()) return;
            Action action = task.getActions().get(Math.toIntExact(trace[i]));
            host.current = (int) trace[i];
            if (action != loop) {
                PinInteger current = loop.getPins().get(6).getValue(PinInteger.class);
                current.setValue(Math.toIntExact(trace[i + 3]));
            }
            run.addExecuteProgress(action);
            steps++;
            if (action == loop) {
                loop.resetReturnValue(run, loop.getInPin());
                continue;
            }
            SetVariableAction set = (SetVariableAction) action;
            Variable variable = task.getVariables().get(Math.toIntExact(trace[i + 1]));
            if (!set.getVarId().equals(variable.getId())) throw new IllegalStateException("变量槽位无效");
            PinObject value = variable.getValue() instanceof PinInteger
                    ? new PinInteger(Math.toIntExact(trace[i + 2]))
                    : new PinDouble(Double.longBitsToDouble(trace[i + 2]));
            Pin input = set.getPins().get(2);
            if (input.isLinked()) {
                Pin output = run.resolveLink(input);
                if (output != null) {
                    Action source = task.getAction(output.getOwnerId());
                    if (source instanceof NumberAction number) reflectInputs(number);
                    // Java 先发布计算结果和计算进度，再复制给读取方。数值溢出时仅输出保留无穷值。
                    if (source != loop) output.setValue(value);
                    run.addCalculateProgress(source);
                    if (source != loop) {
                        try {
                            value = (PinObject) value.copy();
                        } catch (IllegalArgumentException failure) {
                            host.current = task.getActions().indexOf(source);
                            host.failurePin = output.getId();
                            throw failure;
                        }
                    }
                    input.setValue(value);
                }
            }
            variable.setSaveValue(value);
            VariableChangeBus.notify(variable.getId(), text.format(value));
        }
        done = event.status() != RustVm.YIELD;
    }

    // 在写变量之前同步已求值的输入。只复制本步已读取的局部值，不再次执行公式。
    private void reflectInputs(NumberAction number) {
        for (Pin input : number.getPins()) {
            if (input.isOut() || !input.isLinked()) continue;
            Pin output = run.resolveLink(input);
            if (output == null) continue;
            Action source = task.getAction(output.getOwnerId());
            if (source instanceof GetVariableAction read) {
                Variable variable = task.getVariable(read.getVarId());
                output.setValue(variable.getSaveValue().copy());
            }
            run.addCalculateProgress(source);
            input.setValue(output.getValue().copy());
        }
    }
}
