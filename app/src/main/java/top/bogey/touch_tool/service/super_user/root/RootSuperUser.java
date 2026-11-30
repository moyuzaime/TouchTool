package top.bogey.touch_tool.service.super_user.root;

import androidx.annotation.Keep;

import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.shell.CommandShellSession;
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
