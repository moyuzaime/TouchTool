package top.bogey.touch_tool.runtime.engine;

import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.runtime.adapter.FixedLayout;
import top.bogey.touch_tool.runtime.adapter.TaskFrames;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.runtime.nativecore.RustError;
import top.bogey.touch_tool.runtime.nativecore.RustFrames;
import top.bogey.touch_tool.runtime.nativecore.RustHandle;
import top.bogey.touch_tool.runtime.nativecore.RustVm;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

/** 每次任务启动在业务之前确定唯一执行路径。已选定的路径即使抛错也不重新启动。 */
public final class EngineSession implements AutoCloseable {
    private PlanCache<EngineOptions.Version, EngineOptions.Plan>.Lease lease;
    private RustHandle run;
    private TaskFrames frames;
    private DelayDispatch dispatch;
    private DelayContext context;
    private ComputeContext compute;
    private final boolean timed = RustCore.DIAGNOSTICS;
    private long executionStart;
    private boolean entered;
    private boolean closed;

    private EngineSession() { }

    // 无原生库、不支持的作用域、无效针脚或计划准备失败，均在发出 onStart 之前整体回退。
    public static EngineSession open(Task task, TaskRunnable runnable, StartAction entry) {
        EngineSession session = new EngineSession();
        EngineOptions.Mode mode = EngineOptions.mode();
        String reason = "";
        // 已提交的分支跟随原根任务，不能因关闭后续启动开关而重放到其它引擎。
        boolean branch = entry instanceof InnerStartAction inner && inner.getBranch() != null;
        if (mode != null || branch) {
            long begin = System.nanoTime();
            try {
                if (!branch) checkEntry(task, runnable, entry);
                if (!branch && mode.fixedLayout() && RustCore.capabilities().supports(RustCapabilities.FRAME_PLAN)) {
                    String taskId = task.getId();
                    var hint = mode.plans().beginFrameLookup(taskId);
                    try {
                        session.frames = TaskFrames.prepareLayout(task, runnable, entry, hint == null ? null : hint.layout(),
                                (copy, id, table, first, layout) ->
                                        session.startFrames(mode, copy, id, table, first, layout, hint));
                    } finally {
                        // 原图不再支持或预检拒绝时，旧版本只供在途实例使用。普通顺序计划不受影响。
                        if (session.lease == null && hint != null && hint.layout() != null)
                            mode.plans().discardHint(taskId, hint);
                    }
                } else if (branch || mode.complex()) {
                    session.frames = TaskFrames.prepare(task, runnable, entry,
                            (copy, id, table, first) -> session.startFrames(mode, copy, id, table, first, null, null),
                            !branch && mode.fixedFrameCopy());
                }
                if (session.frames == null) {
                    if (branch) throw new IllegalStateException("分支请求已失效");
                    session.prepare(task, runnable, entry, mode);
                }
            } catch (RuntimeException | LinkageError failure) {
                session.release();
                if (branch) throw failure;
                EngineDiagnostics.FALLBACK.incrementAndGet();
                reason = failure instanceof Rejected || failure instanceof RustError
                        ? failure.getMessage() : failure.getClass().getSimpleName();
                EngineDiagnostics.fallback = reason;
            } finally {
                EngineDiagnostics.PREPARE_NS.addAndGet(System.nanoTime() - begin);
            }
        }
        EngineDiagnostics.Path path = session.frames != null ? EngineDiagnostics.Path.RUST_FRAMES
                : session.compute != null ? EngineDiagnostics.Path.RUST_COMPUTE
                : session.run != null ? EngineDiagnostics.Path.RUST_VM
                : mode != null ? EngineDiagnostics.Path.JAVA_FALLBACK : EngineDiagnostics.Path.JAVA;
        runnable.recordExecutionPath(path, reason);
        if (session.run == null && session.frames == null) EngineDiagnostics.JAVA.incrementAndGet();
        else {
            runnable.setRustLogSource(true);
            EngineDiagnostics.NATIVE.incrementAndGet();
        }
        EngineDiagnostics.ACTIVE.incrementAndGet();
        if (session.timed) session.executionStart = System.nanoTime();
        return session;
    }

    // 只允许记录由适配层构造的原因，避免泄漏来自任务或业务调用的异常正文。
    public static final class Rejected extends IllegalArgumentException {
        public Rejected(String message) { super(message); }
    }

