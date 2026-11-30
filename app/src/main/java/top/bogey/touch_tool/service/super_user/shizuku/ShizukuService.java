package top.bogey.touch_tool.service.super_user.shizuku;

import android.content.Context;

import androidx.annotation.Keep;

import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.shell.CommandShellSession;
import top.bogey.touch_tool.utils.AppLog;

public class ShizukuService extends IShizukuService.Stub {
    private CommandShellSession commandShellSession;

    public ShizukuService() {
        openSession();
    }

    @Keep
    public ShizukuService(Context context) {
        this();
    }

    @Override
    public void destory() {
        closeSession();
        System.exit(0);
    }

    @Override
    public CmdResult runCommand(String cmd) {
        return runCommandWithTimeout(cmd, CommandShellSession.DEFAULT_TIMEOUT_SECONDS);
    }

    @Override
    public CmdResult runCommandWithTimeout(String cmd, int timeoutSeconds) {
        // 会话在超时清理后作废，这里按需重开
        if (commandShellSession == null || !commandShellSession.isValid()) openSession();
        if (commandShellSession == null) return null;
        return commandShellSession.runCommand(cmd, timeoutSeconds);
    }

    private void openSession() {
        closeSession();
        try {
            commandShellSession = new CommandShellSession("sh", this::runDetachedScript);
        } catch (Exception e) {
            AppLog.e(e);
        }
    }

    private void closeSession() {
        if (commandShellSession != null) {
            commandShellSession.close();
            commandShellSession = null;
        }
    }

    // 超时清理走独立 sh 进程：持久会话此刻正卡在挂起的命令上，不能再往里写
    private void runDetachedScript(String script) {
        try {
            ProcessBuilder builder = new ProcessBuilder("sh", "-c", script);
            builder.redirectErrorStream(true);
            Process process = builder.start();
            byte[] buffer = new byte[1024];
            while (process.getInputStream().read(buffer) != -1) {
                // 丢弃输出
            }
        } catch (Exception e) {
            AppLog.e(e);
        }
    }
}
