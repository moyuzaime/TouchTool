package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import java.util.concurrent.ArrayBlockingQueue;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.logic.ParallelExecuteAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.action.start.InnerStartAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.service.MainAccessibilityService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.bean.action.app.MoveAppDisplayAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.AdapterRequest.Key;
import top.bogey.touch_tool.runtime.adapter.BusinessCall;
import top.bogey.touch_tool.runtime.adapter.BusinessCall.Completion;
import top.bogey.touch_tool.runtime.adapter.BusinessCall.Outcome;
import top.bogey.touch_tool.runtime.adapter.BusinessCall.Reply;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.TaskRunnable;

/** 同一注册动作在三种执行器上异步返回。用计数替代移动窗口，真实并发线程和原生帧。 */
public final class AsyncDispatchDeviceTest {
    private long handles;

    @Before public void setup() {
        Bench.require("engine");
        EngineOptions.configure(true);
        handles = RustCore.activeHandles();
    }

    @After public void cleanup() {
        EngineOptions.configure(false);
        assertEquals(handles, RustCore.activeHandles());
    }

    private record Token(AtomicInteger count) implements BusinessCall.Value {
        @Override public void close() { count.incrementAndGet(); }
    }

    private static final class Probe extends TaskRunnable {
        final top.bogey.touch_tool.service.ExecutionTrace capture = enableExecutionTrace(64);
        final AtomicLong clock = new AtomicLong();
        final AtomicInteger freed = new AtomicInteger(), finished = new AtomicInteger();
        final CountDownLatch submitted = new CountDownLatch(1);
        Key key;
        Completion sink;
        Thread owner;
        FutureTask<Void> future;
        volatile int writes, cancels;
        boolean wrongExit, failSubmit;
        String diagnostic;

        Probe(Task task) {
            this(task, (ManualStartAction) task.getActions().get(0));
        }

        Probe(Task task, StartAction start) {
            super(task, start);
            addListener(new ITaskListener() {
                @Override public void onFinish(TaskRunnable current) { finished.incrementAndGet(); }
            });
        }

        // 准备阶段不碰外部系统，提交之后才暴露只读标识与回执入口。
        @Override public BusinessCall<?> prepareBusiness(ExecuteAction action) {
            if (!(action instanceof MoveAppDisplayAction)) throw new AssertionError();
            return new BusinessCall<>(Token.class, TimeUnit.SECONDS.toNanos(15), clock::get) {
                @Override protected void submit(Key request, Completion completion) {
                    key = request;
                    sink = completion;
                    owner = Thread.currentThread();
                    submitted.countDown();
                    if (failSubmit) throw new SecurityException("private-test-token");
                }

                @Override protected Pin apply(Token value) {
                    assertSame(owner, Thread.currentThread());
                    writes++;
                    return wrongExit ? new MoveAppDisplayAction().getOutPin() : action.getOutPin();
                }

                @Override protected void cancel() { cancels++; }
            };
        }

        @Override public void addLog(String text) {
            if (text.contains("module=adapter") || text.contains("private-test-token")) diagnostic = text;
        }

        // 用真实运行收尾路径核对终态次数，禁止把任务内部捕获的错误当成功。
        void launch() throws Exception {
            future = new FutureTask<>(this, null);
            new Thread(future, "r16-dispatch").start();
            assertTrue(submitted.await(5, TimeUnit.SECONDS));
            assertNotSame(owner, Thread.currentThread());
        }

        boolean reply(Key identity) {
            return sink.deliver(identity, new Reply(Outcome.SUCCESS, new Token(freed)));
        }

        void verify(String path, int progress, int released) throws Exception {
            future.get(5, TimeUnit.SECONDS);
            assertTrue(isFinished());
            assertEquals(1, finished.get());
            assertEquals(getExecutionFallback(), path, getExecutionPath());
            if (path.equals("JAVA_FALLBACK")) assertEquals("需要 Java 入口", getExecutionFallback());
            assertEquals(progress, getProgress());
            assertEquals(released, freed.get());
            assertEquals(1, getBusinessCalls());
            assertEquals(0, capture.dropped());
            var pair = capture.snapshot().stream().filter(e -> e.request() != 0).toArray();
            assertEquals(2, pair.length);
            int index = 0;
            for (var e : capture.snapshot()) {
                if (e.request() == 0) continue;
                assertEquals(index++ == 0 ? "REQUEST" : "RETURN", e.kind().name());
                assertEquals(key.action(), e.action());
                assertEquals(key.sequence(), e.request());
                assertEquals(key.branch(), e.position().branch());
            }
            assertEquals(1, getConsumedResults() + getUnknownResults() + getFailedResults() + getCancelledResults());
            Bench.emit(new JSONObject().put("kind", "asyncRequest").put("path", path)
                    .put("step", key.step()).put("frame", key.frame()).put("submitted", getBusinessCalls())
                    .put("completed", getConsumedResults()).put("unknown", getUnknownResults())
                    .put("failed", getFailedResults()).put("cancelled", getCancelledResults())
                    .put("applied", writes).put("releases", released).put("finished", finished.get())
                    .put("progress", progress).put("waitNs", getBusinessWaitNanos()));
        }
    }

