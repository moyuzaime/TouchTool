package top.bogey.touch_tool.service.display;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.utils.AppLog;

// 单屏池：只有一个控制租约，预览和自检可以另持只读租约。
public final class DisplaySessionPool {
    private static final String TAG = "虚拟屏";
    private static final long SWEEP_INTERVAL_MS = 30_000;
    private static final int MAX_SCREENS = 1;
    private static volatile DisplaySessionPool instance;

    // 一次租借：调用方持有 key/session/policy，归还时原样交回
    public static final class Leased {
        public final DisplaySession session;
        public final DisplayKeepAlivePolicy policy;
        public final boolean controls;
        public final boolean reused;
        private final DisplayLease.Lease<DisplaySession> item;

        Leased(DisplayLease.Lease<DisplaySession> item, DisplayKeepAlivePolicy policy, boolean controls) {
            this.item = item;
            this.session = item.value;
            this.policy = policy;
            this.controls = controls;
            this.reused = item.reused;
        }

        public int getDisplayId() {
            return session.getDisplayId();
        }
    }

    public static final class BusyException extends IllegalStateException {
        BusyException() {
            super("虚拟屏已由另一任务或悬浮窗控制");
        }
    }

    private final DisplayLease<DisplaySession> lease;
    private DisplayProfile requestedProfile;
    private int requestedPreset;
    private volatile Leased controller;
    private volatile DisplaySession currentSession;
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "display-lease-sweeper");
        thread.setDaemon(true);
        return thread;
    });

    private DisplaySessionPool() {
        lease = new DisplayLease<>(MAX_SCREENS, new DisplayLease.Factory<>() {
            @Override
            public DisplaySession create(String key) {
                DisplayProfile profile = requestedProfile;
                IDisplayService service = DisplayCapability.displayService();
                if (service == null) return null;
                int[] main = DisplaySession.mainMetrics();
                try {
                    // 蓝图托管屏被系统移除时保留内容，普通任务沿用销毁策略。
                    DisplaySession session = DisplaySession.create(service, profile, requestedPreset,
                            key.equals("managed") ? DisplayKeepAlivePolicy.keepUntilIdle() : DisplayKeepAlivePolicy.destroy(), main[0], main[1], main[2]);
                    AppLog.d(TAG, "建屏 displayId=" + session.getDisplayId() + "，参数 "
                            + session.getProfile().label() + " " + session.getWidth() + "×"
                            + session.getHeight() + "@" + session.getDensityDpi());
                    DisplayBootstrap.logInventory("建屏后");
                    return session;
                } catch (Throwable e) {
                    AppLog.e(TAG, "池化建屏失败，回退主屏", e);
                    return null;
                }
            }

            @Override
            public void destroy(String key, DisplaySession value) {
                if (currentSession == value) currentSession = null;
                try {
                    AppLog.d(TAG, "释放虚拟屏 displayId=" + value.getDisplayId() + "，参数 "
                            + value.getProfile().label());
                    value.release();
                } catch (Throwable e) {
                    AppLog.e(TAG, "释放池化虚拟屏失败", e);
                }
                DisplayBootstrap.logInventory("释放后");
            }
        }, SystemClock::elapsedRealtime);
        sweeper.scheduleWithFixedDelay(this::sweep, SWEEP_INTERVAL_MS, SWEEP_INTERVAL_MS, TimeUnit.MILLISECONDS);
        DisplayManager manager = (DisplayManager) MainApplication.getInstance().getSystemService(Context.DISPLAY_SERVICE);
        if (manager != null) manager.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int displayId) {}
            @Override public void onDisplayChanged(int displayId) {
                DisplaySession.refreshDisplay(displayId);
            }
            @Override public void onDisplayRemoved(int displayId) {
                DisplaySession.invalidateDisplay(displayId);
            }
        }, new Handler(Looper.getMainLooper()));
    }

    public static DisplaySessionPool getInstance() {
        synchronized (DisplaySessionPool.class) {
            if (instance == null) instance = new DisplaySessionPool();
            return instance;
        }
    }

    // 自检共用会话，只有新建自己的屏时才执行改尺寸的探针。
    public Leased acquire(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy) {
        return acquire(profile, flagsPreset, policy, DisplayBootstrap.epoch(), true, true);
    }

    // 蓝图托管只使用新建的非销毁屏，不接手任务留下的屏。
    Leased acquireManaged(int preset) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (lease.size() != 0 || controller != null) throw new BusyException();
            requestedProfile = DisplayProfile.followMain();
            requestedPreset = DisplayFlags.clampPreset(preset);
            DisplayBootstrap.ensureClean(DisplayCapability.displayService());
            DisplayLease.Lease<DisplaySession> item = lease.acquire("managed", DisplaySessionPool::isAlive);
            if (item == null) return null;
            currentSession = item.value;
            controller = new Leased(item, DisplayKeepAlivePolicy.destroy(), true);
            return controller;
        }
    }

    // 任务需要独占控制，悬浮窗在已有控制者时可以降为只读预览。
    public Leased acquireControl(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy,
                                 long epoch, boolean allowMirror) {
        return acquire(profile, flagsPreset, policy, epoch, true, allowMirror);
    }

    private Leased acquire(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy,
                           long epoch, boolean wantsControl, boolean allowMirror) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (epoch != DisplayBootstrap.epoch()) return null;
            if (controller != null && !isAlive(controller.session)) controller = null;
            if (wantsControl && controller != null && !allowMirror) throw new BusyException();
            boolean controls = wantsControl && controller == null;
            requestedProfile = profile == null ? DisplayProfile.followMain() : profile;
            requestedPreset = DisplayFlags.clampPreset(flagsPreset);
            DisplayBootstrap.ensureClean(DisplayCapability.displayService());
            DisplayLease.Lease<DisplaySession> item = lease.acquireSingle(
                    requestedProfile.poolKey(requestedPreset), DisplaySessionPool::isAlive);
            if (item == null) return null;
            if (item.reused) {
                AppLog.d(TAG, "复用虚拟屏 displayId=" + item.value.getDisplayId()
                        + "（实际参数 " + item.value.getProfile().label() + "，本次请求 "
                        + requestedProfile.label() + "）");
            }
            Leased leased = new Leased(item, policy == null ? DisplayKeepAlivePolicy.destroy() : policy, controls);
            if (controls) controller = leased;
            currentSession = item.value;
            return leased;
        }
    }

    // 会话是否还能用：已释放/被标记失效/特权通道断开都不算
    private static boolean isAlive(DisplaySession session) {
        return session != null && session.isUsable() && DisplayCapability.hasDisplayService();
    }

    // 当前仍在被租用的那块屏：窗口化预览、自检复用同一块，避免再建第二块
    public DisplaySession peekLive() {
        return lease.peekLeased(DisplaySessionPool::isAlive);
    }

    public boolean hasLiveLease() {
        return peekLive() != null;
    }

    // 设置页只读状态，不在主线程等待建屏和特权调用。
    public DisplaySession currentSession() {
        DisplaySession session = currentSession;
        return session != null && session.isUsable() ? session : null;
    }

    public boolean isControlled(DisplaySession session) {
        Leased lease = controller;
        return lease != null && lease.session == session;
    }

    // 工具预览只旁观当前控制者，不续租。即使复用同一块屏，也不能继续显示下一任务的画面。
    public BooleanSupplier watchController(DisplaySession session) {
        Leased owner = controller;
        return () -> controller == owner && currentSession() == session;
    }

    // 归还（A3）：按策略销毁或留池；返回是否已销毁
    public boolean release(Leased leased) {
        if (leased == null) return false;
        return release(leased, leased.policy);
    }

    // 当前控制任务选择销毁时，结束同一会话的只读镜像与历史保留期限。
    public void releaseAfterTask(Leased leased) {
        if (leased == null) return;
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (controller == leased && leased.policy.getMode() == DisplayKeepAlivePolicy.MODE_DESTROY) {
                controller = null;
                if (lease.peek(leased.item.key) == leased.session) lease.destroy(leased.item.key);
            } else {
                release(leased);
            }
        }
    }

    // 应用流转显式请求保留到空闲。
    public boolean releaseKeeping(Leased leased) {
        return release(leased, DisplayKeepAlivePolicy.keepUntilIdle());
    }

    // 撤销本次申请，已有租约的保留期限仍由屏池保留。
    public void cancel(Leased leased) {
        release(leased, DisplayKeepAlivePolicy.destroy());
    }

    private boolean release(Leased leased, DisplayKeepAlivePolicy policy) {
        if (leased == null) return false;
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (controller == leased) controller = null;
            if (!leased.session.isUsable() && lease.peek(leased.item.key) == leased.session) {
                return lease.destroy(leased.item.key);
            }
            return lease.release(leased.item, policy.leasePolicy(), policy.getMinutes());
        }
    }

    public void destroyAll() {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            controller = null;
            lease.destroyAll();
        }
    }

    public int size() {
        return lease.size();
    }

    public int max() {
        return lease.max();
    }

    // 屏池变更回调：设置页「并发虚拟屏上限」角标据此实时刷新。
    // 回调可能在任务线程/回收线程触发，UI 侧自行切主线程；不要回调里再调本类。
    public void addOnChangedListener(Runnable listener) {
        lease.addChangeListener(listener);
    }

    public void removeOnChangedListener(Runnable listener) {
        lease.removeChangeListener(listener);
    }

    // 池里仍被租用/留池的屏对应的会话（自检汇总用）
    public int admittedCount() {
        return lease.leasedCount();
    }

    private void sweep() {
        try {
            for (DisplaySession session : lease.sweep(this::canRecycle)) {
                AppLog.d(TAG, "回收超时虚拟屏 displayId=" + session.getDisplayId());
            }
        } catch (Throwable e) {
            AppLog.e(TAG, "虚拟屏超时回收失败", e);
        }
    }

    // 屏上还有正在运行的应用时不回收（否则会把正在出声的 App 一起杀掉）
    private boolean canRecycle(DisplaySession session) {
        if (session == null || !session.isUsable()) return true;
        IDisplayService service = DisplayCapability.displayService();
        if (service == null) return true;
        try {
            return service.topTaskId(session.getDisplayId()) <= 0;
        } catch (Throwable e) {
            return true;
        }
    }
}
