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

    // 连接已配对的蓝牙设备：需要 shell 身份调用隐藏蓝牙接口，Shizuku 与 Root 通道各自实现
    default CmdResult connectBluetooth(String target, int timeoutSeconds) {
        return new CmdResult(false, "当前超级用户通道不支持蓝牙连接，请启用 Root 或 Shizuku");
    }

    // 连接 WiFi：securityIndex 对应 R.array.connect_wifi_security 的下标
    default CmdResult connectWifi(String ssid, String password, int securityIndex, int timeoutSeconds) {
        return new CmdResult(false, "当前超级用户通道不支持 WiFi 连接，请启用 Root 或 Shizuku");
    }
}
