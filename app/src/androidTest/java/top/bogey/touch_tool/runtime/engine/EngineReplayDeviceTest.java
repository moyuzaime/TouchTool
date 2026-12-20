package top.bogey.touch_tool.runtime.engine;

import androidx.test.platform.app.InstrumentationRegistry;

import com.google.gson.JsonObject;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.list.ListAddAction;
import top.bogey.touch_tool.bean.action.list.ListForeachAction;
import top.bogey.touch_tool.bean.action.logic.IfConditionAction;
import top.bogey.touch_tool.bean.action.map.MapGetAction;
import top.bogey.touch_tool.bean.action.map.MapSetAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.number.NumberGreaterAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.string.ParseJsonAction;
import top.bogey.touch_tool.bean.action.string.StringAppendAction;
import top.bogey.touch_tool.bean.action.string.StringSubStringAction;
import top.bogey.touch_tool.bean.action.task.CustomEndAction;
import top.bogey.touch_tool.bean.action.task.CustomStartAction;
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.action.variable.SetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinDouble;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinFileContentString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.bean.task.VariableChangeBus;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.nativecore.RustCapabilities;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;

import static org.junit.Assert.*;

/** R16 固定输入按 Java 原图、任务代码回读、候选引擎三次执行。仅在隔离包中运行。 */
public class EngineReplayDeviceTest {
    private long handles;
    private boolean enabled;

    // 只允许显式选择本组的隔离包修改引擎开关。
    @Before public void setup() {
        Bench.require("replay");
        handles = RustCore.activeHandles();
        assertTrue(RustCore.capabilities().supports(RustCapabilities.FRAMES));
        enabled = true;
        EngineOptions.configure(false);
    }

    // 失败路径也要释放计划、运行会话和原生句柄。
    @After public void teardown() {
        if (!enabled) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(handles, RustCore.activeHandles());
    }

    private static final class Trace extends TaskRunnable {
        final List<String> events = new ArrayList<>();
        int starts;

        // 不挂监听器，避免监听器本身影响引擎选择。
        Trace(Task task, ManualStartAction start) {
            super(task, start);
            setDebug(false);
        }

        // 观察真实日志入口的步号、动作及入栈、求值、出栈顺序，不落盘。
        @Override public void addDebugLog(Action action, int operation) {
            super.addDebugLog(action, operation);
            events.add(getProgress() + "/" + action.getType().name() + "/" + operation);
        }
    }

    private interface Probe {
        String check(Task copy);
    }

    // 逐个核对针脚顺序、动态 UID、方向及双向连线，递归覆盖子任务。
    static void sameGraph(Task expected, Task actual) {
        assertEquals(expected.getId(), actual.getId());
        assertEquals(expected.getActions().size(), actual.getActions().size());
        assertEquals(expected.getTasks().size(), actual.getTasks().size());
        assertEquals(expected.getVariables().size(), actual.getVariables().size());
        for (Action action : expected.getActions()) {
            Action copy = actual.getAction(action.getId());
            assertNotNull(copy);
            assertEquals(action.getType(), copy.getType());
            assertEquals(action.getPins().size(), copy.getPins().size());
            for (int i = 0; i < action.getPins().size(); i++) {
                Pin a = action.getPins().get(i), b = copy.getPins().get(i);
                assertEquals(a.getId(), b.getId());
                assertEquals(a.getUid(), b.getUid());
                assertEquals(a.isOut(), b.isOut());
                assertEquals(a.getValue().getType(), b.getValue().getType());
                assertEquals(a.getValue().getSubType(), b.getValue().getSubType());
                assertEquals(a.getLinks(), b.getLinks());
            }
        }
        for (Task child : expected.getTasks()) sameGraph(child, actual.getTask(child.getId()));
    }

