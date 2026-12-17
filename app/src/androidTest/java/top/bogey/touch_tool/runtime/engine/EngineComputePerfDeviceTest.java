package top.bogey.touch_tool.runtime.engine;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.NumberAddAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 真实闭合循环另做交错对照，不直接当作 T02/T03 的独立针脚吞吐。 */
public class EngineComputePerfDeviceTest {
    @Test public void compare() throws Exception {
        Bench.require("enginemix");
        Bench.foreground(true);
        Bench.environment();
        int rounds = Integer.parseInt(Bench.args.getString("rounds", "10"));
        int n = Integer.parseInt(Bench.args.getString("n", "10000"));
        assertTrue(n > 0 && n < 100000);
        long handles = RustCore.activeHandles();
        RustCore.DIAGNOSTICS = true;
        try {
            for (boolean mixed : new boolean[]{false, true}) {
                Task task = mixed ? EngineComputeDeviceTest.program(1, n, 1, new NumberAddAction()) : writes(n);
                for (int i = -1; i < rounds; i++) {
                    for (int side = 0; side < 2; side++) sample(task, mixed, n, i, ((i + side) & 1) == 0);
                }
            }
        } finally {
            EngineOptions.configure(false);
            RustCore.DIAGNOSTICS = false;
        }
        assertEquals(handles, RustCore.activeHandles());
    }

    private Task writes(int n) {
        Task task = new Task();
        Variable variable = new Variable(new PinInteger());
        task.addVariable(variable);
        ManualStartAction entry = new ManualStartAction();
        ForLoopAction loop = new ForLoopAction();
        SetVariableAction write = new SetVariableAction(variable);
        task.addAction(entry);
        task.addAction(loop);
        task.addAction(write);
        loop.getPins().get(4).setValue(new PinInteger(n));
        entry.getExecutePin().mutualAddLink(task, loop.getInPin());
        loop.getOutPin().mutualAddLink(task, write.getInPin());
        loop.getPins().get(6).mutualAddLink(task, write.getPinByUid(variable.getId()));
        return task;
    }

    // 两侧均从清空计划开始，主线程消费完本轮的变量变化后再进入下一轮。
    private void sample(Task task, boolean mixed, int n, int round, boolean nativePath) throws Exception {
        EngineOptions.configure(nativePath);
        var before = EngineDiagnostics.snapshot();
        long bytes = RustCore.transferBytes(), calls = RustCore.jniCalls(), ns = RustCore.jniNanos();
        ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
        long allocation = Bench.art("bytes-allocated");
        long start = System.nanoTime();
        TaskRunnable run = new TaskRunnable(task, entry);
        run.setDebug(false);
        task.execute(run, entry, success -> assertTrue(success));
        long end = System.nanoTime();
        CountDownLatch drained = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(drained::countDown);
        assertTrue(drained.await(60, TimeUnit.SECONDS));
        long finish = System.nanoTime();
        long allocated = Bench.art("bytes-allocated") - allocation;
        var after = EngineDiagnostics.snapshot();
        assertEquals(EngineDiagnostics.lastFallback(), nativePath ? 1 : 0, after.nativeRuns() - before.nativeRuns());
        assertEquals((mixed ? 2 : 1) * n + 1, run.getProgress());
        var variables = run.getTask().getVariables();
        assertEquals(n, ((PinInteger) variables.get(0).getSaveValue()).intValue());
        if (mixed) assertEquals(3.0 + n * (n + 1.0) / 2, ((PinDouble) variables.get(1).getSaveValue()).doubleValue(), 0);
        Bench.emit(new JSONObject().put("kind", "loop").put("path", run.getExecutionPath()).put("case", mixed ? "mixed" : "writes")
                .put("engine", nativePath ? "rust" : "java").put("n", n).put("round", round)
                .put("ns", end - start).put("drainedNs", finish - start).put("alloc", allocated)
                .put("steps", run.getProgress()).put("actual", n)
                .put("jniCalls", RustCore.jniCalls() - calls).put("jniNs", RustCore.jniNanos() - ns)
                .put("bytes", RustCore.transferBytes() - bytes)
                .put("resources", Bench.resources()));
    }
}
