package top.bogey.touch_tool.runtime.engine;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.other.log.ActionLog;
import top.bogey.touch_tool.bean.other.log.DateTimeLog;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.save.log.LogSave;
import top.bogey.touch_tool.bean.save.log.LogSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.ActionAdapters;
import top.bogey.touch_tool.runtime.adapter.AdapterRequest.Key;
import top.bogey.touch_tool.runtime.adapter.BusinessCall;
import top.bogey.touch_tool.runtime.adapter.BusinessCall.Completion;
import top.bogey.touch_tool.runtime.adapter.BusinessCall.Outcome;
import top.bogey.touch_tool.runtime.adapter.BusinessCall.Reply;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ExecutionTrace;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 真实构造、复制、调度与日志。外部业务用可控回执代替，不能当成系统操作通过。 */
public class AdapterMatrixDeviceTest {
    private LogSaver saver;
    private boolean javaLog, rustLog;
    private long handles;

    @Before public void setup() {
        Bench.require("r22");
        javaLog = LogSaver.FAST_DETAIL_LOG;
        rustLog = LogSaver.FAST_RUST_DETAIL_LOG;
        handles = RustCore.activeHandles();
        saver = LogSaver.getInstance();
        saver.configureFastDetail(false, true);
    }

    @After public void cleanup() {
        if (saver == null) return;
        EngineOptions.configure(false);
        saver.configureFastDetail(javaLog, rustLog);
        assertReleased();
    }

    private void assertReleased() {
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
    }

    // STOP_READY 是提交后主动停止，不能据此声称外部副作用已撤销。
    private enum Case {
        SUCCESS(Outcome.SUCCESS, false), FAILED(Outcome.FAILED, true), CANCELLED(Outcome.CANCELLED, false),
        STOP_READY(Outcome.UNKNOWN, false), TIMEOUT(Outcome.UNKNOWN, true), DENIED(Outcome.UNKNOWN, true);
        final Outcome outcome;
        final boolean diagnostic;

        Case(Outcome outcome, boolean diagnostic) {
            this.outcome = outcome;
            this.diagnostic = diagnostic;
        }
    }

    // 每个结果单独计所有权，防止漏释放和重复释放互相抵消。
    private static final class Token implements BusinessCall.Value {
        int releases;
        @Override public void close() { releases++; }
    }

    private static final class Probe extends TaskRunnable {
        final ExecutionTrace trace = enableExecutionTrace(32);
        final List<Token> tokens = new ArrayList<>();
        final AtomicLong clock = new AtomicLong();
        final ExecuteAction original;
        final Case sample;
        final Thread owner = Thread.currentThread();
        Key key;
        Completion sink;
        int prepared, submitted, applied, cancelled, finished;
        boolean accepted, duplicateRejected, sideEffectBlocked, correctApply;
        ExecuteAction working;

        Probe(Task task, ExecuteAction original, Case sample) {
            super(task, (ManualStartAction) task.getActions().get(0));
            this.original = original;
            this.sample = sample;
            setDebug(true);
            addListener(new ITaskListener() {
                @Override public void onFinish(TaskRunnable run) { finished++; }
            });
        }

        private boolean reply() {
            Token token = new Token();
            tokens.add(token);
            return sink.deliver(key, new Reply(Outcome.SUCCESS, token));
        }

        // 只在本任务返回替身。所有场景均走原请求登记、超时、消费及收尾。
        @Override public BusinessCall<?> prepareBusiness(ExecuteAction action) {
            prepared++;
            working = action;
            return new BusinessCall<>(Token.class, 1_000_000_000L, clock::get) {
                @Override protected void submit(Key request, Completion completion) {
                    submitted++;
                    key = request;
                    sink = completion;
                    switch (sample) {
                        case SUCCESS, STOP_READY -> {
                            accepted = reply();
                            duplicateRejected = !reply();
                            if (sample == Case.STOP_READY) Probe.this.stop();
                        }
                        case FAILED, CANCELLED -> accepted = sink.deliver(key, new Reply(sample.outcome, null));
                        case TIMEOUT -> clock.set(1_000_000_000L);
                        case DENIED -> {
                            sideEffectBlocked = true;
                            throw new SecurityException("private-r22-payload");
                        }
                    }
                }

                @Override protected Pin apply(Token value) {
                    applied++;
                    correctApply = owner == Thread.currentThread() && value == tokens.get(0) && value.releases == 0;
                    return action.getOutPin();
                }

                @Override protected void cancel() { cancelled++; }
            };
        }

