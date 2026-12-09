package top.bogey.touch_tool.utils.app;

import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.util.Map;
import java.util.WeakHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.TaskExecutionRegistry;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.ThreadUtil;

// 主屏接管（D1）：用户在主屏打开任务正在用的 App 时暂停任务，切走后自动继续；
// 补全「继续」入口、超时自动取消与可选的「切走后自动挪回虚拟屏」。
public final class MainScreenWatch {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // 超时任务按 runnable 弱引用保存，任务结束自动失效
    private static final Map<TaskRunnable, Runnable> TIMEOUTS = new WeakHashMap<>();

    private MainScreenWatch() {
    }

    public static void onMainPackage(String packageName) {
        if (packageName == null) return;
        for (TaskExecutionRegistry.TaskExecution execution : TaskExecutionRegistry.snapshot()) {
            TaskRunnable runnable = execution.getRunnable();
            if (runnable == null) continue;
            String target = runnable.getDisplayAppPackage();
            if (target == null) continue;
            if (target.equals(packageName)) {
                if (!runnable.isMainTakeoverPaused()) {
                    runnable.setMainTakeoverPaused(true);
                    runnable.forcePause();
                    runnable.addLog("检测到你在主屏打开了 " + target
                            + "，任务已暂停；切走后自动继续，或点悬浮窗角标继续");
                    toast("检测到你打开了 " + target + "，任务已暂停");
                    scheduleTimeout(runnable);
                }
            } else if (runnable.isMainTakeoverPaused()) {
                cancelTimeout(runnable);
                runnable.setMainTakeoverPaused(false);
                runnable.forceResume();
                runnable.addLog("主屏已离开 " + target + "，任务继续");
                // 可选：切走后把应用任务挪回虚拟屏（默认关闭，避免抢用户界面）
                if (SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.get()) {
                    ThreadUtil.execute(() -> {
                        if (runnable.moveAppToDisplay()) {
                            runnable.addLog("已按设置把应用自动挪回虚拟屏");
                        }
                    });
                }
            }
        }
    }

    // 用户点「继续」：不再等切走，直接恢复；同时清掉超时计时
    public static boolean resume(TaskRunnable runnable) {
        if (runnable == null) return false;
        cancelTimeout(runnable);
        runnable.setMainTakeoverPaused(false);
        runnable.forceResume();
        runnable.addLog("你点了继续，任务恢复执行");
        return true;
    }

    // 超时自动取消：避免任务长期挂起、悬浮窗残留
    private static void scheduleTimeout(TaskRunnable runnable) {
        cancelTimeout(runnable);
        int minutes = SettingSaver.TASK_DISPLAY_MAIN_TAKEOVER_TIMEOUT.get();
        if (minutes <= 0) return;
        Runnable timeout = () -> {
            if (!runnable.isMainTakeoverPaused()) return;
            runnable.addLog("主屏占用超过 " + minutes + " 分钟，自动取消任务");
            runnable.stop();
        };
        TIMEOUTS.put(runnable, timeout);
        MAIN.postDelayed(timeout, minutes * 60_000L);
    }

    private static void cancelTimeout(TaskRunnable runnable) {
        Runnable timeout = TIMEOUTS.remove(runnable);
        if (timeout != null) MAIN.removeCallbacks(timeout);
    }

    private static void toast(String message) {
        try {
            MainApplication context = MainApplication.getInstance();
            if (context != null) {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {
        }
    }
}