    // 动作后接独立的零延时。计入这一步才能证明真正恢复过控制流。
    private static Probe graph(boolean frames) throws Exception {
        Task task = Bench.chain(0, false);
        Pin out = ((ManualStartAction) task.getActions().get(0)).getExecutePin();
        if (frames) {
            IfConditionAction branch = new IfConditionAction();
            branch.getPins().get(2).setValue(new PinBoolean(true));
            task.addAction(branch);
            out.mutualAddLink(task, branch.getInPin());
            out = branch.getOutPin();
        }
        MoveAppDisplayAction move = new MoveAppDisplayAction();
        DelayAction done = new DelayAction();
        done.getDelay().setValue(new PinValueArea(0, 0));
        task.addAction(move);
        task.addAction(done);
        out.mutualAddLink(task, move.getInPin());
        move.getOutPin().mutualAddLink(task, done.getInPin());
        return new Probe(task);
    }

    @Test public void pausedReplyAndDuplicate() throws Exception {
        for (String path : new String[]{"JAVA", "RUST_VM", "RUST_FRAMES"}) {
            EngineOptions.configure(!path.equals("JAVA"));
            boolean frames = path.equals("RUST_FRAMES");
            Probe run = graph(frames);
            try {
                run.launch();
                run.forcePause();
                assertTrue(run.reply(run.key));
                run.clock.addAndGet(TimeUnit.SECONDS.toNanos(16));
                assertFalse(run.reply(run.key));
                assertEquals(0, run.writes);
                run.forceResume();
                run.verify(path, frames ? 3 : 2, 2);
                assertEquals(1, run.writes);
                assertEquals(1, run.getConsumedResults());
                assertEquals(0, run.cancels);
            } finally { run.stop(); }
        }
    }

    @Test public void stopWhileWaitingOrPaused() throws Exception {
        for (boolean paused : new boolean[]{false, true}) {
            Probe run = graph(true);
            try {
                run.launch();
                if (paused) {
                    run.forcePause();
                    assertTrue(run.reply(run.key));
                }
                run.stop();
                run.stop();
                assertFalse(run.reply(run.key));
                run.verify("RUST_FRAMES", 2, paused ? 2 : 1);
                assertEquals(0, run.writes);
                assertEquals(1, run.cancels);
            } finally { run.stop(); }
        }
    }

    @Test public void parentStopsPausedBranch() throws Exception {
        Probe run = graph(true);
        TaskRunnable parent = root();
        run.setRoot(parent);
        try {
            run.launch();
            run.forcePause();
            assertTrue(run.reply(run.key));
            parent.stop();
            run.verify("JAVA_FALLBACK", 2, 1);
            assertEquals(0, run.writes);
            assertTrue(run.isStopped());
        } finally { run.stop(); }
    }

    private static TaskRunnable root() throws Exception {
        Task task = Bench.chain(0, false);
        return new TaskRunnable(task, (ManualStartAction) task.getActions().get(0));
    }

    // 独立调度两条真实任务，沿用 setRoot 共享父运行。并行卡的提交与限流另行验证。
    @Test public void twoBranchesParentFinishesFirst() throws Exception {
        TaskRunnable parent = root();
        AtomicInteger done = new AtomicInteger();
        parent.addListener(new ITaskListener() {
            @Override public void onFinish(TaskRunnable current) { done.incrementAndGet(); }
        });
        Probe one = graph(true), two = graph(true);
        one.setRoot(parent);
        two.setRoot(parent);
        try {
            one.launch();
            two.launch();
            assertEquals(one.key.generation(), two.key.generation());
            assertNotEquals(one.key.branch(), two.key.branch());
            parent.run();
            assertEquals(1, done.get());
            assertFalse(one.reply(two.key));
            assertFalse(two.reply(one.key));
            assertTrue(one.reply(one.key));
            two.clock.set(TimeUnit.SECONDS.toNanos(15));
            assertFalse(two.reply(two.key));
            one.verify("JAVA_FALLBACK", 3, 2);
            two.verify("JAVA_FALLBACK", 2, 2);
            assertFalse(two.reply(two.key));
            assertEquals(3, two.freed.get());
            assertEquals(1, one.getConsumedResults());
            assertEquals(1, two.getUnknownResults());
            assertEquals(0, two.writes);
            assertEquals(1, two.cancels);
            assertEquals(1, done.get());
        } finally { one.stop(); two.stop(); }
    }

    // 只替换无障碍服务的线程提交和移动窗口，实际分支由并行卡分配原生票据。
    private static final class Host extends MainAccessibilityService {
        final ArrayBlockingQueue<Probe> pending = new ArrayBlockingQueue<>(2);

