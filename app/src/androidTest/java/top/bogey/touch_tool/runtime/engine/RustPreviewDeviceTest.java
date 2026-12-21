package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import org.junit.Assume;
import org.junit.Test;

import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

public class RustPreviewDeviceTest {
    // 不手动打开引擎，验证测试包冷启动后能实际走原生执行路径。
    @Test public void nativeExecutionOnStartup() throws Exception {
        Assume.assumeTrue("top.bogey.touch_tool.rust".equals(Bench.app.getPackageName()));
        assertTrue(EngineOptions.enabled());
        assertTrue(RustCore.isAvailable());
        Task task = Bench.chain(3, false);
        task.setDisplayMode(Task.DISPLAY_MODE_MAIN);
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        TaskRunnable run = new TaskRunnable(task, start);
        run.setDebug(false);
        task.execute(run, start, ok -> assertTrue(ok));
        assertTrue(run.getExecutionFallback(), run.getExecutionPath().startsWith("RUST_"));
        assertTrue(run.getProgress() >= 3);
        assertFalse(run.isStopped());
    }
}