    // 模拟缺省显示配置的旧文本。第一次导入后再保存、回读，并检查已有对象复用。
    static Task reload(Task source) throws Exception {
        JsonObject document = TaskCode.parseDocument(TaskCode.dump(source));
        for (String key : List.of("displayMode", "displayProfile", "screenId", "screenName",
                "displayKeepAliveMode", "displayKeepAliveMinutes")) document.remove(key);
        Task restored = new Task();
        restored.setId(source.getId());
        TaskCode.apply(restored, TaskCode.writeDocument(document));
        assertEquals(Task.DISPLAY_MODE_GLOBAL, restored.getDisplayMode());
        assertEquals("", restored.getScreenId());
        sameGraph(source, restored);
        List<Task> children = new ArrayList<>(restored.getTasks());
        List<Variable> variables = new ArrayList<>(restored.getVariables());
        String saved = TaskCode.dump(restored);
        TaskCode.apply(restored, saved);
        sameGraph(source, restored);
        for (Variable v : variables) assertSame(v, restored.getVariable(v.getId()));
        for (Task t : children) assertSame(t, restored.getTask(t.getId()));

        // 丢失对端连线必须拒绝整次保存，连标题也不能提前写回。
        JsonObject broken = TaskCode.parseDocument(saved);
        broken.addProperty("title", "broken");
        String startId = source.getActions(ManualStartAction.class).get(0).getId();
        String out = ((ManualStartAction) source.getAction(startId)).getExecutePin().getId();
        for (var item : broken.getAsJsonArray("actions")) {
            for (var p : item.getAsJsonObject().getAsJsonArray("pins")) {
                JsonObject pin = p.getAsJsonObject();
                if (out.equals(pin.get("id").getAsString())) assertNotNull(pin.remove("links"));
            }
        }
        assertThrows(TaskCode.TaskCodeException.class, () -> TaskCode.apply(restored, TaskCode.writeDocument(broken)));
        assertEquals(TaskCode.parseDocument(saved), TaskCode.parseDocument(TaskCode.dump(restored)));
        return restored;
    }

    // Java 原图先独立核对期望值，随后回读的两次执行逐事件比较同一基准。
    private static void replay(String name, Task task, String candidate, int steps, Probe probe) throws Exception {
        Trace java = null;
        String baseline = null;
        Task restored = reload(task);
        for (String pass : List.of("java", "reload", "candidate")) {
            boolean requested = "candidate".equals(pass);
            EngineOptions.configure(requested);
            Task current = "java".equals(pass) ? task : restored;
            ManualStartAction start = (ManualStartAction) current.getActions(ManualStartAction.class).get(0);
            Trace run = new Trace(current, start);
            String path = requested ? candidate : "JAVA";
            if ("text-json".equals(name)) VariableChangeBus.notify("fixture", "before");
            current.execute(run, start, ok -> {
                assertTrue(ok);
                assertEquals(0, run.getProgress());
                assertEquals(run.getExecutionFallback(), path, run.getExecutionPath());
                run.starts++;
            });
            assertEquals(1, run.starts);
            assertEquals(steps, run.getProgress());
            assertEquals("JAVA_FALLBACK".equals(path), !run.getExecutionFallback().isEmpty());
            assertFalse(run.isStopped());
            assertFalse(run.isCurrentInterrupt());
            assertNotSame(current, run.getTask());
            assertEquals(current.getId(), run.getTask().getId());
            String result = probe.check(run.getTask());
            if (java == null) {
                java = run;
                baseline = result;
            } else {
                assertEquals(java.events, run.events);
                assertEquals(baseline, result);
                assertNotSame(java.getTask(), run.getTask());
            }
            Bench.emit(new JSONObject().put("kind", "replay").put("case", name).put("pass", pass)
                    .put("path", run.getExecutionPath()).put("steps", run.getProgress())
                    .put("events", new JSONArray(run.events)).put("result", result));
        }
    }

    // 只接受双精度针脚，避免数值相同却悄悄换了类型。
    private static List<Integer> numbers(PinObject value) {
        List<Integer> result = new ArrayList<>();
        for (PinObject entry : (PinList) value) {
            PinDouble n = (PinDouble) entry;
            assertEquals(n.intValue(), n.doubleValue(), 0);
            result.add(n.intValue());
        }
        return result;
    }

