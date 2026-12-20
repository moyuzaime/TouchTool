package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.file.WriteFileAction;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.number.NumberAbsAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.TaskRunnable;

/** 两个最小试点。数值循环用真实变量，写文件仅操作隔离包本轮新建的缓存文件。 */
public final class PilotDeviceTest {
    private long handles;

    @Before public void setup() {
        Bench.require("engine");
        EngineOptions.configure(false);
        handles = RustCore.activeHandles();
    }

    @After public void cleanup() {
        EngineOptions.configure(false);
        assertEquals(handles, RustCore.activeHandles());
    }

    private static TaskRunnable execute(Task task, String path, boolean stop) {
        EngineOptions.configure(!path.equals("JAVA"));
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        TaskRunnable run = new TaskRunnable(task, start);
        run.setDebug(false);
        if (stop) run.addListener(new ITaskListener() {
            @Override public void onExecute(TaskRunnable current, Action action, int progress) {
                if (action instanceof WriteFileAction) current.stop();
            }
        });
        task.execute(run, start, ok -> assertTrue(ok));
        assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
        assertEquals(stop, run.isStopped());
        return run;
    }

    // 冷编译和热命中分别测量。各段有包含关系，尤其不能把 JNI 时间再加到执行上。
    @Test public void phases() throws Exception {
        Task task = Bench.chain(3, false);
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        boolean previous = RustCore.DIAGNOSTICS;
        EngineOptions.configure(true);
        RustCore.DIAGNOSTICS = true;
        try {
            for (int n = 0; n < 2; n++) {
                TaskRunnable run = new TaskRunnable(task, start);
                run.setDebug(false);
                var before = EngineDiagnostics.snapshot();
                var first = EngineDiagnostics.phases();
                long jni = RustCore.jniNanos();
                task.execute(run, start, ok -> assertTrue(ok));
                var after = EngineDiagnostics.snapshot();
                var last = EngineDiagnostics.phases();
                assertEquals("RUST_VM", run.getExecutionPath());
                assertEquals(n, after.planHits() - before.planHits());
                assertEquals(1 - n, after.compiles() - before.compiles());
                assertTrue(last.snapshotNs() > first.snapshotNs());
                assertTrue(last.bindNs() > first.bindNs());
                assertTrue(last.executionNs() > first.executionNs());
                assertTrue(RustCore.jniNanos() > jni);
                Bench.emit(new JSONObject().put("kind", "r16Phase").put("hit", n)
                        .put("prepareNs", after.prepareNanos() - before.prepareNanos())
                        .put("compileNs", after.compileNanos() - before.compileNanos())
                        .put("snapshotNs", last.snapshotNs() - first.snapshotNs())
                        .put("bindNs", last.bindNs() - first.bindNs())
                        .put("executionNs", last.executionNs() - first.executionNs())
                        .put("jniNs", RustCore.jniNanos() - jni));
            }
        } finally { RustCore.DIAGNOSTICS = previous; }
    }

    // 按原始位核对数值，包括负零。连线时还要复核最后一次按需取到的循环值。
    @Test public void unary() throws Exception {
        for (boolean linked : new boolean[]{false, true}) {
            Task task = Bench.chain(0, false);
            Variable v = new Variable(new PinDouble(5.5));
            task.addVariable(v);
            ManualStartAction start = (ManualStartAction) task.getActions().get(0);
            ForLoopAction loop = new ForLoopAction();
            NumberAbsAction abs = new NumberAbsAction();
            SetVariableAction write = new SetVariableAction(v);
            for (Action a : List.of(loop, abs, write)) task.addAction(a);
            start.getExecutePin().mutualAddLink(task, loop.getInPin());
            loop.getPins().get(3).setValue(new PinInteger(-3));
            loop.getPins().get(4).setValue(new PinInteger(-1));
            loop.getOutPin().mutualAddLink(task, write.getInPin());
            if (linked) loop.getPins().get(6).mutualAddLink(task, abs.getPins().get(0));
            else abs.getPins().get(0).setValue(new PinDouble(-0.0));
            abs.getPins().get(1).mutualAddLink(task, write.getPinByUid(v.getId()));
            for (String path : List.of("JAVA", "RUST_COMPUTE")) {
                TaskRunnable run = execute(task, path, false);
                assertEquals(4, run.getProgress());
                Task copy = run.getTask();
                double saved = ((PinDouble) copy.getVariable(v.getId()).getSaveValue()).doubleValue();
                double input = copy.getAction(abs.getId()).getPins().get(0).getValue(PinNumber.class).doubleValue();
                assertEquals(Double.doubleToRawLongBits(linked ? 1d : 0d), Double.doubleToRawLongBits(saved));
                assertEquals(Double.doubleToRawLongBits(linked ? -1d : -0d), Double.doubleToRawLongBits(input));
                Bench.emit(new JSONObject().put("kind", "pilotAbs").put("path", path)
                        .put("linked", linked).put("input", input).put("result", saved));
            }
        }
    }

    // 同一路径先覆盖，后追加一次。在进度回调先停止时不得追加第二份。
    @Test public void file() throws Exception {
        File file = File.createTempFile("r16-", ".tmp", Bench.app.getCacheDir());
        try {
            for (String path : List.of("JAVA", "RUST_VM")) {
                Task task = Bench.chain(0, false);
                WriteFileAction write = new WriteFileAction();
                task.addAction(write);
                ((ManualStartAction) task.getActions().get(0)).getExecutePin().mutualAddLink(task, write.getInPin());
                write.getPins().get(2).setValue(new PinString(file.getPath()));
                write.getPins().get(3).setValue(new PinString("首行"));
                assertEquals(1, execute(task, path, false).getConsumedResults());
                write.getPins().get(4).getValue(PinSingleSelect.class).setIndex(1);
                write.getPins().get(3).setValue(new PinString("追加"));
                assertEquals(1, execute(task, path, false).getConsumedResults());
                assertEquals(0, execute(task, path, true).getBusinessCalls());
                assertEquals("首行追加\n", new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                // 用普通文件充当父目录使写入失败。保留原动作吞掉 I/O 异常后走默认出口的行为。
                write.getPins().get(2).setValue(new PinString(new File(file, "child").getPath()));
                assertEquals(1, execute(task, path, false).getBusinessCalls());
                assertEquals("首行追加\n", new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                Bench.emit(new JSONObject().put("kind", "pilotFile").put("path", path)
                        .put("overwrites", 1).put("appends", 1).put("afterStop", 0).put("ioFailure", 1));
            }
        } finally { Files.deleteIfExists(file.toPath()); }
    }
}
