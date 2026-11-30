package top.bogey.touch_tool.bean.action.system;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.service.super_user.shell.CommandShellSession;

public class ExecuteShellAction extends ExecuteAction {
    private final transient Pin cmdPin = new Pin(new PinString(), R.string.execute_shell_action_cmd);
    private final transient Pin timeoutPin = new Pin(new PinInteger(CommandShellSession.DEFAULT_TIMEOUT_SECONDS), R.string.execute_shell_action_timeout, false, false, true);
    private final transient Pin outputPin = new Pin(new PinString(), R.string.execute_shell_action_output, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.execute_shell_action_else, true);

    public ExecuteShellAction() {
        super(ActionType.SHELL);
        addPins(cmdPin, timeoutPin, outputPin, elsePin);
    }

    public ExecuteShellAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(cmdPin, timeoutPin, outputPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinObject cmd = getPinValue(runnable, cmdPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);

        ISuperUser superUser = SuperUser.getInstance();
        if (superUser.isValid()) {
            // 超时后底层会清掉挂起命令的进程树并返回失败，任务线程不会一直被卡住
            CmdResult cmdResult = superUser.runCommand(cmd.toString(), timeout.intValue());
            if (cmdResult != null) {
                outputPin.getValue(PinString.class).setValue(cmdResult.getOutput());
            }
            if (cmdResult != null && cmdResult.getResult()) {
                executeNext(runnable, outPin);
                return;
            }
        } else {
            superUser.init(result -> {
            });
        }
        executeNext(runnable, elsePin);
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        if (!SuperUser.getInstance().isValid()) {
            result.addResult(ActionCheckResult.ResultType.ERROR, R.string.check_need_super_user_error);
        }
    }
}