        @Override public TaskRunnable runTask(Task task, StartAction start, ITaskListener listener, TaskRunnable parent) {
            assertNotNull(((InnerStartAction) start).getBranch());
            Probe probe = new Probe(task, start);
            probe.setRoot(parent);
            probe.addListener(listener);
            probe.future = new FutureTask<>(probe, null);
            pending.add(probe);
            new Thread(probe.future, "r16-branch").start();
            return probe;
        }
    }

    @Test public void nativeForkTimeoutIsNotSuccess() throws Exception {
        Task task = Bench.chain(0, false);
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        ParallelExecuteAction parallel = new ParallelExecuteAction();
        task.addAction(parallel);
        start.getExecutePin().mutualAddLink(task, parallel.getInPin());
        parallel.getPins().get(2).setValue(new PinInteger(2));
        parallel.getPins().get(3).setValue(new PinInteger(10000));
        for (Pin out : parallel.getDynamicPins()) {
            MoveAppDisplayAction move = new MoveAppDisplayAction();
            task.addAction(move);
            out.mutualAddLink(task, move.getInPin());
        }
        MainApplication app = MainApplication.getInstance();
        assertNull(app.getService());
        Host[] slot = new Host[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> slot[0] = new Host());
        Host host = slot[0];
        app.setService(host);
        Probe parent = new Probe(task);
        parent.future = new FutureTask<>(parent, null);
        try {
            new Thread(parent.future, "r16-parent").start();
            Probe one = host.pending.poll(5, TimeUnit.SECONDS);
            Probe two = host.pending.poll(5, TimeUnit.SECONDS);
            assertNotNull(one);
            assertNotNull(two);
            assertTrue(one.submitted.await(5, TimeUnit.SECONDS));
            assertTrue(two.submitted.await(5, TimeUnit.SECONDS));
            assertEquals(one.key.generation(), two.key.generation());
            assertNotEquals(one.key.branch(), two.key.branch());
            assertFalse(one.reply(two.key));
            assertTrue(one.reply(one.key));
            two.clock.set(TimeUnit.SECONDS.toNanos(15));
            assertFalse(two.reply(two.key));
            one.verify("RUST_FRAMES", 1, 2);
            two.verify("RUST_FRAMES", 1, 1);
            parent.future.get(5, TimeUnit.SECONDS);
            assertEquals("RUST_FRAMES", parent.getExecutionPath());
            assertEquals(1, parent.finished.get());
            assertEquals(1, one.getConsumedResults());
            assertEquals(1, two.getUnknownResults());
            assertEquals(0, two.writes);
            var pins = parent.getTask().getAction(parallel.getId()).getPins();
            assertFalse("超时分支被计入成功", pins.get(pins.size() - 2).getValue(PinBoolean.class).getValue());
            assertTrue(two.isStopped());
            assertFalse(two.reply(two.key));
            assertEquals(2, two.freed.get());
        } finally {
            parent.stop();
            app.setService(null);
        }
    }

    // 显式失败、数据类型错误、跨副本出口、提交抛错均禁止回退重放。
    @Test public void failuresCannotReplay() throws Exception {
        for (int scenario = 0; scenario < 5; scenario++) {
            Probe run = graph(true);
            run.wrongExit = scenario == 2;
            run.failSubmit = scenario == 3;
            try {
                run.launch();
                switch (scenario) {
                    case 0 -> assertTrue(run.sink.deliver(run.key, new Reply(Outcome.FAILED, null)));
                    case 1 -> assertTrue(run.sink.deliver(run.key, new Reply(Outcome.SUCCESS, run.freed::incrementAndGet)));
                    case 2 -> assertTrue(run.reply(run.key));
                    case 4 -> assertTrue(run.sink.deliver(run.key, new Reply(Outcome.CANCELLED, null)));
                }
                run.verify("RUST_FRAMES", 2, scenario == 1 || scenario == 2 ? 1 : 0);
                assertEquals(0, run.getConsumedResults());
                assertEquals(scenario == 0 ? 1 : 0, run.getFailedResults());
                assertEquals(scenario == 4 ? 1 : 0, run.getCancelledResults());
                if (scenario != 4) {
                    assertTrue(run.isStopped());
                    assertNotNull(run.diagnostic);
                    assertTrue(run.diagnostic.contains("action=" + run.key.action()));
                    assertTrue(run.diagnostic.contains("path=RUST_FRAMES"));
                    assertTrue(run.diagnostic.contains("sequence=1"));
                    assertTrue(run.diagnostic.contains("pending=0"));
                    assertFalse(run.diagnostic.contains("private-test-token"));
                    if (scenario == 3) assertTrue(run.diagnostic.contains("SecurityException"));
                }
                assertFalse(run.reply(run.key));
            } finally { run.stop(); }
        }
    }
}
