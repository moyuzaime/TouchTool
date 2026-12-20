package top.bogey.touch_tool.runtime.adapter;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.engine.EngineSession;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;

/** 根也计一层。逐层真实进入、返回，并单独检查超限时未启动业务。 */
public final class FrameDepthDeviceTest {
    @Before public void setup() {
        Bench.require("r18");
        EngineOptions.configure(false);
        assertEquals(0, RustCore.activeHandles());
    }

    @After public void close() {
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(0, RustCore.activeHandles());
    }

    // 以原卡片同步自定义任务入口及返回针脚，避免手写快照。
    private Task nested(int depth) {
        Task root = new Task(), owner = root;
        var manual = new ManualStartAction();
        root.addAction(manual);
        Pin source = manual.getExecutePin();
        CustomEndAction parentEnd = null;
        for (int i = 1; i < depth; i++) {
            Task child = new Task();
            owner.addTask(child);
            var start = new CustomStartAction();
            var end = new CustomEndAction();
            child.addAction(start);
            child.addAction(end);
            var call = new ExecuteTaskAction();
            owner.addAction(call);
            call.setTask(child);
            call.sync(owner, child);
            source.mutualAddLink(owner, call.getPinByUid(start.getOutPin().getUid()));
            if (parentEnd != null) call.getFirstOutExecutePin().mutualAddLink(owner, parentEnd.getInPin());
            owner = child;
            parentEnd = end;
            source = start.getOutPin();
        }
        source.mutualAddLink(owner, parentEnd.getInPin());
        return root;
    }

    @Test public void returnToRoot() throws Exception {
        for (int depth : new int[]{2, 8, 32, 64}) {
            Task task = nested(depth);
            var start = (ManualStartAction) task.getActions().get(0);
            int expected = -1;
            for (boolean candidate : new boolean[]{false, true}) {
                EngineOptions.configure(candidate);
                var run = new TaskRunnable(task, start);
                run.setDebug(false);
                task.execute(run, start, ok -> assertTrue(ok));
                assertEquals(run.getExecutionFallback(), candidate ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
                assertEquals(task.getId(), run.getTask().getId());
                assertFalse(run.isStopped());
                if (!candidate) expected = run.getProgress();
                assertTrue(expected >= 2 * (depth - 1));
                assertEquals(expected, run.getProgress());
                assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
                Bench.emit(new JSONObject().put("kind", "frameDepth").put("depth", depth)
                        .put("path", run.getExecutionPath()).put("steps", run.getProgress()));
            }
        }
    }

    @Test public void rejectBeforeRunning() {
        EngineOptions.configure(true);
        Task root = nested(65);
        var start = (ManualStartAction) root.getActions().get(0);
        var run = new TaskRunnable(root, start);
        var reason = assertThrows(EngineSession.Rejected.class, () -> TaskFrames.prepare(root, run, start));
        assertEquals("子任务层级过深", reason.getMessage());
        assertEquals(0, run.getProgress());
    }
}
