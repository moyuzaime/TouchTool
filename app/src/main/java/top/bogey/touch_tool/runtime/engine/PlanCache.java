package top.bogey.touch_tool.runtime.engine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** 每个任务只保留一个可再次借用的版本。运行中的旧版本由租约持有到最后一次归还。 */
final class PlanCache<V, P extends PlanCache.Plan> implements AutoCloseable {
    interface Plan extends AutoCloseable {
        long retainedBytes();
        @Override void close();
    }

    interface Compiler<V, P> {
        P compile(V version);
    }

    interface Versions<V> {
        boolean equivalent(V stored, V requested);
        long retainedBytes(V version);
    }

    private static final class Entry<V, P extends Plan> {
        final V version;
        final P plan;
        final long bytes;
        int runs;
        boolean cached;

        Entry(V version, P plan, long bytes) {
            this.version = version;
            this.plan = plan;
            this.bytes = bytes;
        }
    }

    final class Lease implements AutoCloseable {
        private Entry<V, P> entry;
        private final boolean reused;

        private Lease(Entry<V, P> entry, boolean reused) {
            this.entry = entry;
            this.reused = reused;
            if (entry.runs++ == 0 && !entry.cached) leasedBytes.addAndGet(entry.bytes);
        }

        boolean reused() { return reused; }

        // 只能在当前实例的调度线程中借用，外部停止只发信号。
        P plan() {
            synchronized (PlanCache.this) {
                if (entry == null) throw new IllegalStateException("执行计划已归还");
                return entry.plan;
            }
        }

        @Override public void close() {
            P dispose = null;
            synchronized (PlanCache.this) {
                if (entry == null) return;
                if (--entry.runs == 0 && !entry.cached) {
                    leasedBytes.addAndGet(-entry.bytes);
                    dispose = entry.plan;
                }
                entry = null;
            }
            if (dispose != null) dispose.close();
        }
    }

    private final LinkedHashMap<String, Entry<V, P>> cache = new LinkedHashMap<>(16, .75f, true);
    private final long budget;
    private final Versions<V> versions;
    private long bytes;
    // 同任务最近一次尚未完成的编译。新请求、清理或删除都能撤销旧请求的发布资格。
    private final Map<String, Object> pending = new HashMap<>();
    private final AtomicLong leasedBytes;
    private boolean closed;

    PlanCache(long budget, Versions<V> versions) {
        this(budget, versions, new AtomicLong());
    }

    PlanCache(long budget, Versions<V> versions, AtomicLong leasedBytes) {
        this.leasedBytes = leasedBytes;
        if (budget < 0) throw new IllegalArgumentException("计划预算不能为负");
        this.budget = budget;
        this.versions = versions;
    }

    // 编译不占用登记表锁，返回后重新检查版本。并发完成的重复计划只关闭多余的一份。
    Lease acquire(String task, V version, Compiler<V, P> compiler) {
        Object token;
        synchronized (this) {
            if (closed) throw new IllegalStateException("计划缓存已关闭");
            Entry<V, P> observed = cache.get(task);
            if (observed != null && versions.equivalent(observed.version, version)) {
                pending.remove(task);
                return new Lease(observed, true);
            }
            token = new Object();
            pending.put(task, token);
        }
        P plan = null;
        Lease lease;
        List<P> dispose = new ArrayList<>();
        try {
            plan = compiler.compile(version);
            long weight = plan.retainedBytes();
            long metadata = versions.retainedBytes(version);
            if (weight <= 0 || metadata < 0) throw new IllegalArgumentException("计划大小无效");
            Entry<V, P> entry = new Entry<>(version, plan, Math.addExact(weight, metadata));
            synchronized (this) {
                Entry<V, P> now = cache.get(task);
                if (now != null && versions.equivalent(now.version, version)) {
                    dispose.add(plan);
                    lease = new Lease(now, true);
                } else {
                    // 清理或新版本提交后，已开始的编译仅供当前实例使用，不再发布。
                    if (!closed && pending.get(task) == token) publish(task, entry, dispose);
                    lease = new Lease(entry, false);
                }
            }
        } catch (RuntimeException | Error failure) {
            if (plan != null) plan.close();
            throw failure;
        } finally {
            synchronized (this) { pending.remove(task, token); }
        }
        try {
            release(dispose);
            return lease;
        } catch (RuntimeException | Error failure) {
            // 淘汰旧句柄抛错时，本次尚未交给调用者的租约也要归还。
            lease.close();
            throw failure;
        }
    }

    // 在登记锁内替换同一任务的旧版本，按访问顺序腾出共用预算。
    private void publish(String task, Entry<V, P> entry, List<P> dispose) {
        Entry<V, P> old = cache.remove(task);
        if (old != null) retire(old, dispose);
        if (entry.bytes > budget) return;
        Iterator<Map.Entry<String, Entry<V, P>>> entries = cache.entrySet().iterator();
        while (bytes > budget - entry.bytes && entries.hasNext()) {
            retire(entries.next().getValue(), dispose);
            entries.remove();
        }
        entry.cached = true;
        cache.put(task, entry);
        bytes += entry.bytes;
    }

    // 单个句柄释放失败也要继续回收本批其余句柄。
    private void release(List<P> plans) {
        RuntimeException error = null;
        for (P plan : plans) {
            try {
                plan.close();
            } catch (RuntimeException failure) {
                if (error == null) error = failure;
                else if (failure != error) error.addSuppressed(failure);
            }
        }
        if (error != null) throw error;
    }

    // 移出缓存后不再可借用，仍在运行的实例继续拥有原计划。
    private void retire(Entry<V, P> entry, List<P> dispose) {
        entry.cached = false;
        bytes -= entry.bytes;
        if (entry.runs == 0) dispose.add(entry.plan);
        else leasedBytes.addAndGet(entry.bytes);
    }

    synchronized long cachedBytes() { return bytes; }

    // 新帧请求即使随后回退也取代早先编译的发布资格。只返回只读版本，不借用原生句柄。
    synchronized V beginFrameLookup(String task) {
        pending.remove(task);
        Entry<V, P> entry = cache.get(task);
        return entry == null ? null : entry.version;
    }

    // 退出受限图时只淘汰本次观察到的版本。不能误伤并发发布或仍在编译中的新图。
    void discardHint(String task, V hint) {
        List<P> dispose = new ArrayList<>(1);
        synchronized (this) {
            Entry<V, P> current = cache.get(task);
            if (current == null || current.version != hint) return;
            cache.remove(task);
            retire(current, dispose);
        }
        release(dispose);
    }

    void invalidate(String task) {
        List<P> dispose = new ArrayList<>();
        synchronized (this) {
            pending.remove(task);
            Entry<V, P> entry = cache.remove(task);
            if (entry != null) retire(entry, dispose);
        }
        release(dispose);
    }

    // 内存回收可以随时清表。资源关闭只在锁外执行。
    void clear() {
        List<P> dispose = new ArrayList<>();
        synchronized (this) {
            pending.clear();
            for (Entry<V, P> entry : cache.values()) retire(entry, dispose);
            cache.clear();
        }
        release(dispose);
    }

    @Override public void close() {
        synchronized (this) { closed = true; }
        clear();
    }
}
