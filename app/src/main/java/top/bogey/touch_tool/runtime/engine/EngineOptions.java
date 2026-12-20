package top.bogey.touch_tool.runtime.engine;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.runtime.adapter.FixedLayout;
import top.bogey.touch_tool.runtime.engine.TaskSnapshot.Program;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCompiler;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustFrames;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;

/** 仅在运行入口读取开关。默认保持 Java，压测可分别关闭版本复用和轻量上下文。 */
public final class EngineOptions {
    private static final long CACHE_BYTES = 16L * 1024 * 1024;

    private static final AtomicLong LEASED_BYTES = new AtomicLong();
    static final AtomicLong LAYOUT_HITS = new AtomicLong();

    // 仅在只读槽位、完整载荷以及原生计划共同复用时计数。
    public static long layoutHits() { return LAYOUT_HITS.get(); }

    private EngineOptions() { }

    // 每套开关独占一个缓存。TTD1 中 Java 引用只记槽号，故还需比较实际解析出的跨任务出口表。
    record Version(Program payload, String entry, long[] frames, int first, int semantics,
                   RustCapabilities capabilities, FixedLayout layout) {
        // 协议与能力按本次原生库实际公布的集合绑定，Java 编码和适配行为变更时更新语义号。
        private static final int SEMANTICS = 7;

        Version(Program payload, String entry, long[] frames, int first) {
            this(payload, entry, frames, first, SEMANTICS, RustCore.capabilities(), null);
        }

        Version(Program payload, String entry, long[] frames, int first, int semantics, RustCapabilities capabilities) {
            this(payload, entry, frames, first, semantics, capabilities, null);
        }

        Version(Program payload, String entry, long[] frames, int first, FixedLayout layout) {
            this(payload, entry, frames, first, SEMANTICS, RustCore.capabilities(), layout);
        }

        boolean same(Version other) {
            return semantics == other.semantics && capabilities.equals(other.capabilities)
                    && (layout == null) == (other.layout == null)
                    && first == other.first && entry.equals(other.entry)
                    && Arrays.equals(frames, other.frames) && payload.same(other.payload);
        }
    }

    static final class Plan implements PlanCache.Plan {
        final RustHandle handle;
        final DelayGraph graph;
        private final long retained;

        private Plan(RustHandle handle, DelayGraph graph, boolean frames) {
            this.handle = handle;
            this.graph = graph;
            retained = frames ? RustFrames.retainedBytes(handle)
                    : Math.addExact(graph == null ? 0 : graph.retainedBytes(), RustCompiler.retainedBytes(handle));
        }

        // 仅成功构造的计划转交给缓存。读取重量失败也要归还刚创建的句柄。
        static Plan compile(Version version, DelayGraph graph) {
            long start = System.nanoTime();
            EngineDiagnostics.COMPILES.incrementAndGet();
            try {
                boolean frames = version.frames != null;
                RustHandle handle = frames ? RustFrames.compile(version.frames, version.first) : version.payload.compile();
                try {
                    return new Plan(handle, graph, frames);
                } catch (Throwable failure) {
                    handle.close();
                    throw failure;
                }
            } finally {
                EngineDiagnostics.COMPILE_NS.addAndGet(System.nanoTime() - start);
            }
        }

        @Override public long retainedBytes() { return retained; }
        @Override public void close() { handle.close(); }
    }

    private static final PlanCache.Versions<Version> VERSIONS = new PlanCache.Versions<>() {
        @Override public boolean equivalent(Version stored, Version requested) {
            return stored.same(requested);
        }
        @Override public long retainedBytes(Version version) {
            return version.payload.size() + 256L + 2L * version.entry.length()
                    + (version.frames == null ? 0 : Long.BYTES * (long) version.frames.length)
                    + (version.layout == null ? 0 : version.layout.retainedBytes());
        }
    };

