package top.bogey.touch_tool.runtime.adapter;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.logic.WaitConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 仅在隔离包跑手动入口。等待时间、轮询和暂停都使用真实 Java 实现。 */
public class WaitConditionDeviceTest {
    private long handles = -1;

    @Before public void setup() {
        Bench.require("r18");
        handles = RustCore.activeHandles();
    }

    @After public void cleanup() {
        if (handles < 0) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 超时、间隔和条件均经真实变量读取，可观察每一次按需求值。
    private static final class Graph {
        final Task task = new Task();
        final ManualStartAction start = new ManualStartAction();
        final WaitConditionAction waiting = new WaitConditionAction();
        final DelayAction found = new DelayAction(), expired = new DelayAction();
        final GetVariableAction timeout, interval, condition;

        Graph(boolean mixed, int limit, boolean initial) {
            task.addAction(start);
            task.addAction(waiting);
            if (mixed) {
                IfConditionAction guard = new IfConditionAction();
                task.addAction(guard);
                guard.getPins().get(2).setValue(new PinBoolean(true));
                start.getExecutePin().mutualAddLink(task, guard.getInPin());
                guard.getOutPin().mutualAddLink(task, waiting.getInPin());
            } else start.getExecutePin().mutualAddLink(task, waiting.getInPin());
            for (DelayAction exit : List.of(found, expired)) {
                task.addAction(exit);
                exit.getDelay().setValue(new PinValueArea(0, 0));
            }
            waiting.getOutPin().mutualAddLink(task, found.getInPin());
            waiting.getPins().get(2).mutualAddLink(task, expired.getInPin());
            timeout = bind(new Variable(new PinInteger(limit)), 3);
            interval = bind(new Variable(new PinInteger(8)), 4);
            condition = bind(new Variable(new PinBoolean(initial)), 5);
        }

        private GetVariableAction bind(Variable value, int slot) {
            task.addVariable(value);
            GetVariableAction read = new GetVariableAction(value);
            task.addAction(read);
            read.getPins().get(0).mutualAddLink(task, waiting.getPins().get(slot));
            return read;
        }
    }

    private enum Mode { NORMAL, RESUME, STOP, STOP_AND_MATCH }
    private record Log(String id, int operation) {}

    private static final class Probe extends TaskRunnable {
        final Graph graph;
        final Mode mode;
        final CountDownLatch paused = new CountDownLatch(1);
        final List<Log> logs = new ArrayList<>();
        int sleeps;

        Probe(Graph graph, Mode mode) {
            super(graph.task, graph.start);
            this.graph = graph;
            this.mode = mode;
            setDebug(false);
        }

        // 记录原日志入口，不写入任务存档。中断时不能凭空补正常退出。
        @Override public void addDebugLog(Action action, int operation) {
            logs.add(new Log(action.getId(), operation));
            super.addDebugLog(action, operation);
        }

        // 在真实的第一轮睡眠中暂停，恢复或停止后仅修改运行副本，观察最后一次取值。
        @Override public void sleep(long ms) {
            if (ms == 0) {
                super.sleep(ms);
                return;
            }
            assertEquals(8, ms);
            sleeps++;
            assertTrue("轮询未按时结束", sleeps <= 100);
            if (mode != Mode.NORMAL) {
                assertEquals(1, sleeps);
                forcePause();
                paused.countDown();
            }
            super.sleep(ms);
            if (mode == Mode.RESUME || mode == Mode.STOP_AND_MATCH)
                getTask().getVariable(graph.condition.getVarId()).setSaveValue(new PinBoolean(true));
        }

        void execute() {
            graph.task.execute(this, graph.start, ok -> {
                assertTrue(ok);
                assertEquals(0, getProgress());
            });
        }
    }

    // 完整比较入栈、参数取值、每轮条件求值和实际出口，强制检查候选路径。
    private static Probe execute(Graph graph, Mode mode, String path) throws Exception {
        EngineOptions.configure(!path.equals("JAVA"));
        Probe run = new Probe(graph, mode);
        if (mode == Mode.NORMAL) run.execute();
        else {
            FutureTask<Void> job = new FutureTask<>(run::execute, null);
            Thread worker = new Thread(job, "wait-condition-test");
            worker.start();
            try {
                assertTrue(run.paused.await(5, TimeUnit.SECONDS));
                // 等 sleep 内部实际挂起，排除恢复信号先于进入暂停点的假通过。
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (!job.isDone() && worker.getState() != Thread.State.WAITING
                        && System.nanoTime() < deadline) Thread.sleep(1);
                assertTrue(run.isForcePaused());
                assertEquals(Thread.State.WAITING, worker.getState());
                if (mode == Mode.RESUME) run.forceResume();
                else run.stop();
                job.get(5, TimeUnit.SECONDS);
            } finally {
                if (!job.isDone()) run.stop();
                worker.join(1000);
                assertFalse(worker.isAlive());
            }
        }
        assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
        return run;
    }

    private static void verify(Graph g, Probe run, DelayAction exit) {
        List<Log> expected = new ArrayList<>();
        expected.add(new Log(g.waiting.getId(), 1));
        expected.add(new Log(g.timeout.getId(), 0));
        expected.add(new Log(g.interval.getId(), 0));
        for (int i = 0; i <= run.sleeps; i++) expected.add(new Log(g.condition.getId(), 0));
        if (run.mode != Mode.STOP) expected.add(new Log(g.waiting.getId(), -1));
        if (exit != null) {
            expected.add(new Log(exit.getId(), 1));
            expected.add(new Log(exit.getId(), -1));
        }
        int first = run.logs.indexOf(expected.get(0));
        assertTrue(first >= 0);
        assertEquals(expected, run.logs.subList(first, run.logs.size()));
        assertEquals(exit == null, run.isCurrentInterrupt());
        assertEquals(exit == null ? 2 : 3, run.getProgress());
    }

    // 负超时仍先读取条件，真值优先。实际正超时的轮数受调度影响，分别核对每一次睡眠和求值。
    @Test public void immediateAndExpired() throws Exception {
        for (boolean found : new boolean[]{true, false}) {
            Graph g = new Graph(true, -1, found);
            Probe java = execute(g, Mode.NORMAL, "JAVA");
            Probe frames = execute(g, Mode.NORMAL, "RUST_FRAMES");
            assertEquals(java.logs, frames.logs);
            assertEquals(0, frames.sleeps);
            verify(g, frames, found ? g.found : g.expired);
        }
        Graph g = new Graph(true, 30, false);
        for (String path : List.of("JAVA", "RUST_FRAMES")) {
            long start = System.currentTimeMillis();
            Probe run = execute(g, Mode.NORMAL, path);
            assertTrue(System.currentTimeMillis() - start > 30);
            verify(g, run, g.expired);
        }
    }

    // 已停止且末次取值为真时保留等待动作的退出日志，但不能派发成功后继。
    @Test public void pauseAndStop() throws Exception {
        for (Mode mode : List.of(Mode.RESUME, Mode.STOP, Mode.STOP_AND_MATCH)) {
            Graph g = new Graph(true, 3000, false);
            Probe java = execute(g, mode, "JAVA");
            Probe frames = execute(g, mode, "RUST_FRAMES");
            assertEquals(java.logs, frames.logs);
            assertEquals(1, frames.sleeps);
            verify(g, frames, mode == Mode.RESUME ? g.found : null);
            assertFalse(((PinBoolean) g.task.getVariable(g.condition.getVarId()).getSaveValue()).getValue());
        }
    }

    // 不扩大手动顺序入口，且必须在复制掩盖两个同类针脚的换位前回退。
    @Test public void staysJava() throws Exception {
        for (boolean mixed : new boolean[]{false, true}) {
            Graph g = new Graph(mixed, -1, true);
            if (mixed) {
                var order = new ArrayList<>(g.waiting.getPins());
                Collections.swap(order, 3, 4);
                g.waiting.reorderPins(order);
                assertFalse(g.waiting.hasFixedWaitPins());
            }
            var java = execute(g, Mode.NORMAL, "JAVA");
            var fallback = execute(g, Mode.NORMAL, "JAVA_FALLBACK");
            assertEquals(java.logs, fallback.logs);
            assertTrue(fallback.logs.contains(new Log(g.found.getId(), 1)));
        }
    }
}