    // 检查列表筛选顺序、重复值、边界值和空列表的零次求值。
    private static void filter(List<Integer> values, List<Integer> expected) throws Exception {
        Task task = new Task();
        PinList list = new PinList(new PinDouble());
        for (int n : values) list.add(new PinDouble(n));
        Variable source = new Variable(list), target = new Variable(new PinList(new PinDouble()));
        task.addVariable(source);
        task.addVariable(target);
        ManualStartAction start = new ManualStartAction();
        GetVariableAction read = new GetVariableAction(source), write = new GetVariableAction(target);
        ListForeachAction loop = new ListForeachAction(TaskCode.newAction(ActionType.LIST_FOREACH, 0, 10));
        NumberGreaterAction gt = new NumberGreaterAction(TaskCode.newAction(ActionType.NUMBER_GREATER, 5, 20));
        IfConditionAction branch = new IfConditionAction();
        ListAddAction add = new ListAddAction();
        for (Action a : List.of(start, read, loop, gt, branch, write, add)) task.addAction(a);
        start.getExecutePin().mutualAddLink(task, loop.getInPin());
        read.getPinByUid(source.getId()).mutualAddLink(task, loop.getPins().get(3));
        Pin element = loop.getPins().get(4);
        element.mutualAddLink(task, gt.getPins().get(0));
        gt.getPins().get(1).setValue(new PinDouble(1));
        gt.getPins().get(3).mutualAddLink(task, branch.getPins().get(2));
        loop.getOutPin().mutualAddLink(task, branch.getInPin());
        branch.getOutPin().mutualAddLink(task, add.getInPin());
        write.getPinByUid(target.getId()).mutualAddLink(task, add.getPins().get(2));
        element.mutualAddLink(task, add.getPins().get(3));
        replay(values.isEmpty() ? "filter-empty" : "filter", task, "JAVA_FALLBACK",
                1 + values.size() + expected.size(), copy -> {
                    assertEquals(values, numbers(copy.getVariable(source.getId()).getSaveValue()));
                    List<Integer> result = numbers(copy.getVariable(target.getId()).getSaveValue());
                    assertEquals(expected, result);
                    assertTrue(numbers(target.getSaveValue()).isEmpty());
                    Pin index = copy.getAction(loop.getId()).getPins().get(5);
                    assertEquals(values.size(), index.getValue(PinInteger.class).intValue());
                    return result.toString();
                });
    }

    @Test public void listFilter() throws Exception {
        filter(List.of(-1, 2, 1, 3, 2), List.of(2, 3, 2));
    }

    @Test public void emptyList() throws Exception {
        filter(List.of(), List.of());
    }