    // 允许从同 ID 的存档入口重新绑定，拒绝缺失入口、错类入口及请求与入口不一致的启动。
    private static void checkEntry(Task task, TaskRunnable runnable, StartAction entry) {
        if (entry == null || entry.getClass() != ManualStartAction.class || runnable.getRoot() != runnable
                || runnable.getProgress() != 0) throw new Rejected("需要 Java 入口");
        StartAction requested = runnable.getStartAction();
        if (entry.getId() == null || requested == null || requested.getClass() != ManualStartAction.class
                || !entry.getId().equals(requested.getId())
                || !(task.getAction(entry.getId()) instanceof ManualStartAction current)
                || current.getClass() != ManualStartAction.class)
            throw new Rejected("手动入口无效 task=" + task.getId() + " action=" + entry.getId());
    }

    // 先按本次工作副本完成全部预检及参数同步，再借用只读控制计划。分支由父帧 fork，不另借计划。
    private RustHandle startFrames(EngineOptions.Mode mode, Task copy, String entry, long[] table, int first,
                                   FixedLayout layout, EngineOptions.Version hint) {
        if (mode.frameEncoder() == null || (mode.fixedLayout() && layout == null)
                || !RustCore.capabilities().supports(RustCapabilities.FRAME_PLAN)) {
            long begin = System.nanoTime();
            EngineDiagnostics.COMPILES.incrementAndGet();
            try {
                return RustFrames.open(table, first);
            } finally {
                EngineDiagnostics.COMPILE_NS.addAndGet(System.nanoTime() - begin);
            }
        }
        long capture = timed ? System.nanoTime() : 0;
        // 借用旧快照仅免除完全相同的合并分配，命中仍按本次实际的完整载荷、入口和控制表决定。
        boolean rebound = layout != null && hint != null && hint.layout() == layout;
        var program = mode.frameEncoder().capture(copy, rebound ? hint.payload() : null);
        var version = new EngineOptions.Version(program, entry, table, first, layout);
        if (timed) EngineDiagnostics.SNAPSHOT_NS.addAndGet(System.nanoTime() - capture);
        lease = mode.plans().acquire(copy.getId(), version, key -> EngineOptions.Plan.compile(key, null));
        if (lease.reused()) {
            EngineDiagnostics.HITS.incrementAndGet();
            if (rebound && program == hint.payload()) EngineOptions.LAYOUT_HITS.incrementAndGet();
        }
        long bind = timed ? System.nanoTime() : 0;
        try {
            return RustFrames.start(lease.plan().handle);
        } finally {
            if (timed) EngineDiagnostics.BIND_NS.addAndGet(System.nanoTime() - bind);
        }
    }

    private void prepare(Task task, TaskRunnable runnable, StartAction entry, EngineOptions.Mode mode) {
        if (!RustCore.capabilities().supports(RustCapabilities.COMPILER | RustCapabilities.VM | RustCapabilities.TICKET))
            throw new Rejected("原生编译或执行能力不可用");
        int start;
        if (task.getVariables().isEmpty()) {
            DelayGraph graph = DelayGraph.inspect(task, entry.getId());
            if (graph.adapters() && !mode.complex()) throw new Rejected("复杂任务开关已关闭");
            if (graph.adapters() && !RustCore.capabilities().supports(RustCapabilities.ADAPTERS))
                throw new Rejected("原生动作请求能力不可用");
            context = DelayContext.prepare(runnable, task, graph, mode.isolated());
            start = graph.start;
        } else {
            if (!mode.compute()) throw new Rejected("计算开关已关闭");
            if (!RustCore.capabilities().supports(RustCapabilities.COMPUTE)) throw new Rejected("原生计算不可用");
            ComputeContext.inspect(runnable, task);
            Task copy = task.newExecutionShell();
            task.getVariables().forEach(v -> copy.addVariable(v.copy()));
            task.getActions().forEach(a -> copy.addAction(a.copy()));
            start = copy.getActions().indexOf(copy.getAction(entry.getId()));
            context = new DelayContext(runnable, copy, start);
            compute = ComputeContext.inspect(runnable, copy);
        }
        long capture = timed ? System.nanoTime() : 0;
        TaskSnapshot snapshot = TaskSnapshot.capture(context.task, compute != null);
        if (timed) EngineDiagnostics.SNAPSHOT_NS.addAndGet(System.nanoTime() - capture);
        snapshot.requireResolved();
        // 只缓存独立的载荷和不可变表，不持有 Task、运行副本、入口回调或资源。
        try {
            var version = new EngineOptions.Version(snapshot.program(), entry.getId(), null, start);
            lease = mode.plans().acquire(task.getId(), version, program ->
                    EngineOptions.Plan.compile(program, compute == null ? DelayGraph.inspect(context.task, entry.getId()) : null));
        } catch (RustError error) {
            int a = error.actionIndex(), p = error.pinIndex();
            String action = a >= 0 && a < snapshot.actionCount() ? snapshot.actionId(a) : "-";
            String pin = p >= 0 && p < snapshot.pinCount() ? snapshot.pinId(p) : "-";
            throw new Rejected("module=touch-compiler task=" + task.getId() + " action=" + action
                    + " pin=" + pin + " code=" + error.code() + " " + error.getMessage());
        }
        if (lease.reused()) EngineDiagnostics.HITS.incrementAndGet();
        EngineOptions.Plan plan = lease.plan();
        if (compute == null) {
            if (plan.graph.start != start) throw new Rejected("入口已改变");
            dispatch = plan.graph.bind(context);
        }
        long bind = timed ? System.nanoTime() : 0;
        try {
            run = RustVm.start(plan.handle, start);
        } finally {
            if (timed) EngineDiagnostics.BIND_NS.addAndGet(System.nanoTime() - bind);
        }
    }

