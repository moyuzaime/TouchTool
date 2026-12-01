package top.bogey.touch_tool.utils.theme;

import android.app.PendingIntent;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.PowerManager;

import java.util.Calendar;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.ScheduleManager;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.ThreadUtil;

// 智能主题决策机（C11）：策略可组合——壁纸取色 / 时段切换 / 设备状态（省电夜间）。
// 取色在后台线程，主线程开销可忽略；时段切换复用 C7 的 ScheduleManager；手动设置优先到下一个切换点
public class ThemeScheduler {
    // 策略位：0=关闭、1=壁纸取色、2=时段切换、4=设备状态（省电夜间）
    public final static int STRATEGY_OFF = 0;
    public final static int STRATEGY_WALLPAPER = 1;
    public final static int STRATEGY_TIME_PERIOD = 2;
    public final static int STRATEGY_DEVICE_STATE = 4;

    // 时段切换的闹钟广播 action（由 SystemEventReceiver 转发到 onPeriod）
    public final static String INTENT_KEY_THEME_PERIOD = "INTENT_KEY_THEME_PERIOD";
    public final static String PERIOD_DAY = "PERIOD_DAY";

    // 固定主色兜底：部分 ROM 壁纸取色为空
    private final static int FALLBACK_COLOR = Color.rgb(76, 175, 80);

    private ThemeScheduler() {
    }

    // 策略是否开启某一位
    public static boolean hasStrategy(int strategy, int bit) {
        return (strategy & bit) == bit;
    }

    // 应用当前策略：后台线程取色/判定，写设置并重建当前界面
    public static void apply() {
        int strategy = SettingSaver.THEME_SCHEDULER_STRATEGY.get();
        ThreadUtil.execute(() -> {
            if (hasStrategy(strategy, STRATEGY_WALLPAPER)) {
                applyWallpaperColor();
            }
            if (hasStrategy(strategy, STRATEGY_DEVICE_STATE)) {
                applyPowerSaveNight();
            }
            if (hasStrategy(strategy, STRATEGY_TIME_PERIOD)) {
                reschedulePeriod(contextOf());
            } else {
                cancelPeriod();
            }
        });
    }

    // 壁纸取色：系统壁纸主色写进动态颜色选项；取不到回退固定主色
    private static void applyWallpaperColor() {
        Context context = contextOf();
        if (context == null) return;
        int color = FALLBACK_COLOR;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try {
                WallpaperManager manager = WallpaperManager.getInstance(context);
                android.app.WallpaperColors colors = manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM);
                if (colors != null && colors.getPrimaryColor() != null) {
                    color = colors.getPrimaryColor().toArgb();
                }
            } catch (Throwable ignored) {
                // 部分 ROM 取色不可用，按兜底色处理
            }
        }
        final int finalColor = color;
        AppUtil.runOnUiThread(() -> {
            SettingSaver.DYNAMIC_COLOR_OPTIONS.set(finalColor);
            recreateActivity();
        });
    }

    // 设备状态：省电模式 → 夜间，退出省电 → 跟随系统
    private static void applyPowerSaveNight() {
        Context context = contextOf();
        if (context == null) return;
        PowerManager manager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        boolean powerSave = manager != null && manager.isPowerSaveMode();
        AppUtil.runOnUiThread(() -> {
            SettingSaver.NIGHT_MODE.set(powerSave ? 2 : 1);
            recreateActivity();
        });
    }

    // 省电模式变化（SystemEventReceiver 转发）：只在设备状态策略开启时生效
    public static void onPowerSaveChanged(boolean powerSave) {
        if (!hasStrategy(SettingSaver.THEME_SCHEDULER_STRATEGY.get(), STRATEGY_DEVICE_STATE)) return;
        AppUtil.runOnUiThread(() -> {
            SettingSaver.NIGHT_MODE.set(powerSave ? 2 : 1);
            recreateActivity();
        });
    }

    // 时段切换：每天在日间/夜间起点各排一个闹钟；到点切模式并重排下一天
    public static void reschedulePeriod(Context context) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        long dayStart = nextTimeOfDay(SettingSaver.THEME_PERIOD_DAY_START.get(), now);
        long nightStart = nextTimeOfDay(SettingSaver.THEME_PERIOD_NIGHT_START.get(), now);
        if (dayStart > 0) {
            ScheduleManager.schedule(context, INTENT_KEY_THEME_PERIOD + ":day", periodPendingIntent(context, true), dayStart);
        }
        if (nightStart > 0) {
            ScheduleManager.schedule(context, INTENT_KEY_THEME_PERIOD + ":night", periodPendingIntent(context, false), nightStart);
        }
    }

    public static void cancelPeriod() {
        Context context = contextOf();
        if (context == null) return;
        ScheduleManager.cancel(context, INTENT_KEY_THEME_PERIOD + ":day");
        ScheduleManager.cancel(context, INTENT_KEY_THEME_PERIOD + ":night");
    }

    // 时段闹钟触发：设置夜间/日间并重排下一天
    public static void onPeriod(Context context, boolean day) {
        AppUtil.runOnUiThread(() -> {
            SettingSaver.NIGHT_MODE.set(day ? 1 : 2);
            recreateActivity();
        });
        if (hasStrategy(SettingSaver.THEME_SCHEDULER_STRATEGY.get(), STRATEGY_TIME_PERIOD)) {
            reschedulePeriod(context);
        }
    }

    // 下一次 HH:mm（跨天循环）；格式非法返回 -1
    private static long nextTimeOfDay(String hhmm, long afterMillis) {
        if (hhmm == null) return -1;
        String[] parts = hhmm.split(":");
        if (parts.length != 2) return -1;
        try {
            int hour = Integer.parseInt(parts[0].trim());
            int minute = Integer.parseInt(parts[1].trim());
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return -1;

            Calendar calendar = Calendar.getInstance();
            calendar.setTimeInMillis(afterMillis);
            calendar.set(Calendar.HOUR_OF_DAY, hour);
            calendar.set(Calendar.MINUTE, minute);
            calendar.set(Calendar.SECOND, 0);
            calendar.set(Calendar.MILLISECOND, 0);
            if (calendar.getTimeInMillis() <= afterMillis) {
                calendar.add(Calendar.DAY_OF_MONTH, 1);
            }
            return calendar.getTimeInMillis();
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static PendingIntent periodPendingIntent(Context context, boolean day) {
        Intent intent = new Intent(INTENT_KEY_THEME_PERIOD);
        intent.putExtra(PERIOD_DAY, day);
        return PendingIntent.getBroadcast(context, day ? 701 : 702, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static Context contextOf() {
        return MainApplication.getInstance();
    }

    private static void recreateActivity() {
        android.app.Activity activity = MainApplication.getInstance().getActivity();
        if (activity != null) activity.recreate();
    }
}