    public enum Feature {
        RUST_DATA, RUST_COMPILER, RUST_PLAN_CACHE, RUST_VM, RUST_COMPUTE, RUST_CONTEXT, RUST_COMPLEX_TASK,
        RUST_FRAME_PLAN_CACHE
    }

    record Mode(boolean isolated, boolean compute, boolean complex, boolean fixedFrameCopy,
                boolean fixedLayout, TaskSnapshot.FrameEncoder frameEncoder,
                PlanCache<Version, Plan> plans) { }
    private static volatile Mode current;

    static Mode mode() { return current; }
    public static boolean enabled() { return current != null; }

    public static void configure(boolean enabled) { configure(enabled, true, true); }

    // 保持压测原有入口。关闭轻量上下文时，顺序链可借用 Java 整任务副本。
    public static void configure(boolean enabled, boolean cache, boolean isolated) {
        EnumSet<Feature> features = enabled ? EnumSet.allOf(Feature.class) : EnumSet.noneOf(Feature.class);
        // 控制帧的快照开销需要单独对照，常规开发开关只开启顺序链和计算计划缓存。
        features.remove(Feature.RUST_FRAME_PLAN_CACHE);
        if (!cache) features.remove(Feature.RUST_PLAN_CACHE);
        if (!isolated) features.remove(Feature.RUST_CONTEXT);
        configure(features);
    }

    // 只对后续启动生效。基础能力缺一即关闭，计算、复杂任务可分别关闭，两者均依赖独立上下文。
    public static void configure(EnumSet<Feature> requested) {
        configure(requested, false);
    }

    // 固定小图副本只供隔离压测，显式要求帧计划缓存。启用全部 Feature 仍保留常规副本。
    public static void configure(EnumSet<Feature> requested, boolean fixedFrameCopy) {
        configure(requested, fixedFrameCopy, false);
    }

    // 仅在专用试验中使用只读槽位。与树副本试验互斥，常规开发配置始终关闭。
    public static void configureFrameLayout(EnumSet<Feature> requested) {
        configure(requested, false, true);
    }

    private static void configure(EnumSet<Feature> requested, boolean fixedFrameCopy, boolean fixedLayout) {
        EnumSet<Feature> features = requested.clone();
        boolean enabled = features.contains(Feature.RUST_DATA) && features.contains(Feature.RUST_COMPILER)
                && features.contains(Feature.RUST_VM);
        boolean isolated = features.contains(Feature.RUST_CONTEXT);
        boolean compute = isolated && features.contains(Feature.RUST_COMPUTE);
        boolean complex = isolated && features.contains(Feature.RUST_COMPLEX_TASK);
        long capacity = features.contains(Feature.RUST_PLAN_CACHE) ? CACHE_BYTES : 0;
        boolean frames = complex && capacity > 0 && features.contains(Feature.RUST_FRAME_PLAN_CACHE);
        Mode old;
        synchronized (EngineOptions.class) {
            old = current;
            current = enabled ? new Mode(isolated, compute, complex, frames && fixedFrameCopy,
                    frames && fixedLayout, frames ? new TaskSnapshot.FrameEncoder() : null,
                    new PlanCache<>(capacity, VERSIONS, LEASED_BYTES)) : null;
        }
        if (old != null) {
            if (old.frameEncoder != null) old.frameEncoder.clear();
            old.plans.close();
        }
    }

    // 删除任务和系统内存回收均在缓存锁外释放句柄。
    public static void invalidate(String taskId) {
        Mode mode = current;
        if (mode != null) mode.plans.invalidate(taskId);
    }

    public static void trim() {
        Mode mode = current;
        if (mode != null) {
            if (mode.frameEncoder != null) mode.frameEncoder.clear();
            mode.plans.clear();
        }
    }

    // 单独报告已淘汰但仍有实例借用的计划，跨开关切换统计，和缓存占用不重复。
    public static long leasedBytes() { return LEASED_BYTES.get(); }

    static long cachedBytes() {
        Mode mode = current;
        return mode == null ? 0 : mode.plans.cachedBytes();
    }
}
