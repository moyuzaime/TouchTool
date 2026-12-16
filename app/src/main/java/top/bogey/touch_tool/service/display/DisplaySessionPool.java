package top.bogey.touch_tool.service.display;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.utils.AppLog;

// 每块屏只允许一个控制租约。UI 通过按屏号排序的快照读取状态，不等待建屏和特权调用。
public final class DisplaySessionPool {
    private static final String TAG = "虚拟屏";
    private static final long SWEEP_INTERVAL_MS = 30_000;
    private static final int MAX_SCREENS = 3;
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
            super("虚拟屏已达并发上限（" + MAX_SCREENS + " 块）");
        }
    }

    private final DisplayLease<DisplaySession> lease;
    private DisplayProfile requestedProfile;
    private int requestedPreset;
    private final ConcurrentSkipListMap<Integer, Target> targets = new ConcurrentSkipListMap<>();

    // 每次控制权变更都产生新对象。选择列表和预览按对象身份核对，防止同屏复用后串到别的任务。
    public record Target(DisplaySession session, Leased controller, String taskTitle) {
        public boolean controlled() {
            return controller != null;
        }
    }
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
                targets.remove(value.getDisplayId());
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
        return acquireControl(profile, flagsPreset, policy, DisplayBootstrap.epoch(), true);
    }

    // 蓝图托管只使用新建的非销毁屏，不接手任务留下的屏。
    Leased acquireManaged(int preset, String taskTitle) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (lease.size() >= MAX_SCREENS || lease.peek("managed") != null) throw new BusyException();
            requestedProfile = DisplayProfile.followMain();
            requestedPreset = DisplayFlags.clampPreset(preset);
            DisplayBootstrap.ensureClean(DisplayCapability.displayService());
            DisplayLease.Lease<DisplaySession> item = lease.acquire("managed", DisplaySessionPool::isAlive);
            if (item == null) return null;
            return control(item, DisplayKeepAlivePolicy.destroy(), taskTitle);
        }
    }

    // 任务需要独占控制，悬浮窗在已有控制者时可以降为只读预览。
    public Leased acquireControl(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy,
                                 long epoch, boolean allowMirror) {
        return acquireControl(profile, flagsPreset, policy, epoch, allowMirror, null);
    }

    // 每个根运行独占一块屏；镜像只增加原屏引用，不改变控制者。
    public Leased acquireControl(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy,
                                 long epoch, boolean allowMirror, String taskTitle) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (epoch != DisplayBootstrap.epoch()) return null;
            if (allowMirror) {
                var mirror = lease.acquireAny(session -> isAlive(session) && isControlled(session));
                if (mirror != null) return new Leased(mirror, DisplayKeepAlivePolicy.destroy(), false);
            }
            requestedProfile = profile == null ? DisplayProfile.followMain() : profile;
            requestedPreset = DisplayFlags.clampPreset(flagsPreset);
            DisplayBootstrap.ensureClean(DisplayCapability.displayService());
            DisplayLease.Lease<DisplaySession> item = lease.acquireExclusive(
                    requestedProfile.poolKey(requestedPreset), DisplaySessionPool::isAlive);
            if (item == null && lease.size() >= MAX_SCREENS) throw new BusyException();
            if (item == null) return null;
            if (item.reused) {
                AppLog.d(TAG, "复用虚拟屏 displayId=" + item.value.getDisplayId()
                        + "（实际参数 " + item.value.getProfile().label() + "，本次请求 "
                        + requestedProfile.label() + "）");
            }
            return control(item, policy, taskTitle);
        }
    }

    // 只读窗口只允许绑定用户选中的原会话，选中后屏被释放时不另建屏。
    public Leased acquireMirror(Target target, long epoch) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (epoch != DisplayBootstrap.epoch() || !isCurrent(target)) return null;
            var item = lease.acquireAny(session -> session == target.session() && isAlive(session));
            return item == null ? null : new Leased(item, DisplayKeepAlivePolicy.destroy(), false);
        }
    }

    // 召回只接手快照中的原留池屏。查栈期间发生过复用或释放时，不另建屏也不抢占新控制者。
    public Leased acquireRetained(Target target, long epoch) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (epoch != DisplayBootstrap.epoch() || !isCurrent(target) || target.controlled()) return null;
            var item = lease.acquireAny(session -> session == target.session() && isAlive(session));
            return item == null ? null : control(item, DisplayKeepAlivePolicy.destroy(), target.taskTitle());
        }
    }

    // 发布控制者时仅保存标题，不长期持有任务对象。
    private Leased control(DisplayLease.Lease<DisplaySession> item, DisplayKeepAlivePolicy policy, String title) {
        Leased owner = new Leased(item, policy == null ? DisplayKeepAlivePolicy.destroy() : policy, true);
        targets.put(owner.getDisplayId(), new Target(item.value, owner, title));
        return owner;
    }

    // 会话是否还能用：已释放/被标记失效/特权通道断开都不算
    private static boolean isAlive(DisplaySession session) {
        return session != null && session.isUsable() && DisplayCapability.hasDisplayService();
    }

    // 只用于判断进程中是否还有在用的屏。
    public DisplaySession peekLive() {
        return lease.peekLeased(DisplaySessionPool::isAlive);
    }

    public boolean hasLiveLease() {
        return peekLive() != null;
    }

    // 可选目标包含留池屏，不把失效会话交给界面。
    public List<Target> targets() {
        List<Target> result = new ArrayList<>();
        for (Target target : targets.values()) {
            if (target.session().isUsable()) result.add(target);
        }
        return result;
    }

    // 控制权变化后，旧条目立即失效。
    public boolean isCurrent(Target target) {
        return target != null && target.session().isUsable()
                && targets.get(target.session().getDisplayId()) == target;
    }

    // 主屏接管按运行绑定的屏号查找，不能使用其他任务的画面。
    public DisplaySession sessionFor(int displayId) {
        Target target = targets.get(displayId);
        return isCurrent(target) ? target.session() : null;
    }

    // 只有一个可用目标时才有无歧义的默认屏。
    public DisplaySession currentSession() {
        List<Target> available = targets();
        return available.size() == 1 ? available.get(0).session() : null;
    }

    public boolean isControlled(DisplaySession session) {
        Target target = session == null ? null : targets.get(session.getDisplayId());
        return target != null && target.session() == session && target.controlled();
    }

    // 同一块屏交给下个控制者后，旧租约的重复归还不得清掉新控制者。
    private boolean relinquish(Leased leased) {
        Target target = targets.get(leased.getDisplayId());
        if (target == null || target.controller() != leased) return false;
        targets.put(leased.getDisplayId(), new Target(leased.session, null, target.taskTitle()));
        return true;
    }

    // 归还（A3）：按策略销毁或留池；返回是否已销毁
    public boolean release(Leased leased) {
        if (leased == null) return false;
        return release(leased, leased.policy);
    }

    // 当前控制任务选择销毁时，结束同一会话的只读镜像与历史保留期限。
    public void releaseAfterTask(Leased leased) {
        if (leased == null) return;
        if (leased.policy.getMode() == DisplayKeepAlivePolicy.MODE_DESTROY && leased.controls) {
            destroyControlled(leased);
        } else {
            release(leased);
        }
    }

    // 原任务已到主屏时忽略旧保留期限，只销毁仍由本租约控制的源屏。
    public void destroyControlled(Leased leased) {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
            if (relinquish(leased) && lease.peek(leased.item.key) == leased.session) {
                lease.destroy(leased.item.key);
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
            relinquish(leased);
            if (!leased.session.isUsable() && lease.peek(leased.item.key) == leased.session) {
                return lease.destroy(leased.item.key);
            }
            return lease.release(leased.item, policy.leasePolicy(), policy.getMinutes());
        }
    }

    public void destroyAll() {
        synchronized (DisplayBootstrap.LIFECYCLE_LOCK) {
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
