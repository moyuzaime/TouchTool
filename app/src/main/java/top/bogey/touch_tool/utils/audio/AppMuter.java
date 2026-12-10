package top.bogey.touch_tool.utils.audio;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.utils.AppLog;

// 应用静音账本：历史版本在虚拟屏启动 App 前把 PLAY_AUDIO 设成 ignore，
// 现在虚拟屏不再静音目标应用，这里只保留「恢复」能力：
//  - ensureAudible：启动到虚拟屏前把目标包残留的 ignore 改回 default；
//  - recover：进程重启后把上次没来得及恢复的项写回；
//  - restore：命令失败时保留账本，等下一次修复，不把状态丢掉。
public final class AppMuter {
    private static final String PREFS = "app_muter";
    private static final String KEY_LEDGER = "ledger";
    private static final String[] SYSTEM_PACKAGES = {
            "android", "com.android.systemui", "com.android.settings", "com.android.shell"
    };

    private static final Map<String, Entry> ACTIVE = new HashMap<>();

    private AppMuter() {
    }

    private static final class Entry {
        final String original;
        int refCount;

        Entry(String original) {
            this.original = original;
            this.refCount = 1;
        }
    }

    public static synchronized void mute(String packageName) {
        if (!valid(packageName)) return;
        Entry existing = ACTIVE.get(packageName);
        if (existing != null) {
            existing.refCount++;
            persist();
            return;
        }
        String original = query(packageName);
        if (original == null) return;
        if (!"ignore".equals(original)) {
            run("appops set " + packageName + " PLAY_AUDIO ignore");
        }
        ACTIVE.put(packageName, new Entry(original));
        persist();
        AppLog.d("静音", "已静音 " + packageName + "（原值 " + original + "）");
    }

    // 保证目标包能出声：残留的 PLAY_AUDIO=ignore 改回默认值，并清掉账本里的残留
    public static synchronized void ensureAudible(String packageName) {
        if (!valid(packageName)) return;
        String current = query(packageName);
        if ("ignore".equals(current)) {
            CmdResult result = run("appops set " + packageName + " PLAY_AUDIO default");
            if (result == null || !result.getResult()) {
                AppLog.e("静音", "恢复 " + packageName + " 的声音失败（通道不可用）");
                return;
            }
            AppLog.d("静音", "已恢复声音 " + packageName + "（PLAY_AUDIO ignore -> default）");
        }
        if (ACTIVE.remove(packageName) != null) persist();
    }

    public static synchronized void restore(String packageName) {
        if (packageName == null) return;
        Entry entry = ACTIVE.get(packageName);
        if (entry == null) return;
        entry.refCount--;
        if (entry.refCount > 0) {
            persist();
            return;
        }
        CmdResult result = run("appops set " + packageName + " PLAY_AUDIO " + entry.original);
        if (result == null || !result.getResult()) {
            // 命令失败：保留账本，下次 recover()/ensureAudible 继续修，避免静音永久生效
            entry.refCount = 1;
            persist();
            AppLog.e("静音", "恢复 " + packageName + " 失败，保留账本待下次修复");
            return;
        }
        ACTIVE.remove(packageName);
        persist();
        AppLog.d("静音", "已恢复 " + packageName + "（" + entry.original + "）");
    }

    // App 进程被杀/重启后，把上次未恢复的 appop 写回；写失败的行留在账本里
    public static synchronized void recover() {
        SharedPreferences preferences = prefs();
        if (preferences == null) return;
        String ledger = preferences.getString(KEY_LEDGER, "");
        if (ledger == null || ledger.isEmpty()) return;
        StringBuilder remaining = new StringBuilder();
        int fixed = 0;
        for (String line : ledger.split("\n")) {
            String[] parts = line.split("\\|", 3);
            if (parts.length < 2) continue;
            String packageName = parts[0];
            String original = parts[1];
            if (!valid(packageName)) continue;
            CmdResult result = run("appops set " + packageName + " PLAY_AUDIO " + original);
            if (result == null || !result.getResult()) {
                if (remaining.length() > 0) remaining.append('\n');
                remaining.append(line);
                continue;
            }
            fixed++;
            AppLog.d("静音", "恢复上次遗留 " + packageName + "（" + original + "）");
        }
        if (remaining.length() == 0) {
            preferences.edit().remove(KEY_LEDGER).apply();
        } else {
            preferences.edit().putString(KEY_LEDGER, remaining.toString()).apply();
        }
        if (fixed > 0) AppLog.d("静音", "启动时恢复遗留静音 " + fixed + " 个");
    }

    private static boolean valid(String packageName) {
        if (packageName == null || packageName.isEmpty()) return false;
        Context context = MainApplication.getInstance();
        if (context != null && packageName.equals(context.getPackageName())) return false;
        for (String system : SYSTEM_PACKAGES) {
            if (system.equals(packageName)) return false;
        }
        return true;
    }

    private static String query(String packageName) {
        CmdResult result = run("appops get " + packageName + " PLAY_AUDIO");
        if (result == null || result.getOutput() == null) return null;
        String output = result.getOutput();
        int index = output.indexOf("PLAY_AUDIO:");
        if (index < 0) {
            // 没有显式操作时 appops 输出 “No operations. Default mode: allow”
            int mode = output.indexOf("Default mode:");
            if (mode < 0) return null;
            String value = output.substring(mode + "Default mode:".length()).trim().toLowerCase();
            if (value.startsWith("allow") || value.startsWith("default") || value.startsWith("ignore")) {
                return "default";
            }
            return null;
        }
        String value = output.substring(index + "PLAY_AUDIO:".length()).trim();
        int end = value.indexOf(';');
        if (end > 0) value = value.substring(0, end).trim();
        int space = value.indexOf(' ');
        if (space > 0) value = value.substring(0, space);
        if (value.isEmpty()) return null;
        if (!"allow".equals(value) && !"ignore".equals(value) && !"default".equals(value)) return null;
        return value;
    }

    private static CmdResult run(String command) {
        try {
            top.bogey.touch_tool.service.super_user.ISuperUser instance = SuperUser.getInstance();
            return instance == null ? null : instance.runCommand(command);
        } catch (Throwable e) {
            AppLog.e("静音", "appops 命令失败", e);
            return null;
        }
    }

    private static void persist() {
        SharedPreferences preferences = prefs();
        if (preferences == null) return;
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, Entry> entry : ACTIVE.entrySet()) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(entry.getKey()).append('|').append(entry.getValue().original)
                    .append('|').append(entry.getValue().refCount);
        }
        preferences.edit().putString(KEY_LEDGER, builder.toString()).apply();
    }

    private static SharedPreferences prefs() {
        Context context = MainApplication.getInstance();
        return context == null ? null : context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
