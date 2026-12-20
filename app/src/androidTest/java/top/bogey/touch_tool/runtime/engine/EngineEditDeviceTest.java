package top.bogey.touch_tool.runtime.engine;

import android.app.Activity;
import android.widget.CompoundButton;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.FutureTask;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.pin.PinInfo;
import top.bogey.touch_tool.bean.pin.pin_objects.PinType;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.adapter.TaskFramesDeviceTest;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.tool.task_manager.ImportTaskDialog;
import top.bogey.touch_tool.ui.tool.task_manager.ImportTaskDialogAdapter;
import top.bogey.touch_tool.ui.tool.task_manager.TaskRecord;
import top.bogey.touch_tool.utils.GsonUtil;

import static org.junit.Assert.*;

/** R16.2 仅在专用包中使用本次随机任务。按真实导入、编辑与删除入口核验计划。 */
public class EngineEditDeviceTest {
    // 真实导入组件读取 JSON，不导入外部变量和标签。
    private static void install(Activity activity, Task task, boolean duplicate) throws Exception {
        String json = GsonUtil.toJson(new TaskRecord(Set.of(task), Set.of()));
        TaskRecord record = GsonUtil.getAsObject(json, TaskRecord.class, null);
        assertNotNull(record);
        assertEquals(1, record.tasks().size());
        assertTrue(record.variables().isEmpty());
        var operation = new FutureTask<Void>(() -> {
            var view = new ImportTaskDialog(activity, record);
            ((CompoundButton) view.findViewById(R.id.importCopy)).setChecked(duplicate);
            ((CompoundButton) view.findViewById(R.id.importTag)).setChecked(false);
            RecyclerView list = view.findViewById(R.id.selectionBox);
            ((ImportTaskDialogAdapter) list.getAdapter()).selectAll();
            view.importTask();
            return null;
        });
        InstrumentationRegistry.getInstrumentation().runOnMainSync(operation);
        operation.get();
        assertTrue(TaskSaver.getInstance().flush(10000));
    }

    // 等待参数、业务步数、命中和编译次数分别来自本次执行。
    private static void verify(JSONArray rows, String phase, Task task, boolean hit, Long... expected) throws Exception {
        verifyPath(rows, phase, task, hit, false, expected);
    }

    private static void verifyPath(JSONArray rows, String phase, Task task, boolean hit,
                                   boolean frames, Long... expected) throws Exception {
        var before = EngineDiagnostics.snapshot();
        var entry = (ManualStartAction) task.getActions().get(0);
        var waits = new ArrayList<Long>();
        TaskRunnable run = new TaskRunnable(task, entry) {
            @Override public void sleep(long millis) { waits.add(millis); }
        };
        run.setDebug(false);
        task.execute(run, entry, ok -> assertTrue(ok));
        var after = EngineDiagnostics.snapshot();
        assertEquals(phase + " " + run.getExecutionFallback(), frames ? "RUST_FRAMES" : "RUST_VM", run.getExecutionPath());
        assertEquals(phase, Arrays.asList(expected), waits);
        assertEquals(phase, expected.length + (frames ? 1 : 0), run.getProgress());
        assertEquals(phase, hit ? 1 : 0, after.planHits() - before.planHits());
        assertEquals(phase, hit ? 0 : 1, after.compiles() - before.compiles());
        assertEquals(0, after.activeRuns());
        assertEquals(0, EngineOptions.leasedBytes());
        rows.put(new JSONObject().put("phase", phase).put("path", run.getExecutionPath())
                .put("waits", new JSONArray(waits)).put("hits", after.planHits() - before.planHits())
                .put("compiles", after.compiles() - before.compiles()).put("cachedBytes", after.cachedBytes()));
    }

