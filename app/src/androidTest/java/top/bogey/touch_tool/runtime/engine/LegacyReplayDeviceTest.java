package top.bogey.touch_tool.runtime.engine;

import androidx.test.platform.app.InstrumentationRegistry;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.system.SendToastAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;
import top.bogey.touch_tool.ui.tool.task_manager.TaskImportChecker;
import top.bogey.touch_tool.ui.tool.task_manager.TaskRecord;
import top.bogey.touch_tool.utils.GsonUtil;

import static org.junit.Assert.*;

/** R16 A3 用已发布的旧包经正式解析和预检，仅记录原任务将发出的外部请求。 */
public class LegacyReplayDeviceTest {
    private static final String TARGET = "invalid.r16.fixture";

    // 检查旧文件的动作和原始针脚身份，允许构造器为新版本追加默认针脚。
    private static Task parse(String json, JsonObject old) {
        TaskRecord record = GsonUtil.getAsObject(json, TaskRecord.class, null);
        assertNotNull(record);
        assertFalse(TaskImportChecker.check(json, record).hasProblems());
        assertEquals(1, record.tasks().size());
        assertTrue(record.variables().isEmpty());
        Task task = record.tasks().iterator().next();
        assertEquals(old.get("id").getAsString(), task.getId());
        assertEquals(old.get("displayMode").getAsInt(), task.getDisplayMode());
        assertEquals(4, task.getActions().size());
        int count = 0;
        for (var item : old.getAsJsonObject("actionManager").getAsJsonArray("actions")) {
            JsonObject spec = item.getAsJsonObject();
            Action action = task.getAction(spec.get("id").getAsString());
            assertNotNull(action);
            assertEquals(spec.get("uid").getAsString(), action.getUid());
            assertEquals(spec.get("type").getAsString(), action.getType().name());
            int previous = -1;
            for (var value : spec.getAsJsonArray("pins")) {
                JsonObject pin = value.getAsJsonObject();
                Pin live = action.getPinById(pin.get("id").getAsString());
                assertNotNull(live);
                assertEquals(pin.get("uid").getAsString(), live.getUid());
                assertEquals(pin.get("links"), GsonUtil.prettyGson.toJsonTree(live.getLinks()));
                int index = action.getPins().indexOf(live);
                assertTrue(index > previous);
                previous = index;
                count++;
            }
        }
        assertEquals(29, count);
        return task;
    }

    // 只有预检和启动回调完成后才修改工作副本，不更改源包或引擎选择条件。
    private static final class Recorder extends TaskRunnable {
        final List<String> requests = new ArrayList<>();
        final String path;

        Recorder(Task task, ManualStartAction start, String path) {
            super(task, start);
            this.path = path;
            setDebug(false);
        }

        // 拒绝未登记的动作以及未隔离的 Toast，保护测试环境。
        @Override public void addExecuteProgress(Action action) {
            assertEquals(path, getExecutionPath());
            assertEquals(List.of(ActionType.OPEN_APP, ActionType.DELAY, ActionType.SEND_TOAST).get(getProgress()),
                    action.getType());
            if (action.getType() == ActionType.SEND_TOAST) assertTrue(action instanceof RecordedToast);
            super.addExecuteProgress(action);
        }

        // 只记录尝试，绝不调用真实屏幕或主屏启动闭包。
        @Override public void openAppOnCurrentDisplay(String name, IntPredicate screen, Runnable main) {
            assertEquals(TARGET, name);
            requests.add("open");
        }

        // 保留原延时值的读取，不等待真实时间。
        @Override public void sleep(long millis) {
            requests.add("wait-" + millis);
        }
    }

    private static final class RecordedToast extends SendToastAction {
        RecordedToast(Action source) {
            super(GsonUtil.prettyGson.toJsonTree(source).getAsJsonObject());
        }

