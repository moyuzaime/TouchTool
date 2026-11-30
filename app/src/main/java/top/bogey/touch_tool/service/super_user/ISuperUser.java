package top.bogey.touch_tool.service.super_user;

import top.bogey.touch_tool.service.super_user.shell.ShellStream;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

public interface ISuperUser {
    void init(BooleanResultCallback callback);

    void exit();

    boolean isValid();

    CmdResult runCommand(String cmd);

    // 带超时的执行：超时后由实现方清理进程树并返回失败结果
    CmdResult runCommand(String cmd, int timeoutSeconds);

    // 流式执行：stdout/stderr 分开回调，返回 null 表示该通道不支持
    ShellStream runStream(String cmd, ShellStream.Listener listener);
}