    // JSON 对象取值、负下标截取和动态拼接贯穿可见赋值及主线程变量通知。
    @Test public void textJson() throws Exception {
        Task task = new Task();
        Variable target = new Variable(new PinString("initial"));
        task.addVariable(target);
        ManualStartAction start = new ManualStartAction();
        ParseJsonAction parse = new ParseJsonAction(TaskCode.newAction(ActionType.PARSE_JSON, 0, 10));
        MapGetAction get = new MapGetAction();
        StringSubStringAction slice = new StringSubStringAction();
        StringAppendAction append = new StringAppendAction();
        SetVariableAction write = new SetVariableAction(target);
        for (Action a : List.of(start, parse, get, slice, append, write)) task.addAction(a);
        start.getExecutePin().mutualAddLink(task, write.getInPin());
        parse.getPins().get(0).setValue(new PinFileContentString("{\"name\":\"A红🚀B\",\"other\":\"id\"}"));
        parse.sync(task);
        parse.getPins().get(1).mutualAddLink(task, get.getPins().get(0));
        get.getPins().get(1).setValue(new PinString("name"));
        get.getPins().get(2).mutualAddLink(task, slice.getPins().get(0));
        slice.getPins().get(1).setValue(new PinInteger(2));
        slice.getPins().get(2).setValue(new PinInteger(-2));
        slice.getPins().get(3).mutualAddLink(task, append.getPins().get(1));
        append.getPins().get(0).setValue(new PinString("色"));
        append.addPin(3, new Pin(new PinString("!"), 0, false, true));
        append.getPins().get(2).mutualAddLink(task, write.getPinByUid(target.getId()));
        replay("text-json", task, "JAVA_FALLBACK", 1, copy -> {
            assertTrue(copy.getAction(get.getId()).getPins().get(3).getValue(PinBoolean.class).getValue());
            String result = ((PinString) copy.getVariable(target.getId()).getSaveValue()).getValue();
            assertEquals("色红🚀!", result);
            assertEquals("initial", target.getSaveValue().toString());
            TaskInfoSummary.VariableChangeInfo[] event = new TaskInfoSummary.VariableChangeInfo[1];
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    event[0] = TaskInfoSummary.getInstance().getVariableChangeInfo());
            assertEquals(new TaskInfoSummary.VariableChangeInfo(target.getId(), result), event[0]);
            return result;
        });
    }

    // 自定义参数、返回值均使用独立空容器，运行时必须绑定到调用者的同一对象。
    private static Pin collectionPin(boolean map, boolean out) {
        PinObject value = map ? new PinMap(new PinString(), new PinInteger()) : new PinList(new PinInteger());
        return new Pin(value, 0, out, true);
    }

    // 按集合的真实元素类型检查变更和副本隔离。
    static String contents(PinObject value, boolean changed) {
        if (value instanceof PinMap map) {
            assertEquals(1, map.size());
            int v = ((PinInteger) map.get(new PinString("k"))).intValue();
            assertEquals(changed ? 9 : 7, v);
            return "k=" + v;
        }
        PinList list = (PinList) value;
        assertEquals(changed ? 2 : 1, list.size());
        assertEquals(7, ((PinInteger) list.get(0)).intValue());
        if (changed) assertEquals(9, ((PinInteger) list.get(1)).intValue());
        return list.toString();
    }

    // 一处取值、两路入参、两路返回。写操作经第一路执行，第二路必须即时可见。
    static Task collectionTask(boolean map, boolean mutate) {
        Task root = new Task(), child = new Task();
        child.setTitle("child");
        root.addTask(child);
        PinObject seed = collectionPin(map, false).getValue();
        if (map) ((PinMap) seed).put(new PinString("k"), new PinInteger(7));
        else ((PinList) seed).add(new PinInteger(7));
        Variable source = new Variable(seed);
        root.addVariable(source);
        ManualStartAction start = new ManualStartAction();
        GetVariableAction read = new GetVariableAction(source);
        CustomStartAction first = new CustomStartAction();
        CustomEndAction end = new CustomEndAction();
        Pin a = collectionPin(map, true), b = collectionPin(map, true);
        Pin x = collectionPin(map, false), y = collectionPin(map, false);
        first.addPins(a, b);
        end.addPins(x, y);
        child.addAction(first);
        child.addAction(end);
        a.mutualAddLink(child, x);
        b.mutualAddLink(child, y);
        if (!mutate) {
            first.getOutPin().mutualAddLink(child, end.getInPin());
        } else if (map) {
            MapSetAction set = new MapSetAction();
            child.addAction(set);
            first.getOutPin().mutualAddLink(child, set.getInPin());
            a.mutualAddLink(child, set.getPins().get(2));
            set.getPins().get(3).setValue(new PinString("k"));
            set.getPins().get(4).setValue(new PinInteger(9));
            set.getOutPin().mutualAddLink(child, end.getInPin());
        } else {
            ListAddAction add = new ListAddAction();
            child.addAction(add);
            first.getOutPin().mutualAddLink(child, add.getInPin());
            a.mutualAddLink(child, add.getPins().get(2));
            add.getPins().get(3).setValue(new PinInteger(9));
            add.getOutPin().mutualAddLink(child, end.getInPin());
        }
        ExecuteTaskAction call = new ExecuteTaskAction();
        DelayAction tail = new DelayAction();
        tail.getDelay().setValue(new PinValueArea(0, 0));
        for (Action action : List.of(start, read, call, tail)) root.addAction(action);
        call.setTask(child);
        call.sync(root, child);
        start.getExecutePin().mutualAddLink(root, call.getPinByUid(first.getOutPin().getUid()));
        Pin readPin = read.getPinByUid(source.getId());
        readPin.mutualAddLink(root, call.getPinByUid(a.getUid()));
        readPin.mutualAddLink(root, call.getPinByUid(b.getUid()));
        call.getFirstOutExecutePin().mutualAddLink(root, tail.getInPin());
        return root;
    }

    // 以调用卡上的非执行动态参数为准，逐个核对绑定关系。
    private static void aliases(boolean map, boolean mutate) throws Exception {
        Task root = collectionTask(map, mutate);
        Variable source = root.getVariables().get(0);
        ExecuteTaskAction call = (ExecuteTaskAction) root.getActions(ExecuteTaskAction.class).get(0);
        List<Pin> values = call.getDynamicPins().stream().filter(p -> !p.isVertical()).toList();
        assertEquals(4, values.size());
        String name = (map ? "map" : "list") + (mutate ? "-child-write" : "-child-return");
        replay(name, root, mutate ? "JAVA_FALLBACK" : "RUST_FRAMES", mutate ? 5 : 4, copy -> {
            PinObject runtime = copy.getVariable(source.getId()).getSaveValue();
            Action caller = copy.getAction(call.getId());
            for (Pin p : values) assertSame(runtime, caller.getPinByUid(p.getUid()).getValue());
            assertNotSame(source.getSaveValue(), runtime);
            String result = contents(runtime, mutate);
            PinObject snapshot = (PinObject) runtime.copy();
            if (map) ((PinMap) runtime).clear();
            else ((PinList) runtime).clear();
            assertEquals(result, contents(snapshot, mutate));
            contents(source.getSaveValue(), false);
            return result;
        });
    }

    @Test public void listReturn() throws Exception {
        aliases(false, false);
    }

    @Test public void listWrite() throws Exception {
        aliases(false, true);
    }

    @Test public void mapReturn() throws Exception {
        aliases(true, false);
    }

    @Test public void mapWrite() throws Exception {
        aliases(true, true);
    }
}