        // 只核对本地固定提示，禁用系统投递。
        @Override public Pin perform(TaskRunnable run) {
            assertEquals("R16", getPinValue(run, getPins().get(2)).toString());
            ((Recorder) run).requests.add("toast");
            return getOutPin();
        }
    }

    // 连续核对执行路径、拒绝位置、首次请求前的时序和各请求次数。
    private static void replay(Task task, String path, String pass) throws Exception {
        EngineOptions.configure(path.equals("JAVA_FALLBACK"));
        ManualStartAction start = (ManualStartAction) task.getActions().get(0);
        Action unsupported = task.getActions().get(1);
        assertEquals(ActionType.OPEN_APP, unsupported.getType());
        Recorder run = new Recorder(task, start, path);
        var before = EngineDiagnostics.snapshot();
        task.execute(run, start, ok -> {
            assertTrue(ok);
            assertTrue(run.requests.isEmpty());
            assertEquals(0, run.getProgress());
            assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
            if (path.equals("JAVA_FALLBACK")) {
                assertTrue(run.getExecutionFallback().contains(unsupported.getId()));
                assertTrue(run.getExecutionFallback().contains("OPEN_APP"));
                assertFalse(run.getExecutionFallback().contains(TARGET));
            } else assertTrue(run.getExecutionFallback().isEmpty());
            run.requests.add("start");
            Task copy = run.getTask();
            assertNotSame(task, copy);
            // 走自定义 Intent 分支，避免查询机器上是否装有目标应用。
            copy.getAction(unsupported.getId()).getPins().get(3).setValue(new PinString("r16.FIXTURE"));
            Action toast = copy.getActions().get(3);
            assertEquals(ActionType.SEND_TOAST, toast.getType());
            copy.removeAction(toast.getId());
            copy.addAction(new RecordedToast(toast));
        });
        assertFalse(run.isStopped());
        assertEquals(3, run.getProgress());
        assertEquals(List.of("start", "open", "wait-20000", "toast"), run.requests);
        assertEquals(before.nativeRuns(), EngineDiagnostics.snapshot().nativeRuns());
        assertEquals(before.fallbacks() + (path.equals("JAVA_FALLBACK") ? 1 : 0), EngineDiagnostics.snapshot().fallbacks());
        Bench.emit(new JSONObject().put("kind", "baseline").put("case", "legacy").put("pass", pass)
                .put("path", path).put("steps", run.getProgress()).put("pins", 29)
                .put("rejected", path.equals("JAVA_FALLBACK") ? "OPEN_APP" : "")
                .put("requests", new JSONArray(run.requests)));
    }

    // 在隔离缓存写回再读，不向用户任务列表注册或启用触发器。
    @Test public void oldPackage() throws Exception {
        Bench.require("baseline");
        String raw;
        try (InputStream in = InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("r16/legacy-open.tt")) {
            raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        JsonObject old = JsonParser.parseString(raw).getAsJsonObject().getAsJsonArray("tasks").get(0).getAsJsonObject();
        long handles = RustCore.activeHandles();
        Path file = Files.createTempFile(Bench.app.getCacheDir().toPath(), "legacy-r16-", ".tt");
        try {
            EngineOptions.configure(false);
            Task task = parse(raw, old);
            String code = TaskCode.dump(task);
            replay(task, "JAVA", "original");
            replay(task, "JAVA_FALLBACK", "candidate");
            assertEquals(code, TaskCode.dump(task));
            Files.write(file, GsonUtil.toJson(new TaskRecord(java.util.Set.of(task), java.util.Set.of()))
                    .getBytes(StandardCharsets.UTF_8));
            EngineOptions.configure(false);
            Task restored = parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8), old);
            TaskCode.apply(restored, TaskCode.dump(restored));
            EngineReplayDeviceTest.sameGraph(task, restored);
            replay(restored, "JAVA", "reopened");
        } finally {
            Files.deleteIfExists(file);
            EngineOptions.configure(false);
            assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
            assertEquals(handles, RustCore.activeHandles());
        }
    }
}