    // 返回 false 只可能发生在业务启动之前。之后所有异常交给 TaskRunnable 的统一日志和收尾。
    public boolean execute(BooleanResultCallback callback) {
        if (entered || closed) throw new IllegalStateException("任务会话已启动或关闭");
        entered = true;
        if (frames != null) {
            try {
                frames.execute(callback);
                return true;
            } catch (RuntimeException | LinkageError failure) {
                EngineDiagnostics.ERRORS.incrementAndGet();
                throw failure;
            } finally {
                EngineDiagnostics.STEPS.addAndGet(frames.steps());
                EngineDiagnostics.OPS.addAndGet(frames.ops());
            }
        }
        if (run == null) return false;
        try {
            context.begin(callback);
            RustVm.TraceReader traces = compute == null ? null
                    : new RustVm.TraceReader(run, (event, batch) -> compute.commit(context, event, batch));
            while (!(compute != null ? compute.done : dispatch.closed()) && !context.interrupted()) {
                int budget = context.budget();
                if (traces != null) {
                    traces.advance(budget);
                    continue;
                }
                RustVm.Event event = RustVm.advance(run, budget);
                DelayDispatch.Kind kind = switch (event.status()) {
                    case RustVm.YIELD -> DelayDispatch.Kind.YIELD;
                    case RustVm.WAIT -> DelayDispatch.Kind.WAIT;
                    case RustVm.REQUEST -> DelayDispatch.Kind.REQUEST;
                    case RustVm.END -> DelayDispatch.Kind.END;
                    case RustVm.STOPPED -> DelayDispatch.Kind.LIMIT;
                    default -> throw new IllegalStateException("顺序执行事件无效 status=" + event.status()
                            + " index=" + event.action());
                };
                dispatch.accept(kind, event.action(), event.value(), event.steps(), event.ops(), budget);
                if ((kind == DelayDispatch.Kind.WAIT || kind == DelayDispatch.Kind.REQUEST) && !dispatch.closed())
                    RustVm.resume(run, event.steps(), dispatch.next());
            }
            if (context.interrupted()) RustVm.signal(run, RustVm.STOP);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            EngineDiagnostics.ERRORS.incrementAndGet();
            String code = failure instanceof RustError error ? " code=" + error.code() : "";
            throw new IllegalStateException("原生任务异常 module=touch-runtime task=" + context.task.getId()
                    + " action=" + context.currentLocation() + code, failure);
        } finally {
            EngineDiagnostics.STEPS.addAndGet(compute == null ? dispatch.steps() : compute.steps);
            EngineDiagnostics.OPS.addAndGet(compute == null ? dispatch.ops() : compute.ops);
        }
    }

    // 先关闭运行，再归还只读计划。预检中任一步失败也使用相同的释放顺序。
    private void release() {
        try {
            if (frames != null) frames.close();
            if (run != null) run.close();
        } finally {
            frames = null;
            run = null;
            dispatch = null;
            context = null;
            compute = null;
            if (lease != null) lease.close();
            lease = null;
        }
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        if (timed) EngineDiagnostics.EXECUTION_NS.addAndGet(System.nanoTime() - executionStart);
        try {
            release();
        } finally {
            EngineDiagnostics.ACTIVE.decrementAndGet();
        }
    }
}
