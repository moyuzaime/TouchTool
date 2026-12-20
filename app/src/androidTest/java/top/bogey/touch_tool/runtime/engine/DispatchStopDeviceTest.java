package top.bogey.touch_tool.runtime.engine;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.app.MoveAppDisplayAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 真实任务和进度回调，移动应用只计请求次数，不操作系统窗口。 */
public class DispatchStopDeviceTest {
    private long handles;

    @Before public void prepare() {
        Bench.require("engine");
        EngineOptions.configure(false);
        handles = RustCore.activeHandles();
    }

    @After public void release() {
        EngineOptions.configure(false);
        assertEquals(handles, RustCore.activeHandles());
    }

    private static final class Probe extends TaskRunnable {
        int calls;
        Probe(Task task, ManualStartAction entry) { super(task, entry); }
        @Override public boolean moveAppToMainDisplay(String name, boolean park) { calls++; return true; }
        @Override public boolean moveAppToVirtualDisplay(String name) { calls++; return true; }
        @Override public void addLog(String text) { }
    }

    // 同步在进度回调内停止，让停止稳定抢先于业务提交。两种图只相差一张条件卡。
    private void verify(boolean nativeMode, boolean condition) throws Exception {
        Task task = Bench.chain(0, false);
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        Pin output = start.getExecutePin();
        if (condition) {
            IfConditionAction branch = new IfConditionAction();
            branch.getPins().get(2).setValue(new PinBoolean(true));
            task.addAction(branch);
            output.mutualAddLink(task, branch.getInPin());
            output = branch.getOutPin();
        }
        MoveAppDisplayAction move = new MoveAppDisplayAction();
        task.addAction(move);
        output.mutualAddLink(task, move.getInPin());
        Probe run = new Probe(task, start);
        run.addListener(new ITaskListener() {
            @Override public void onExecute(TaskRunnable current, Action action, int progress) {
                if (action instanceof MoveAppDisplayAction) current.stop();
            }
        });
        EngineOptions.configure(nativeMode);
        task.execute(run, start, DispatchStopDeviceTest::started);
        assertEquals(run.getExecutionFallback(), !nativeMode ? "JAVA" : condition ? "RUST_FRAMES" : "RUST_VM",
                run.getExecutionPath());
        assertTrue(run.isStopped());
        assertEquals(condition ? 2 : 1, run.getProgress());
        assertEquals("停止之后仍发出外部调用", 0, run.calls);
    }

    private static void started(boolean success) { assertTrue(success); }

    @Test public void javaBeforeSubmit() throws Exception { verify(false, false); }
    @Test public void vmBeforeSubmit() throws Exception { verify(true, false); }
    @Test public void framesBeforeSubmit() throws Exception { verify(true, true); }
}
