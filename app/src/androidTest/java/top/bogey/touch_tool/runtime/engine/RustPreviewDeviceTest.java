package top.bogey.touch_tool.runtime.engine;

import static org.junit.Assert.*;

import org.junit.Assume;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

public class RustPreviewDeviceTest {
    // 不手动打开引擎，校验正式版和独立 Rust 包的冷启动路径。
    @Test public void nativeExecutionOnStartup() throws Exception {
        String name = Bench.app.getPackageName();
        Assume.assumeTrue("top.bogey.touch_tool.rust".equals(name) || "top.bogey.touch_tool".equals(name));
        assertTrue(EngineOptions.enabled());
        assertTrue(RustCore.isAvailable());
        verifyChain("RUST_");
        // 模拟后续运行时原生能力不可用，确保没有重复执行或重复回调。
        boolean previous = RustCore.RUST_CORE;
        try {
            RustCore.RUST_CORE = false;
            verifyChain("JAVA_FALLBACK");
        } finally {
            RustCore.RUST_CORE = previous;
        }
        verifyChain("RUST_");
    }

    // Java 对照版既不启动引擎，也不含可加载的 Rust 库。
    @Test public void javaExecutionOnStartup() throws Exception {
        Assume.assumeTrue("top.bogey.touch_tool.java".equals(Bench.app.getPackageName()));
        assertFalse(EngineOptions.enabled());
        assertFalse(RustCore.isAvailable());
        verifyChain("JAVA");
    }

    // 使用相同的三步任务校验执行路径和完成次数。
    private static void verifyChain(String expected) throws Exception {
        Task task = Bench.chain(3, false);
        task.setDisplayMode(Task.DISPLAY_MODE_MAIN);
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        TaskRunnable run = new TaskRunnable(task, start);
        run.setDebug(false);
        AtomicInteger calls = new AtomicInteger();
        task.execute(run, start, ok -> {
            assertTrue(ok);
            calls.incrementAndGet();
        });
        assertEquals(1, calls.get());
        if ("RUST_".equals(expected)) assertTrue(run.getExecutionFallback(), run.getExecutionPath().startsWith(expected));
        else assertEquals(expected, run.getExecutionPath());
        assertEquals(3, run.getProgress());
        assertFalse(run.isStopped());
    }
}
