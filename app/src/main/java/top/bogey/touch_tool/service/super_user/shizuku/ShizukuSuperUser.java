package top.bogey.touch_tool.service.super_user.shizuku;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.RemoteException;

import androidx.annotation.Keep;

import java.util.concurrent.atomic.AtomicReference;

import rikka.shizuku.Shizuku;
import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.shell.ShellStream;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

public class ShizukuSuperUser implements ISuperUser {
    private final static int SHIZUKU_CODE = 16777114;
    private final static String SHIZUKU_SUFFIX = "UserService";

    private IShizukuService shizukuService = null;
    private Shizuku.UserServiceArgs ARGS;

    private BooleanResultCallback callback;

    private final ServiceConnection USER_SERVICE_CONNECTION = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            shizukuService = IShizukuService.Stub.asInterface(service);
            if (callback != null) callback.onResult(true);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            shizukuService = null;
        }
    };

    @Keep
    public ShizukuSuperUser() {
        Context context = MainApplication.getInstance();
        PackageManager packageManager = context.getPackageManager();
        try {
            PackageInfo packageInfo = packageManager.getPackageInfo(context.getPackageName(), 0);
            ARGS = new Shizuku.UserServiceArgs(new ComponentName(context.getPackageName(), ShizukuService.class.getName()))
                    .processNameSuffix(SHIZUKU_SUFFIX)
                    .debuggable(!AppUtil.isRelease(context))
                    .version(packageInfo.versionCode);
        } catch (PackageManager.NameNotFoundException e) {
            AppLog.e(e);
        }
    }

    @Override
    public void init(BooleanResultCallback callback) {
        if (isValid()) {
            callback.onResult(true);
        } else if (!existShizuku()) {
            // Shizuku 没运行时要明确回报失败，否则调用方一直等不到回调
            callback.onResult(false);
        } else {
            requestShizukuPermission(result -> {
                if (result) {
                    this.callback = callback;
                    bindShizukuService();
                } else {
                    callback.onResult(false);
                }
            });
        }
    }

    @Override
    public void exit() {
        if (existShizuku()) {
            try {
                Shizuku.unbindUserService(ARGS, USER_SERVICE_CONNECTION, true);
            } catch (Exception ignored) {
            }
        }
        shizukuService = null;
    }

    @Override
    public boolean isValid() {
        return shizukuService != null;
    }

    @Override
    public CmdResult runCommand(String cmd) {
        if (shizukuService != null) {
            try {
                return shizukuService.runCommand(cmd);
            } catch (RemoteException e) {
                throw new RuntimeException(e);
            }
        }
        return null;
    }

    @Override
    public CmdResult runCommand(String cmd, int timeoutSeconds) {
        if (shizukuService != null) {
            try {
                return shizukuService.runCommandWithTimeout(cmd, timeoutSeconds);
            } catch (RemoteException e) {
                throw new RuntimeException(e);
            }
        }
        return null;
    }

    @Override
    public CmdResult connectBluetooth(String target, int timeoutSeconds) {
        if (shizukuService == null) return null;
        try {
            return shizukuService.connectBluetooth(target, timeoutSeconds);
        } catch (RemoteException e) {
            AppLog.e(e);
            return new CmdResult(false, "Shizuku 服务连接中断");
        }
    }

    @Override
    public CmdResult connectWifi(String ssid, String password, int securityIndex, int timeoutSeconds) {
        if (shizukuService == null) return null;
        try {
            return shizukuService.connectWifi(ssid, password, securityIndex, timeoutSeconds);
        } catch (RemoteException e) {
            AppLog.e(e);
            return new CmdResult(false, "Shizuku 服务连接中断");
        }
    }

    @Override
    public ShellStream runStream(String cmd, ShellStream.Listener listener) {
        if (shizukuService == null) return null;

        // 流式输出由服务进程推回，客户端只保留 id 与结束标记
        RemoteShellStream stream = new RemoteShellStream(listener);
        IStreamCallback.Stub callback = new IStreamCallback.Stub() {
            @Override
            public void onLine(boolean error, String line) {
                if (listener != null) listener.onLine(error, line);
            }

            @Override
            public void onExit(int exitCode) {
                stream.setExitCode(exitCode);
                if (listener != null) listener.onExit(exitCode);
            }
        };

        try {
            stream.id = shizukuService.startStream(cmd, callback);
            stream.service = shizukuService;
        } catch (RemoteException e) {
            AppLog.e(e);
            return null;
        }
        if (stream.id < 0) return null;
        return stream;
    }

    // 服务侧流式进程的客户端句柄：只能停止/写 stdin，pid 拿不到
    private static class RemoteShellStream extends ShellStream {
        private IShizukuService service;
        private int id = -1;
        private final Listener listener;
        private volatile int exitCode = -1;

        RemoteShellStream(Listener listener) {
            this.listener = listener;
        }

        void setExitCode(int code) {
            exitCode = code;
        }

        @Override
        public boolean write(String text) {
            if (service == null || id < 0) return false;
            try {
                return service.writeStream(id, text == null ? "" : text);
            } catch (RemoteException e) {
                return false;
            }
        }

        @Override
        public long getPid() {
            return -1;
        }

        @Override
        public void kill() {
            if (service == null || id < 0) return;
            try {
                service.stopStream(id);
            } catch (RemoteException e) {
                AppLog.e(e);
            }
        }

        @Override
        public boolean waitFor(long timeoutMs) {
            long deadline = System.currentTimeMillis() + Math.max(timeoutMs, 0);
            while (System.currentTimeMillis() < deadline) {
                if (exitCode >= 0) return true;
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return exitCode >= 0;
                }
            }
            return exitCode >= 0;
        }

        @Override
        public boolean isAlive() {
            return exitCode < 0;
        }

        @Override
        public int getExitCode() {
            return exitCode;
        }
    }

    private void bindShizukuService() {
        if (shizukuService == null) {
            if (Shizuku.getVersion() < 12) {
                Shizuku.bindUserService(ARGS, USER_SERVICE_CONNECTION);
            } else {
                int version = Shizuku.peekUserService(ARGS, USER_SERVICE_CONNECTION);
                if (version == -1) {
                    Shizuku.bindUserService(ARGS, USER_SERVICE_CONNECTION);
                }
            }
        }
    }

    private void requestShizukuPermission(BooleanResultCallback callback) {
        if (!isValid()) {
            AtomicReference<Shizuku.OnRequestPermissionResultListener> listener = new AtomicReference<>();
            listener.set((requestCode, grantResult) -> {
                Shizuku.removeRequestPermissionResultListener(listener.get());
                callback.onResult(grantResult == PackageManager.PERMISSION_GRANTED);
            });
            Shizuku.addRequestPermissionResultListener(listener.get());
            Shizuku.requestPermission(SHIZUKU_CODE);
        }
    }

    public static boolean existShizuku() {
        return Shizuku.pingBinder();
    }
}
