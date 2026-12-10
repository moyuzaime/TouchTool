package top.bogey.touch_tool.service;

import android.content.Context;
import android.provider.Settings;

import java.util.concurrent.atomic.AtomicBoolean;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.ISuperUser;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

// 无障碍服务自愈：按 super user 通道 → WRITE_SECURE_SETTINGS 的顺序写启用列表，
// 强制重启时先等解绑再写回、并等重绑结果，避免「仍启用但未重绑」的假重启
public class A11yServiceController {
    private final static String ENABLED_SERVICES = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
    // 掉线自愈的冷却时间：解绑风暴期间不能反复写设置
    private final static long HEAL_COOLDOWN_MS = 10_000;
    private final static long UNBIND_WAIT_MS = 2000;
    private final static long BIND_WAIT_MS = 3000;

    // 同一时刻只允许一次重启流程
    private final static AtomicBoolean working = new AtomicBoolean(false);
    // 前台触发的重启去重：Activity 连续两次 onResume 只排一次后台重启
    private final static AtomicBoolean scheduled = new AtomicBoolean(false);
    private static volatile long lastScheduleAt = 0;
    private static volatile long lastHealAt = 0;

    // 本服务在启用列表里的组件名。
    // 清单里声明的无障碍服务是 com.google.android.accessibility.selecttospeak.SelectToSpeakService
    // （MainAccessibilityService 作为它的基类不单独声明），所以优先取当前启用列表里属于本应用的项，
    // 取不到再退回声明的那个组件，避免把未声明的组件写进启用列表。
    public static String selfComponent(Context context) {
        String current = readEnabledServices(context);
        String prefix = context.getPackageName() + "/";
        if (current != null) {
            for (String item : current.split(":")) {
                if (item.startsWith(prefix) && item.length() > prefix.length()) return item;
            }
        }
        return prefix + "com.google.android.accessibility.selecttospeak.SelectToSpeakService";
    }

    // 掉线自愈：设置页开关关闭时不动；带冷却，异步执行避免阻塞解绑回调
    public static void scheduleSelfHeal(Context context) {
        if (!SettingSaver.APP_AUTO_RESTART_SERVICE.get()) return;
        long now = System.currentTimeMillis();
        if (now - lastHealAt < HEAL_COOLDOWN_MS) return;
        lastHealAt = now;

        Context appContext = context.getApplicationContext();
        ThreadUtil.execute(() -> {
            // 解绑回调里立刻重挂常常仍落在系统缓存里，稍等一下再动手
            sleep(400);
            restart(appContext);
        });
    }

    // 前台恢复用的非阻塞入口：真正重启放后台线程，主线程只登记一次
    // （restart 里有 2s 解绑等待 + 3s 重绑等待，不能放在 onResume 里）
    public static void scheduleRestart(Context context) {
        long now = System.currentTimeMillis();
        if (now - lastScheduleAt < 1000) return;
        if (!scheduled.compareAndSet(false, true)) return;
        lastScheduleAt = now;

        Context appContext = context.getApplicationContext();
        ThreadUtil.execute(() -> {
            try {
                // 给系统一次自行重绑的机会：已经连上就不拆服务
                sleep(300);
                MainAccessibilityService service = MainApplication.getInstance().getService();
                if (service != null && service.isConnected()) return;
                restart(appContext);
            } finally {
                scheduled.set(false);
            }
        });
    }

    // 强制重启：返回是否确认重新绑定成功
    public static boolean restart(Context context) {
        if (!working.compareAndSet(false, true)) return false;
        try {
            String component = selfComponent(context);
            String current = readEnabledServices(context);
            if (current == null) return false;

            String without = removeComponent(current, component);
            if (!writeEnabledServices(context, without)) return false;
            waitUnbound(UNBIND_WAIT_MS);

            String target = without.isEmpty() ? component : without + ":" + component;
            if (!writeEnabledServices(context, target)) {
                // 写回失败时恢复原值，不能把用户其它已启用的服务配置弄丢
                writeEnabledServices(context, current);
                return false;
            }
            if (waitBound(BIND_WAIT_MS)) return true;

            // 兜底：让系统重新评估无障碍绑定
            MainAccessibilityService service = MainApplication.getInstance().getService();
            if (service != null) service.disableSelf();
            return false;
        } catch (Throwable e) {
            AppLog.e("无障碍服务", "自愈失败", e);
            return false;
        } finally {
            working.set(false);
        }
    }

    // 从启用列表里去掉指定组件
    public static String removeComponent(String current, String component) {
        if (current == null || current.isEmpty()) return "";
        StringBuilder builder = new StringBuilder();
        for (String item : current.split(":")) {
            if (item.isEmpty() || item.equals(component)) continue;
            if (builder.length() > 0) builder.append(':');
            builder.append(item);
        }
        return builder.toString();
    }

    private static String readEnabledServices(Context context) {
        try {
            String current = Settings.Secure.getString(context.getContentResolver(), ENABLED_SERVICES);
            return current == null ? "" : current;
        } catch (Throwable e) {
            AppLog.e("无障碍服务", "读无障碍配置失败", e);
            return null;
        }
    }

    // 写启用列表：super user 通道（root 或 Shizuku）优先，其次直接写安全设置
    private static boolean writeEnabledServices(Context context, String value) {
        String safe = value == null ? "" : value;

        ISuperUser superUser = SuperUser.getInstance();
        if (superUser.isValid()) {
            CmdResult result = superUser.runCommand("settings put secure enabled_accessibility_services '" + safe + "'");
            if (result != null && result.getResult()) return true;
        }

        if (AppUtil.canWriteSecureSettings(context)) {
            try {
                Settings.Secure.putString(context.getContentResolver(), ENABLED_SERVICES, safe);
                return true;
            } catch (Throwable e) {
                AppLog.e("无障碍服务", "写无障碍配置失败", e);
            }
        }
        return false;
    }

    private static void waitUnbound(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            MainAccessibilityService service = MainApplication.getInstance().getService();
            if (service == null || !service.isConnected()) return;
            sleep(100);
        }
    }

    private static boolean waitBound(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            MainAccessibilityService service = MainApplication.getInstance().getService();
            if (service != null && service.isConnected()) return true;
            sleep(100);
        }
        return false;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
