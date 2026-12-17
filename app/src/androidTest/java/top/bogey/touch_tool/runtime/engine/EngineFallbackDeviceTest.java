package top.bogey.touch_tool.runtime.engine;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

public class EngineFallbackDeviceTest {
    // 即使已经请求 Rust，能力缺失也必须在首次业务前一次性转交完整 Java 路径。
    @Test public void unavailableAndDisabled() throws Exception {
        boolean enabled = RustCore.RUST_CORE;
        try {
            RustCore.RUST_CORE = false;
            Task task = Bench.chain(3, false);
            ManualStartAction entry = (ManualStartAction) task.getActions().get(0);
            for (boolean request : new boolean[]{true, false}) {
                EngineOptions.configure(request);
                var before = EngineDiagnostics.snapshot();
                TaskRunnable run = new TaskRunnable(task, entry);
                AtomicInteger calls = new AtomicInteger();
                task.execute(run, entry, success -> {
                    assertTrue(success);
                    calls.incrementAndGet();
                });
                assertEquals(1, calls.get());
                assertEquals(request ? "JAVA_FALLBACK" : "JAVA", run.getExecutionPath());
                assertEquals(!request, run.getExecutionFallback().isEmpty());
                assertEquals(3, run.getProgress());
                var after = EngineDiagnostics.snapshot();
                assertEquals(before.javaRuns() + 1, after.javaRuns());
                assertEquals(before.activeRuns(), after.activeRuns());
                assertEquals(before.fallbacks() + (request ? 1 : 0), after.fallbacks());
                assertEquals(before.nativeRuns(), after.nativeRuns());
                assertEquals(0, after.cachedBytes());
            }
        } finally {
            EngineOptions.configure(false);
            RustCore.RUST_CORE = enabled;
        }
    }
}