        // 从实际运行读取完成状态，检查已就绪后停止、超时、显式失败没有落入后继动作。
        void verify(String path, boolean frames) {
            boolean success = sample == Case.SUCCESS;
            boolean delivered = success || sample == Case.STOP_READY;
            assertTrue(isFinished());
            assertEquals(1, finished);
            assertEquals(getExecutionFallback(), path, getExecutionPath());
            assertEquals(!success, isStopped());
            assertEquals(1, prepared);
            assertEquals(1, submitted);
            assertEquals(1, getBusinessCalls());
            assertNotSame(original, working);
            assertEquals(original.getClass(), working.getClass());
            assertEquals(original.getId(), key.action());
            assertEquals(1, key.sequence());
            assertEquals(frames ? 2 : 0, key.frame());
            assertEquals(frames ? 2 : 1, key.step());
            assertEquals(key.step() + (success ? 1 : 0), getProgress());
            assertEquals(sample != Case.DENIED && sample != Case.TIMEOUT, accepted);
            assertEquals(sample == Case.DENIED, sideEffectBlocked);
            assertEquals(delivered, duplicateRejected);
            assertEquals(success, correctApply);
            assertEquals(success ? 1 : 0, applied);
            assertEquals(success ? 1 : 0, getConsumedResults());
            assertEquals(sample == Case.FAILED ? 1 : 0, getFailedResults());
            assertEquals(sample == Case.CANCELLED ? 1 : 0, getCancelledResults());
            assertEquals(sample.outcome == Outcome.UNKNOWN ? 1 : 0, getUnknownResults());
            assertEquals(sample.outcome == Outcome.UNKNOWN || sample == Case.CANCELLED ? 1 : 0, cancelled);
            assertFalse(reply());
            assertEquals(delivered ? 3 : 1, tokens.size());
            for (Token token : tokens) assertEquals(1, token.releases);
        }

        // 只列本卡事件，核对分支、父节点及回执编号。异常栈由收尾标记 ABORT。
        String events() {
            assertEquals(0, trace.dropped());
            ExecutionTrace.Node parent = null;
            List<String> kinds = new ArrayList<>();
            for (var event : trace.snapshot()) {
                if (!key.action().equals(event.action())) continue;
                assertEquals(key.generation(), event.root());
                assertEquals(key.branch(), event.position().branch());
                assertEquals(parent, event.parent());
                if (event.kind() == ExecutionTrace.Kind.ENTER) parent = event.position();
                boolean request = event.kind() == ExecutionTrace.Kind.REQUEST || event.kind() == ExecutionTrace.Kind.RETURN;
                assertEquals(request ? key.sequence() : 0, event.request());
                kinds.add(event.kind().name());
            }
            String result = String.join("/", kinds);
            assertEquals("ENTER/REQUEST/RETURN/" + (sample.diagnostic ? "ABORT" : "EXIT"), result);
            return result;
        }

        // 实际排空和回读详细日志。错误只能挂在失败动作下面，禁止携带业务正文。
        int logs(Task source, LogSave save) {
            save.drain();
            assertTrue(save.livePath().isEmpty());
            assertEquals(0, save.detailStats()[7]);
            assertNull(save.lastWriteFailure());
            int roots = getProgress() + 1;
            assertEquals(roots + 1, save.getLogCount());
            for (int i = 0; i < roots; i++) {
                var item = save.getLog(String.valueOf(i + 1));
                var log = (ActionLog) item.getLogObject();
                assertEquals(source.getId(), log.getTaskId());
                assertEquals(source.getActions().get(i).getId(), log.getActionId());
                assertTrue(log.isExecute());
                var children = item.childrenFrom(0);
                if (sample.diagnostic && key.action().equals(log.getActionId())) {
                    assertEquals(1, children.size());
                    String diagnostic = save.getLog(children.get(0)).getLog();
                    for (String field : List.of("module=adapter", "task=" + source.getId(), "action=" + key.action(),
                            "path=" + getExecutionPath(), "sequence=1", "pending=0", "code=" + sample.outcome,
                            "phase=dispatch", "stopped=true")) assertTrue(field, diagnostic.contains(field));
                    assertFalse(diagnostic.contains("private-r22-payload"));
                } else assertTrue(children.isEmpty());
            }
            assertTrue(save.getLog(String.valueOf(roots + 1)).getLogObject() instanceof DateTimeLog);
            return roots;
        }
    }

