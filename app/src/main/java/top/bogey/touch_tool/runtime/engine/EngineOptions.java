package top.bogey.touch_tool.runtime.engine;

import top.bogey.touch_tool.runtime.engine.TaskSnapshot.Program;
import top.bogey.touch_tool.runtime.nativecore.RustCompiler;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;

/** 仅在运行入口读取开关。默认保持 Java，压测可分别关闭版本复用和轻量上下文。 */
public final class EngineOptions {
    private static final long CACHE_BYTES = 16L * 1024 * 1024;

    private EngineOptions() { }

    static final class Plan implements PlanCache.Plan {
        final RustHandle handle;
        final DelayGraph graph;
        private final long retained;

        private Plan(RustHandle handle, DelayGraph graph) {
            this.handle = handle;
            this.graph = graph;
            retained = Math.addExact(graph == null ? 0 : graph.retainedBytes(), RustCompiler.retainedBytes(handle));
        }

        // 仅成功构造的计划转交给缓存。读取重量失败也要归还刚创建的句柄。
        static Plan compile(Program payload, DelayGraph graph) {
            long start = System.nanoTime();
            EngineDiagnostics.COMPILES.incrementAndGet();
            try {
                RustHandle handle = payload.compile();
                try {
                    return new Plan(handle, graph);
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

    private static final PlanCache.Versions<Program> VERSIONS = new PlanCache.Versions<>() {
        @Override public boolean equivalent(Program stored, Program requested) {
            return stored.same(requested);
        }
        @Override public long retainedBytes(Program payload) { return payload.size() + 256L; }
    };

    record Mode(boolean isolated, PlanCache<Program, Plan> plans) { }
    private static volatile Mode current;

    static Mode mode() { return current; }
    public static boolean enabled() { return current != null; }

    public static void configure(boolean enabled) { configure(enabled, true, true); }

    // 禁用复用时以零容量借出一次性计划。正在运行的实例始终由租约决定释放时间。
    public static void configure(boolean enabled, boolean cache, boolean isolated) {
        Mode old;
        synchronized (EngineOptions.class) {
            old = current;
            current = enabled ? new Mode(isolated, new PlanCache<>(cache ? CACHE_BYTES : 0, VERSIONS)) : null;
        }
        if (old != null) old.plans.close();
    }

    // 删除任务和系统内存回收均在缓存锁外释放句柄。
    public static void invalidate(String taskId) {
        Mode mode = current;
        if (mode != null) mode.plans.invalidate(taskId);
    }

    public static void trim() {
        Mode mode = current;
        if (mode != null) mode.plans.clear();
    }

    static long cachedBytes() {
        Mode mode = current;
        return mode == null ? 0 : mode.plans.cachedBytes();
    }
}
