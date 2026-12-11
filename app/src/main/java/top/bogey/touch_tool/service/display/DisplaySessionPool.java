package top.bogey.touch_tool.service.display;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.utils.AppLog;

// 屏池（A2/G1）：把「每任务一块屏」升级为可租借资源。
// - 相同建屏参数的任务复用同一块屏（引用计数）；
// - 释放策略由 A3 决定：销毁 / 保留到空闲 / 保留指定分钟；
// - 并发上限可配置（默认 3），超限由调用方回退主屏并记原因；
// - 定时 sweep 回收超时未再申请的屏。
public final class DisplaySessionPool {
    private static final String TAG = "虚拟屏";
    private static final long SWEEP_INTERVAL_MS = 30_000;
    private static volatile DisplaySessionPool instance;

    // 一次租借：调用方持有 key/session/policy，归还时原样交回
    public static final class Leased {
        public final String key;
        public final DisplaySession session;
        public final DisplayKeepAlivePolicy policy;

        Leased(String key, DisplaySession session, DisplayKeepAlivePolicy policy) {
            this.key = key;
            this.session = session;
            this.policy = policy;
        }

        public int getDisplayId() {
            return session.getDisplayId();
        }
    }

    private final DisplayLease<DisplaySession> lease;
    private final Map<String, DisplayProfile> profiles = new ConcurrentHashMap<>();
    private final Map<String, Integer> flagsPresets = new ConcurrentHashMap<>();
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "display-lease-sweeper");
        thread.setDaemon(true);
        return thread;
    });

    private DisplaySessionPool() {
        lease = new DisplayLease<>(maxScreens(), new DisplayLease.Factory<>() {
            @Override
            public DisplaySession create(String key) {
                DisplayProfile profile = profiles.get(key);
                if (profile == null) return null;
                IDisplayService service = DisplayCapability.displayService();
                if (service == null) return null;
                Integer preset = flagsPresets.get(key);
                int[] main = DisplaySession.mainMetrics();
                try {
                    // 建屏一律带 DESTROY_CONTENT_ON_REMOVAL：留池只是「不释放」，
                    // 真释放时屏上 App 必须跟着走，否则任务窗口会掉回主屏变成「第二块屏/小窗」
                    DisplaySession session = DisplaySession.create(service, profile,
                            preset == null ? DisplayFlags.PRESET_DEFAULT : preset,
                            DisplayKeepAlivePolicy.destroy(), main[0], main[1], main[2]);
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
                try {
                    AppLog.d(TAG, "释放虚拟屏 displayId=" + value.getDisplayId() + "，参数 "
                            + value.getProfile().label());
                    value.release();
                } catch (Throwable e) {
                    AppLog.e(TAG, "释放池化虚拟屏失败", e);
                }
                DisplayBootstrap.logInventory("释放后");
            }
        }, System::currentTimeMillis);
        sweeper.scheduleWithFixedDelay(this::sweep, SWEEP_INTERVAL_MS, SWEEP_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    public static DisplaySessionPool getInstance() {
        synchronized (DisplaySessionPool.class) {
            if (instance == null) instance = new DisplaySessionPool();
            return instance;
        }
    }

    public static int maxScreens() {
        try {
            int max = SettingSaver.TASK_DISPLAY_MAX_SCREENS.get();
            return Math.max(1, Math.min(8, max <= 0 ? 3 : max));
        } catch (Throwable e) {
            return 3;
        }
    }

    // 申请（A2/单屏约束）：池里已有活屏就直接复用（参数不同也复用并记日志），
    // 只有池里一块都没有时才按参数建屏 —— 这样同一时刻最多只有一块虚拟屏。
    public Leased acquire(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy) {
        DisplayProfile safeProfile = profile == null ? DisplayProfile.followMain() : profile;
        DisplayKeepAlivePolicy safePolicy = policy == null ? DisplayKeepAlivePolicy.destroy() : policy;
        int preset = DisplayFlags.clampPreset(flagsPreset);
        String key = safeProfile.poolKey(preset);
        profiles.put(key, safeProfile);
        flagsPresets.put(key, preset);
        // 新进程第一次取屏前对账，清理上一进程残留的旧屏（失败不阻止本次建屏）
        DisplayBootstrap.ensureClean(DisplayCapability.displayService());
        lease.setMax(maxScreens());
        Predicate<DisplaySession> alive = DisplaySessionPool::isAlive;
        DisplayLease.Lease<DisplaySession> item = lease.acquireAny(alive);
        if (item == null) item = lease.acquire(key, alive);
        if (item == null && lease.evictIdle()) {
            // 上限被「空闲留池」的屏占满：先回收一块再试一次
            item = lease.acquire(key, alive);
        }
        if (item == null) {
            AppLog.e(TAG, "虚拟屏数量已达上限 " + maxScreens() + "，回退主屏：" + key);
            return null;
        }
        if (item.reused) {
            AppLog.d(TAG, "复用虚拟屏 displayId=" + item.value.getDisplayId()
                    + "（实际参数 " + item.value.getProfile().label() + "，本次请求 " + safeProfile.label()
                    + "，" + safePolicy.label() + "）");
        }
        return new Leased(item.key, item.value, safePolicy);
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

    // 归还（A3）：按策略销毁或留池；返回是否已销毁
    public boolean release(Leased leased) {
        if (leased == null) return false;
        DisplayLease.Lease<DisplaySession> item = new DisplayLease.Lease<>(leased.key, leased.session, false);
        boolean destroyed = lease.release(item, leased.policy.leasePolicy(), leased.policy.getMinutes());
        if (!destroyed) {
            AppLog.d(TAG, "虚拟屏留池 displayId=" + leased.session.getDisplayId()
                    + "（" + leased.policy.label() + "）");
        }
        return destroyed;
    }

    // 归还但强制保留：任务结束时屏上还有应用在跑，改成「保留到空闲」让应用继续运行/继续出声
    public boolean releaseKeeping(Leased leased) {
        if (leased == null) return false;
        DisplayLease.Lease<DisplaySession> item =
                new DisplayLease.Lease<>(leased.key, leased.session, false);
        boolean destroyed = lease.release(item, DisplayLease.POLICY_KEEP_UNTIL_IDLE, 0);
        if (!destroyed) {
            AppLog.d(TAG, "虚拟屏留池（应用仍在屏上） displayId=" + leased.session.getDisplayId());
        }
        return destroyed;
    }

    // 立即销毁某次租借对应的屏（失效重建/一键释放）
    public void destroy(String key) {
        lease.destroy(key);
    }

    public void destroyAll() {
        lease.destroyAll();
        profiles.clear();
        flagsPresets.clear();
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
