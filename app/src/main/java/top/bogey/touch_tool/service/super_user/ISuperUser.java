package top.bogey.touch_tool.service.super_user;

import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

public interface ISuperUser {
    void init(BooleanResultCallback callback);

    void exit();

    boolean isValid();

    CmdResult runCommand(String cmd);

    // 带超时的执行：超时后由实现方清理进程树并返回失败结果
    CmdResult runCommand(String cmd, int timeoutSeconds);
}