    // 变量即使没有参与本次条件选择，换类型、改值及移除也必须进入全量版本。
    @Test public void variableEdits() throws Exception {
        Bench.require("engineEdits");
        long baseline = RustCore.activeHandles();
        Task root = TaskFramesDeviceTest.frameProbe();
        Variable variable = new Variable(new PinInteger(3));
        root.addVariable(variable);
        JSONArray rows = new JSONArray();
        EngineOptions.configure(EnumSet.allOf(EngineOptions.Feature.class));
        try {
            TaskSnapshot initial = TaskSnapshot.capture(root);
            verifyPath(rows, "integer", root, false, true, 0L);
            verifyPath(rows, "unchanged", root, true, true, 0L);
            variable.setPinInfo(PinInfo.getPinInfo(PinType.STRING));
            variable.setValue(new PinString("a"));
            TaskSnapshot changed = TaskSnapshot.capture(root);
            assertFalse(initial.sameStructure(changed));
            verifyPath(rows, "type", root, false, true, 0L);
            variable.setValue(new PinString("b"));
            TaskSnapshot value = TaskSnapshot.capture(root);
            assertTrue(changed.sameStructure(value));
            assertFalse(changed.sameProgram(value));
            verifyPath(rows, "value", root, false, true, 0L);
            root.removeVariable(variable.getId());
            assertFalse(value.sameStructure(TaskSnapshot.capture(root)));
            verifyPath(rows, "removeVariable", root, false, true, 0L);
            verifyPath(rows, "unchangedAfterRemove", root, true, true, 0L);
        } finally {
            EngineOptions.configure(false);
            assertEquals(0, EngineOptions.cachedBytes());
            assertEquals(baseline, RustCore.activeHandles());
        }
        Bench.emit(new JSONObject().put("kind", "r16Variables").put("events", rows)
                .put("cachedAfter", EngineOptions.cachedBytes()).put("handlesAfter", RustCore.activeHandles()));
    }

    @Test public void importAndDelete() throws Exception {
        Bench.require("engineEdits");
        Activity activity = Bench.foreground(false);
        assertNull(MainApplication.getInstance().getService());
        TaskSaver saver = TaskSaver.getInstance();
        long baseline = RustCore.activeHandles();
        Set<String> before = new HashSet<>(saver.getTaskIds());
        Task root = Bench.chain(2, false);
        String title = "R16-" + UUID.randomUUID();
        root.setTitle(title);
        assertFalse(before.contains(root.getId()));
        JSONArray rows = new JSONArray();
        EngineOptions.configure(true);
        try {
            install(activity, root, false);
            Task original = saver.getTask(root.getId());
            verify(rows, "import", original, false, 0L, 0L);
            Action first = original.getActions().get(1);
            first.setPos(100, 120);
            first.setDescription("仅显示");
            first.setExpandType(Action.ExpandType.NONE);
            verify(rows, "display", original, true, 0L, 0L);
            var changed = (DelayAction) root.getActions().get(2);
            changed.getDelay().setValue(new PinValueArea(4, 4));
            install(activity, root, false);
            Task overwritten = saver.getTask(root.getId());
            verify(rows, "overwrite", overwritten, false, 0L, 4L);
            install(activity, root, true);
            var copies = saver.getTaskIds().stream().filter(id -> !before.contains(id) && !root.getId().equals(id))
                    .map(saver::getTask).filter(t -> t != null && t.getTitle().contains(title)).toList();
            assertEquals(1, copies.size());
            Task copy = copies.get(0);
            verify(rows, "duplicate", copy, false, 0L, 4L);
            verify(rows, "original", saver.getTask(root.getId()), true, 0L, 4L);
            var removal = (DelayAction) copy.getActions().get(2);
            removal.getInPin().clearLinks(copy);
            verify(rows, "unlink", copy, false, 0L);
            copy.removeAction(removal.getId());
            verify(rows, "removeAction", copy, false, 0L);
            long both = EngineOptions.cachedBytes();
            saver.removeTask(copy.getId());
            assertNull(saver.getTask(copy.getId()));
            long one = EngineOptions.cachedBytes();
            assertTrue(one > 0 && one < both);
            verify(rows, "otherDeleted", overwritten, true, 0L, 4L);
            saver.removeTask(root.getId());
            assertEquals(0, EngineOptions.cachedBytes());
            assertEquals(baseline, RustCore.activeHandles());
        } finally {
            EngineOptions.configure(false);
            for (String id : saver.getTaskIds()) {
                if (before.contains(id)) continue;
                Task extra = saver.getTask(id);
                if (extra != null && extra.getTitle().contains(title)) saver.removeTask(id);
            }
            assertTrue(saver.flush(10000));
            assertEquals(before, new HashSet<>(saver.getTaskIds()));
        }
        Bench.emit(new JSONObject().put("kind", "r16Import").put("events", rows)
                .put("cachedAfter", EngineOptions.cachedBytes()).put("handlesAfter", RustCore.activeHandles())
                .put("fixturesRemoved", 2));
    }
}
