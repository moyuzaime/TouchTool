package top.bogey.touch_tool.service.display;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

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
    private final Map<String, DisplayKeepAlivePolicy> policies = new ConcurrentHashMap<>();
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
                DisplayKeepAlivePolicy policy = policies.getOrDefault(key, DisplayKeepAlivePolicy.destroy());
                Integer preset = flagsPresets.get(key);
                int[] main = DisplaySession.mainMetrics();
                try {
                    return DisplaySession.create(service, profile,
                            preset == null ? DisplayFlags.PRESET_DEFAULT : preset,
                            policy, main[0], main[1], main[2]);
                } catch (Throwable e) {
                    AppLog.e(TAG, "池化建屏失败，回退主屏", e);
                    return null;
                }
            }

            @Override
            public void destroy(String key, DisplaySession value) {
                try {
                    value.release();
                } catch (Throwable e) {
                    AppLog.e(TAG, "释放池化虚拟屏失败", e);
                }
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

    // 申请（A2）：命中复用 / 未命中新建；达到上限返回 null，由调用方回退主屏
    public Leased acquire(DisplayProfile profile, int flagsPreset, DisplayKeepAlivePolicy policy) {
        DisplayProfile safeProfile = profile == null ? DisplayProfile.followMain() : profile;
        DisplayKeepAlivePolicy safePolicy = policy == null ? DisplayKeepAlivePolicy.destroy() : policy;
        int[] main = DisplaySession.mainMetrics();
        int preset = DisplayFlags.clampPreset(flagsPreset);
        String key = safeProfile.poolKey(main[0], main[1], main[2], preset,
                safePolicy.destroyContentOnRemoval());
        profiles.put(key, safeProfile);
        flagsPresets.put(key, preset);
        policies.put(key, safePolicy);
        // 新进程第一次取屏前对账，清理上一进程残留的旧屏（失败不阻止本次建屏）
        DisplayBootstrap.ensureClean(DisplayCapability.displayService());
        lease.setMax(maxScreens());
        DisplayLease.Lease<DisplaySession> item = lease.acquire(key,
                session -> session != null && session.isUsable() && DisplayCapability.hasDisplayService());
        if (item == null) {
            AppLog.e(TAG, "虚拟屏数量已达上限 " + maxScreens() + "，回退主屏：" + key);
            return null;
        }
        if (item.reused) AppLog.d(TAG, "复用已有虚拟屏 displayId=" + item.value.getDisplayId());
        return new Leased(key, item.value, safePolicy);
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

    // 立即销毁某次租借对应的屏（失效重建/一键释放）
    public void destroy(String key) {
        lease.destroy(key);
    }

    public void destroyAll() {
        lease.destroyAll();
        profiles.clear();
        flagsPresets.clear();
        policies.clear();
    }

    public int size() {
        return lease.size();
    }

    public int max() {
        return lease.max();
    }

    // 池里仍被租用/留池的屏对应的会话（自检汇总用）
    public int admittedCount() {
        return lease.leasedCount();
    }

    private void sweep() {
        try {
            for (DisplaySession session : lease.sweep()) {
                AppLog.d(TAG, "回收超时虚拟屏 displayId=" + session.getDisplayId());
            }
        } catch (Throwable e) {
            AppLog.e(TAG, "虚拟屏超时回收失败", e);
        }
    }
}