    // 首尾使用真实手动入口和零延时，帧调度额外经过恒真 IF。
    private void matrix(String path) throws Exception {
        boolean frames = path.equals("RUST_FRAMES");
        EngineOptions.configure(!path.equals("JAVA"), false, true);
        EnumSet<ActionType> types = EnumSet.noneOf(ActionType.class);
        for (ActionAdapters adapter : ActionAdapters.values()) {
            assertTrue(types.add(adapter.type));
            Task task = Bench.chain(0, false);
            task.setDisplayMode(Task.DISPLAY_MODE_MAIN);
            Pin out = ((ManualStartAction) task.getActions().get(0)).getExecutePin();
            if (frames) {
                IfConditionAction gate = new IfConditionAction();
                gate.getPins().get(2).setValue(new PinBoolean(true));
                task.addAction(gate);
                out.mutualAddLink(task, gate.getInPin());
                out = gate.getOutPin();
            }
            var action = (ExecuteAction) adapter.implementation.getConstructor().newInstance();
            task.addAction(action);
            out.mutualAddLink(task, action.getInPin());
            DelayAction end = new DelayAction();
            end.getDelay().setValue(new PinValueArea(0, 0));
            task.addAction(end);
            action.getOutPin().mutualAddLink(task, end.getInPin());
            assertSame(adapter, ActionAdapters.find(action));
            assertEquals(adapter.pins, action.getPins().size());
            assertNull(adapter.invalidPin(action));
            for (Case sample : Case.values()) {
                saver.clearLog(task.getId());
                try {
                    Probe run = new Probe(task, action, sample);
                    run.run();
                    run.verify(path, frames);
                    String trace = run.events();
                    int roots = run.logs(task, saver.getLogSave(task.getId()));
                    assertReleased();
                    Bench.emit(new JSONObject().put("kind", "adapterProtocol").put("backend", "controlled")
                            .put("card", adapter.type.name()).put("pins", action.getPins().size())
                            .put("path", run.getExecutionPath()).put("sample", sample.name())
                            .put("step", run.key.step()).put("frame", run.key.frame()).put("events", trace)
                            .put("calls", run.getBusinessCalls()).put("consumed", run.getConsumedResults())
                            .put("failed", run.getFailedResults()).put("cancelled", run.getCancelledResults())
                            .put("unknown", run.getUnknownResults()).put("applied", run.applied)
                            .put("cancelHooks", run.cancelled).put("released", run.tokens.size())
                            .put("stopped", run.isStopped()).put("finished", run.finished)
                            .put("progress", run.getProgress()).put("actionLogs", roots)
                            .put("handlesDelta", RustCore.activeHandles() - handles));
                } catch (AssertionError | RuntimeException error) {
                    throw new AssertionError(path + "/" + adapter.type + "/" + sample, error);
                } finally {
                    saver.clearLog(task.getId());
                }
            }
        }
        assertEquals(EnumSet.of(ActionType.SEND_TOAST, ActionType.LOG, ActionType.TOUCH, ActionType.MOVE_APP_DISPLAY,
                ActionType.COPY_FILE, ActionType.WRITE_FILE, ActionType.WS_CLOSE, ActionType.SWITCH_TASK,
                ActionType.CROP_IMAGE, ActionType.READ_SCREEN_TEXT, ActionType.HTTP_REQUEST,
                ActionType.HTTP_SERVER_RESPONSE, ActionType.SEND_BROADCAST), types);
    }

    @Test public void javaDispatch() throws Exception { matrix("JAVA"); }
    @Test public void sequentialVm() throws Exception { matrix("RUST_VM"); }
    @Test public void controlFrames() throws Exception { matrix("RUST_FRAMES"); }
}
