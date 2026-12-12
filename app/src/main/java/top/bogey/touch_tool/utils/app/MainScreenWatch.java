package top.bogey.touch_tool.utils.app;

import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.service.TaskExecutionRegistry;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplayFailureReason;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.ThreadUtil;

// 主屏接管（D1）：用户在主屏打开任务正在用的 App 时暂停任务，切走后自动继续；
// 补全「继续」入口、超时自动取消与可选的「切走后自动挪回虚拟屏」。
// 小窗扩展（P2）：目标 App 被收成小窗且开关打开时，延迟后自动把任务搬回虚拟屏并继续。
public final class MainScreenWatch {
    private static final String TAG = "虚拟屏";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // 超时任务按 runnable 弱引用保存，任务结束自动失效
    private static final Map<TaskRunnable, Runnable> TIMEOUTS = new WeakHashMap<>();
    // 小窗搬移的延迟任务：按包名去重，同一 App 连续进入小窗只保留一次
    private static final Map<String, Runnable> SMALL_WINDOW_DELAYS = new HashMap<>();
    // 正在搬移的任务：防止窗口事件重复触发
    private static final Set<TaskRunnable> MOVING = Collections.newSetFromMap(new WeakHashMap<>());
    // 刚搬移完成的任务：主屏残留焦点事件可能再触发一次暂停，短期内忽略
    private static final Map<TaskRunnable, Long> MOVED_AT = new WeakHashMap<>();
    private static final long RE_PAUSE_GUARD_MS = 1500;
    // 自动挪回熔断（参考 vdisplay 的 reclaim >=3 次就停止）：同一任务连续挪回仍被抢回时，
    // 不再和 App 打架，改为提示用户主屏执行。静默 5 分钟后重新计数。
    private static final Object RECLAIM_LOCK = new Object();
    private static final Map<TaskRunnable, Integer> RECLAIM_COUNTS = new WeakHashMap<>();
    private static final Map<TaskRunnable, Long> RECLAIM_LAST = new WeakHashMap<>();
    private static final Set<TaskRunnable> RECLAIM_BLOCKED = Collections.newSetFromMap(new WeakHashMap<>());
    private static final int RECLAIM_LIMIT = 3;
    private static final long RECLAIM_QUIET_MS = 5 * 60_000L;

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
                // 正在/刚搬移完，别被残留的主屏事件重新暂停
                if (MOVING.contains(runnable) || recentlyMoved(runnable)) continue;
                if (!runnable.isMainTakeoverPaused()) {
                    runnable.setMainTakeoverPaused(true);
                    runnable.forcePause();
                    runnable.addLog("检测到你在主屏打开了 " + target
                            + "，任务已暂停；切走后自动继续，或点悬浮窗角标继续");
                    toast("检测到你打开了 " + target + "，任务已暂停");
                    scheduleTimeout(runnable);
                }
                // 事件顺序兜底：先收到暂停事件、后收到小窗状态时，这里补一次检测
                if (SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get()
                        && packageName.equals(TaskInfoSummary.getInstance().getFreeformPackage())) {
                    onSmallWindow(packageName);
                }
                // 暂停后开始盯小窗：开关打开时即使还没有窗口事件，也要轮询等到用户收成小窗
                if (SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get()) {
                    SmallWindowWatch.onWindowsChanged();
                }
            } else if (runnable.isMainTakeoverPaused()) {
                // 目标任务正以小窗停在前台时，不要被过渡期间的其它窗口事件提前恢复，交给小窗接管
                if (SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get()
                        && target.equals(TaskInfoSummary.getInstance().getFreeformPackage())) {
                    onSmallWindow(target);
                    continue;
                }
                cancelSmallWindowDelay(target);
                cancelTimeout(runnable);
                runnable.setMainTakeoverPaused(false);
                runnable.forceResume();
                runnable.addLog("主屏已离开 " + target + "，任务继续");
                // 可选：切走后把应用任务挪回虚拟屏（默认关闭，避免抢用户界面）
                if (SettingSaver.TASK_DISPLAY_AUTO_MOVE_BACK.get() && canAutoMove(runnable)) {
                    ThreadUtil.execute(() -> {
                        boolean moved = runnable.moveAppToDisplay();
                        if (moved) {
                            runnable.addLog("已按设置把应用自动挪回虚拟屏");
                        }
                        recordReclaim(runnable, moved);
                    });
                }
            }
        }
    }

    // 用户点「继续」：不再等切走，直接恢复；同时清掉超时计时与熔断计数
    public static boolean resume(TaskRunnable runnable) {
        if (runnable == null) return false;
        cancelTimeout(runnable);
        clearReclaim(runnable);
        runnable.setSmallWindowState(TaskRunnable.SmallWindowState.NONE);
        runnable.setMainTakeoverPaused(false);
        runnable.forceResume();
        runnable.addLog("你点了继续，任务恢复执行");
        return true;
    }

    // 自动挪回前检查：连续 3 次仍被抢回就停止，避免和 App 反复抢屏
    private static boolean canAutoMove(TaskRunnable runnable) {
        synchronized (RECLAIM_LOCK) {
            Long last = RECLAIM_LAST.get(runnable);
            if (last != null && System.currentTimeMillis() - last > RECLAIM_QUIET_MS) {
                RECLAIM_COUNTS.remove(runnable);
                RECLAIM_BLOCKED.remove(runnable);
            }
            if (RECLAIM_BLOCKED.contains(runnable)) return false;
            int count = RECLAIM_COUNTS.getOrDefault(runnable, 0);
            if (count >= RECLAIM_LIMIT) {
                RECLAIM_BLOCKED.add(runnable);
                runnable.addLog("已连续 " + count + " 次把应用挪回虚拟屏，停止自动挪回；建议改为主屏执行");
                return false;
            }
            return true;
        }
    }

    private static void recordReclaim(TaskRunnable runnable, boolean success) {
        synchronized (RECLAIM_LOCK) {
            int count = RECLAIM_COUNTS.getOrDefault(runnable, 0) + 1;
            RECLAIM_COUNTS.put(runnable, count);
            RECLAIM_LAST.put(runnable, System.currentTimeMillis());
            if (count >= RECLAIM_LIMIT && !RECLAIM_BLOCKED.contains(runnable)) {
                RECLAIM_BLOCKED.add(runnable);
                runnable.addLog("已连续 " + count + " 次把应用挪回虚拟屏"
                        + (success ? "" : "（最近一次失败）") + "，停止自动挪回；建议改为主屏执行");
            }
        }
    }

    private static void clearReclaim(TaskRunnable runnable) {
        synchronized (RECLAIM_LOCK) {
            RECLAIM_COUNTS.remove(runnable);
            RECLAIM_LAST.remove(runnable);
            RECLAIM_BLOCKED.remove(runnable);
        }
    }

    // 小窗（freeform）出现：开关打开时，把因主屏占用暂停的目标任务延迟收进虚拟屏
    public static void onSmallWindow(String packageName) {
        if (!SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get()) return;
        if (packageName == null || packageName.isEmpty()) return;
        List<TaskRunnable> targets = pausedTargets(packageName);
        if (targets.isEmpty()) return;
        // 已经排着队就不要再重置计时，否则高频窗口事件会让搬移永远等不到执行
        if (SMALL_WINDOW_DELAYS.containsKey(packageName)) return;
        cancelSmallWindowDelay(packageName);
        for (TaskRunnable runnable : targets) {
            runnable.setSmallWindowState(TaskRunnable.SmallWindowState.PENDING);
        }
        int delay = clampDelay(SettingSaver.TASK_DISPLAY_SMALL_WINDOW_DELAY.get());
        Runnable action = () -> moveToVirtual(packageName, targets);
        if (delay <= 0) {
            MAIN.post(action);
            return;
        }
        SMALL_WINDOW_DELAYS.put(packageName, action);
        MAIN.postDelayed(action, delay * 1000L);
    }

    // 离开小窗（或转分屏/全屏）：取消还没执行的搬移
    public static void onSmallWindowExit() {
        for (Runnable action : new ArrayList<>(SMALL_WINDOW_DELAYS.values())) {
            MAIN.removeCallbacks(action);
        }
        SMALL_WINDOW_DELAYS.clear();
        for (TaskRunnable runnable : pausedTargets(null)) {
            runnable.setSmallWindowState(TaskRunnable.SmallWindowState.NONE);
        }
    }

    // 功能层是否在盯小窗：开关打开且有暂停中的任务（供检测器决定是否轮询）
    public static boolean hasPendingSmallWindowTakeover() {
        if (!SettingSaver.TASK_DISPLAY_SMALL_WINDOW_TAKEOVER.get()) return false;
        return !pausedTargets(null).isEmpty();
    }

    private static void moveToVirtual(String packageName, List<TaskRunnable> targets) {
        SMALL_WINDOW_DELAYS.remove(packageName);
        // 延迟期间任务可能已恢复/停止/切走，执行前重新过滤
        List<TaskRunnable> ready = new ArrayList<>();
        for (TaskRunnable runnable : targets) {
            if (runnable.isFinished() || !runnable.isMainTakeoverPaused()) continue;
            if (MOVING.contains(runnable)) continue;
            ready.add(runnable);
        }
        if (ready.isEmpty()) return;
        for (TaskRunnable runnable : ready) {
            runnable.setSmallWindowState(TaskRunnable.SmallWindowState.MOVING);
            MOVING.add(runnable);
        }
        TaskRunnable mover = ready.get(0);
        ThreadUtil.execute(() -> {
            boolean moved;
            try {
                moved = mover.moveAppToDisplay();
            } catch (Throwable e) {
                AppLog.e(TAG, "小窗收进虚拟屏异常", e);
                moved = false;
            }
            boolean success = moved;
            MAIN.post(() -> finishMove(packageName, ready, success));
        });
    }

    private static void finishMove(String packageName, List<TaskRunnable> targets, boolean moved) {
        for (TaskRunnable runnable : targets) MOVING.remove(runnable);
        if (!moved) {
            for (TaskRunnable runnable : targets) {
                runnable.setSmallWindowState(TaskRunnable.SmallWindowState.FAILED);
                runnable.recordDisplayFailure(DisplayFailureReason.FREEFORM_TAKEOVER_FAILED, packageName);
            }
            TaskRunnable first = targets.get(0);
            first.addLog("小窗收进虚拟屏失败：当前通道不支持移动任务，任务保持暂停");
            AppLog.e(TAG, "小窗收进虚拟屏失败：" + packageName);
            return;
        }
        long now = System.currentTimeMillis();
        for (TaskRunnable runnable : targets) {
            MOVED_AT.put(runnable, now);
            cancelTimeout(runnable);
            runnable.setSmallWindowState(TaskRunnable.SmallWindowState.NONE);
            runnable.clearDisplayFailure();
            runnable.setMainTakeoverPaused(false);
            runnable.forceResume();
            runnable.addLog("已把 " + packageName + " 从主屏小窗收进虚拟屏，任务继续");
        }
        AppLog.d(TAG, "小窗收进虚拟屏：" + packageName + "，恢复任务 " + targets.size() + " 个");
    }

    private static List<TaskRunnable> pausedTargets(String packageName) {
        List<TaskRunnable> targets = new ArrayList<>();
        for (TaskExecutionRegistry.TaskExecution execution : TaskExecutionRegistry.snapshot()) {
            TaskRunnable runnable = execution.getRunnable();
            if (runnable == null || !runnable.isMainTakeoverPaused()) continue;
            String target = runnable.getDisplayAppPackage();
            if (target == null || target.isEmpty()) continue;
            if (packageName != null && !packageName.equals(target)) continue;
            targets.add(runnable);
        }
        return targets;
    }

    private static void cancelSmallWindowDelay(String packageName) {
        Runnable action = SMALL_WINDOW_DELAYS.remove(packageName);
        if (action != null) MAIN.removeCallbacks(action);
    }

    private static int clampDelay(int seconds) {
        return Math.max(0, Math.min(10, seconds));
    }

    private static boolean recentlyMoved(TaskRunnable runnable) {
        Long at = MOVED_AT.get(runnable);
        if (at == null) return false;
        if (System.currentTimeMillis() - at < RE_PAUSE_GUARD_MS) return true;
        MOVED_AT.remove(runnable);
        return false;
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
