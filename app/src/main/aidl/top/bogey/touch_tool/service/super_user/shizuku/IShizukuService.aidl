// IShizukuService.aidl
package top.bogey.touch_tool.service.super_user.shizuku;

import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.shizuku.IStreamCallback;

interface IShizukuService {
    void destory() = 16777114;
    CmdResult runCommand(String cmd) = 1;
    CmdResult runCommandWithTimeout(String cmd, int timeoutSeconds) = 2;

    // 流式执行：返回流 id（<0 表示启动失败），输出通过回调逐行推回
    int startStream(String cmd, IStreamCallback callback) = 3;
    void stopStream(int id) = 4;
    boolean writeStream(int id, String text) = 5;

    // 连接已配对的蓝牙设备（A2DP/HFP），返回是否已连接
    CmdResult connectBluetooth(String target, int timeoutSeconds) = 6;
    // 连接 WiFi：securityIndex 对应客户端 R.array.connect_wifi_security
    CmdResult connectWifi(String ssid, String password, int securityIndex, int timeoutSeconds) = 7;
}
