package top.bogey.touch_tool.service.super_user.root;

import android.util.Base64;

import androidx.annotation.Keep;

import java.io.File;
import java.nio.charset.StandardCharsets;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.shell.CommandShellSession;
import top.bogey.touch_tool.service.super_user.shell.ProcessShellStream;
import top.bogey.touch_tool.service.super_user.shell.ShellStream;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

public class RootSuperUser implements ISuperUser {
    private boolean existRoot = false;

    private CommandShellSession commandShellSession;

    @Keep
    public RootSuperUser() {

    }

    @Override
    public void init(BooleanResultCallback callback) {
        openRootSession();
        callback.onResult(existRoot);
    }

    @Override
    public void exit() {
        if (commandShellSession != null) {
            commandShellSession.close();
            commandShellSession = null;
        }

        existRoot = false;
    }

    @Override
    public boolean isValid() {
        return existRoot && commandShellSession != null && commandShellSession.isValid();
    }

    @Override
    public CmdResult runCommand(String cmd) {
        return runCommand(cmd, CommandShellSession.DEFAULT_TIMEOUT_SECONDS);
    }

    @Override
    public CmdResult runCommand(String cmd, int timeoutSeconds) {
        // 会话被超时清理或 su 进程退出后，这里顺手重开一次，调用方不用关心恢复
        if (!isValid()) openRootSession();
        if (!isValid()) return null;
        return commandShellSession.runCommand(cmd, timeoutSeconds);
    }

    @Override
    public CmdResult connectBluetooth(String target, int timeoutSeconds) {
        return runConnectHelper(timeoutSeconds, "bt", encode(target), String.valueOf(timeoutSeconds));
    }

    @Override
    public CmdResult connectWifi(String ssid, String password, int securityIndex, int timeoutSeconds) {
        return runConnectHelper(timeoutSeconds, "wifi", encode(ssid), encode(password),
                String.valueOf(securityIndex), String.valueOf(timeoutSeconds));
    }

    // Root 连接跑在独立 app_process 辅助进程里：root 进程先降权到 shell，再走系统隐藏 Binder
    private CmdResult runConnectHelper(int timeoutSeconds, String... args) {
        if (!isValid()) return null;
        try {
            String codePath = MainApplication.getInstance().getPackageCodePath();
            // 命令会被 CommandShellSession 再包一层 sh -c '…'，这里不能出现单引号；
            // APK 路径和 Base64 参数都不含空格/引号，直接拼接即可
            StringBuilder command = new StringBuilder("CLASSPATH=")
                    .append(codePath)
                    .append(" /system/bin/app_process /system/bin ")
                    .append(RootConnectHelper.class.getName());
            for (String arg : args) {
                command.append(' ').append(arg);
            }
            CmdResult result = runCommand(command.toString(), Math.min(timeoutSeconds + 15, 90));
            if (result == null) return new CmdResult(false, "Root 通道无响应");
            String output = result.getOutput();
            if (output != null) {
                for (String line : output.split("\n")) {
                    if (line.startsWith("RESULT:OK:")) {
                        return new CmdResult(true, line.substring("RESULT:OK:".length()).trim());
                    }
                    if (line.startsWith("RESULT:ERR:")) {
                        return new CmdResult(false, line.substring("RESULT:ERR:".length()).trim());
                    }
                }
            }
            String detail = output == null || output.trim().isEmpty() ? "辅助进程没有返回结果" : output.trim();
            return new CmdResult(false, detail.length() > 300 ? detail.substring(0, 300) : detail);
        } catch (Throwable e) {
            AppLog.e(e);
            return new CmdResult(false, "Root 连接辅助进程异常：" + e);
        }
    }

    private String encode(String value) {
        if (value == null || value.isEmpty()) return "-";
        return Base64.encodeToString(value.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    @Override
    public ShellStream runStream(String cmd, ShellStream.Listener listener) {
        try {
            // 流式通道走独立 su 进程，stdout/stderr 天然分开；
            // Android 的 Process 没有 pid，让子 shell 自己把 $$ 写进临时文件供杀树用
            File pidFile = new File("/data/local/tmp", "tt_stream_" + System.nanoTime() + ".pid");
            String script = "echo $$ > " + pidFile.getAbsolutePath() + "; " + cmd;
            return new ProcessShellStream(new String[]{"su", "-c", script}, null, this::runDetachedScript, pidFile, listener);
        } catch (Exception e) {
            AppLog.e(e);
            return null;
        }
    }

    public void openRootSession() {
        if (isValid()) return;
        // 旧会话已失效，先清干净再重开
        exit();
        try {
            commandShellSession = new CommandShellSession("su", this::runDetachedScript);
            CmdResult result = commandShellSession.runCommand("echo root");
            existRoot = result.getResult();
            if (!existRoot) exit();
        } catch (Exception e) {
            AppLog.e(e);
            exit();
        }
    }

    // 超时清理走独立 su 进程：持久会话此刻正卡在挂起的命令上，不能再往里写
    private void runDetachedScript(String script) {
        try {
            ProcessBuilder builder = new ProcessBuilder("su", "-c", script);
            builder.redirectErrorStream(true);
            Process process = builder.start();
            // 读完输出即代表脚本结束，避免残留僵尸进程
            byte[] buffer = new byte[1024];
            while (process.getInputStream().read(buffer) != -1) {
                // 丢弃输出
            }
        } catch (Exception e) {
            AppLog.e(e);
        }
    }
}
