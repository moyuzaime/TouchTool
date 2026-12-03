package top.bogey.touch_tool.service.super_user.shizuku;

import android.content.Context;
import android.os.RemoteException;

import androidx.annotation.Keep;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.shell.CommandShellSession;
import top.bogey.touch_tool.service.super_user.shell.ProcessShellStream;
import top.bogey.touch_tool.service.super_user.shell.ShellStream;
import top.bogey.touch_tool.utils.AppLog;

public class ShizukuService extends IShizukuService.Stub {
    private CommandShellSession commandShellSession;
    // 流式进程：id → 进程，结束或停止时移除
    private final Map<Integer, ProcessShellStream> streams = new ConcurrentHashMap<>();
    private final AtomicInteger streamIds = new AtomicInteger(0);

    public ShizukuService() {
        openSession();
    }

    @Keep
    public ShizukuService(Context context) {
        this();
    }

    @Override
    public void destory() {
        for (ProcessShellStream stream : streams.values()) {
            stream.kill();
        }
        streams.clear();
        closeSession();
        System.exit(0);
    }

    @Override
    public int startStream(String cmd, IStreamCallback callback) {
        if (cmd == null) return -1;
        int id = streamIds.incrementAndGet();
        try {
            ProcessShellStream stream = new ProcessShellStream(new String[]{"sh", "-c", cmd}, null, this::runDetachedScript, null,
                    new ShellStream.Listener() {
                        @Override
                        public void onLine(boolean error, String line) {
                            try {
                                callback.onLine(error, line);
                            } catch (RemoteException ignored) {
                                // 调用方已退出，进程由 stopStream 或进程结束时收尾
                            }
                        }

                        @Override
                        public void onExit(int exitCode) {
                            streams.remove(id);
                            try {
                                callback.onExit(exitCode);
                            } catch (RemoteException ignored) {
                            }
                        }
                    });
            streams.put(id, stream);
            return id;
        } catch (Exception e) {
            AppLog.e(e);
            return -1;
        }
    }

    @Override
    public void stopStream(int id) {
        ProcessShellStream stream = streams.remove(id);
        if (stream != null) stream.kill();
    }

    @Override
    public boolean writeStream(int id, String text) {
        ProcessShellStream stream = streams.get(id);
        return stream != null && stream.write(text);
    }

    @Override
    public CmdResult connectBluetooth(String target, int timeoutSeconds) {
        try {
            return ShellConnector.connectBluetooth(target, timeoutSeconds);
        } catch (Throwable e) {
            AppLog.e(e);
            return new CmdResult(false, "蓝牙连接异常：" + e);
        }
    }

    @Override
    public CmdResult connectWifi(String ssid, String password, int securityIndex, int timeoutSeconds) {
        try {
            return ShellConnector.connectWifi(ssid, password, securityIndex, timeoutSeconds);
        } catch (Throwable e) {
            AppLog.e(e);
            return new CmdResult(false, "WiFi 连接异常：" + e);
        }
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
