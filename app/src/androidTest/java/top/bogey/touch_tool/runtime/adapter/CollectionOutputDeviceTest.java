package top.bogey.touch_tool.runtime.adapter;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.list.ListAddAction;
import top.bogey.touch_tool.bean.action.list.ListAppendAction;
import top.bogey.touch_tool.bean.action.list.ListChoiceAction;
import top.bogey.touch_tool.bean.action.list.ListForeachAction;
import top.bogey.touch_tool.bean.action.list.ListRemoveAction;
import top.bogey.touch_tool.bean.action.list.ListSetAction;
import top.bogey.touch_tool.bean.action.logic.ForLoopAction;
import top.bogey.touch_tool.bean.action.map.MapAppendAction;
import top.bogey.touch_tool.bean.action.map.MapForeachAction;
import top.bogey.touch_tool.bean.action.map.MapRemoveAction;
import top.bogey.touch_tool.bean.action.map.MapSetAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.runtime.engine.EngineDiagnostics;
import top.bogey.touch_tool.runtime.engine.EngineOptions;
import top.bogey.touch_tool.runtime.nativecore.RustCore;
import top.bogey.touch_tool.service.ITaskListener;
import top.bogey.touch_tool.service.TaskRunnable;

import static org.junit.Assert.*;

/** 返回的容器可能已被其他变量或针脚引用。下一次入栈只能重置本动作的输出。 */
public class CollectionOutputDeviceTest {
    private long handles = -1;

    @Before public void setup() {
        Bench.require("r19");
        handles = RustCore.activeHandles();
    }

    @After public void cleanup() {
        if (handles < 0) return;
        EngineOptions.configure(false);
        assertEquals(0, EngineDiagnostics.snapshot().activeRuns());
        assertEquals(0, EngineOptions.leasedBytes());
        assertEquals(handles, RustCore.activeHandles());
    }

    // 两种成员分别放入列表与字典。0 只用作空模板。
    private static PinObject member(boolean map, int value) {
        if (map) {
            PinMap nested = new PinMap(new PinInteger(), new PinInteger());
            if (value != 0) nested.put(new PinInteger(42), new PinInteger(value));
            return nested;
        }
        PinList nested = new PinList(new PinInteger());
        if (value != 0) nested.add(new PinInteger(value));
        return nested;
    }

    private static void intact(PinObject value, int expected) {
        if (value instanceof PinMap map) {
            assertEquals(1, map.size());
            assertEquals(new PinInteger(expected), map.get(new PinInteger(42)));
        } else {
            assertEquals(1, ((PinList) value).size());
            assertEquals(new PinInteger(expected), ((PinList) value).get(0));
        }
    }

    // 必须换空容器并保留真实类型模板，不能只跳过 reset 而让上一轮的结果残留。
    private static void detached(Pin output, PinObject old) {
        assertNotSame(old, output.getValue());
        if (old instanceof PinMap map) {
            PinMap value = output.getValue(PinMap.class);
            assertTrue(value.isEmpty());
            assertSame(map.getKeyType(), value.getKeyType());
            assertSame(map.getValueType(), value.getValueType());
        } else {
            PinList value = output.getValue(PinList.class);
            assertTrue(value.isEmpty());
            assertSame(((PinList) old).getValueType(), value.getValueType());
        }
    }

    private static PinObject item(PinObject source, int index) {
        return source instanceof PinMap map ? map.get(new PinInteger(index)) : ((PinList) source).get(index - 1);
    }

    // FOR 连续执行两次同一张卡。旧值经数据线进入另一个变量，第二次入栈不得清空第一次返回的成员。
    private static void writes(boolean dictionary, boolean replace, boolean nestedMap) {
        Task task = new Task();
        PinObject seed;
        if (dictionary) {
            PinMap map = new PinMap(new PinInteger(), member(nestedMap, 0));
            for (int i = 1; i <= 2; i++) map.put(new PinInteger(i), member(nestedMap, i));
            seed = map;
        } else {
            PinList list = new PinList(member(nestedMap, 0));
            for (int i = 1; i <= 2; i++) list.add(member(nestedMap, i));
            seed = list;
        }
        Variable source = new Variable(seed);
        Variable retained = new Variable(new PinList(member(nestedMap, 0)));
        task.addVariable(source);
        task.addVariable(retained);
        ManualStartAction start = new ManualStartAction();
        ForLoopAction loop = new ForLoopAction();
        ExecuteAction write = dictionary ? (replace ? new MapSetAction() : new MapRemoveAction())
                : (replace ? new ListSetAction() : new ListRemoveAction());
        ListAddAction keep = new ListAddAction();
        GetVariableAction read = new GetVariableAction(source), target = new GetVariableAction(retained);
        DelayAction end = new DelayAction();
        end.getDelay().setValue(new PinValueArea(0, 0));
        for (Action action : List.of(start, loop, write, keep, end, read, target)) task.addAction(action);
        start.getExecutePin().mutualAddLink(task, loop.getInPin());
        loop.getPins().get(4).setValue(new PinInteger(2));
        loop.getOutPin().mutualAddLink(task, write.getInPin());
        loop.getPins().get(7).mutualAddLink(task, end.getInPin());
        write.getOutPin().mutualAddLink(task, keep.getInPin());
        read.getPins().get(0).mutualAddLink(task, write.getPins().get(2));
        if (dictionary || replace) loop.getPins().get(6).mutualAddLink(task, write.getPins().get(3));
        else write.getPins().get(3).setValue(new PinInteger(1));
        if (replace) write.getPins().get(4).setValue(member(nestedMap, 99));
        target.getPins().get(0).mutualAddLink(task, keep.getPins().get(2));
        int result = dictionary && !replace ? 4 : 5;
        write.getPins().get(result).mutualAddLink(task, keep.getPins().get(3));

        for (boolean rust : new boolean[]{false, true}) {
            EngineOptions.configure(rust);
            TaskRunnable run = new TaskRunnable(task, start);
            run.setDebug(false);
            PinObject[] previous = new PinObject[2];
            task.execute(run, start, ok -> {
                assertTrue(ok);
                PinObject input = run.getTask().getVariable(source.getId()).getSaveValue();
                previous[0] = item(input, 1);
                previous[1] = item(input, 2);
            });
            assertEquals(run.getExecutionFallback(), rust ? "RUST_FRAMES" : "JAVA", run.getExecutionPath());
            assertEquals(6, run.getProgress());
            PinList held = (PinList) run.getTask().getVariable(retained.getId()).getSaveValue();
            assertEquals(2, held.size());
            ExecuteAction current = (ExecuteAction) run.getTask().getAction(write.getId());
            Pin output = current.getPins().get(result);
            assertSame(previous[1], output.getValue());
            current.resetReturnValue(run, current.getInPin());
            detached(output, previous[1]);
            for (int i = 0; i < previous.length; i++) {
                assertSame(previous[i], held.get(i));
                intact(held.get(i), i + 1);
                intact(item(source.getSaveValue(), i + 1), i + 1);
            }
        }
    }

    @Test public void listOldValues() {
        for (boolean replace : new boolean[]{false, true})
            for (boolean nestedMap : new boolean[]{false, true}) writes(false, replace, nestedMap);
    }

    @Test public void mapOldValues() {
        for (boolean replace : new boolean[]{false, true})
            for (boolean nestedMap : new boolean[]{false, true}) writes(true, replace, nestedMap);
    }

    // 单卡使用真实任务栈，避免序列化改变用于身份断言的原始引用。
    private static TaskRunnable prepare(ExecuteAction action) {
        Task task = new Task();
        ManualStartAction start = new ManualStartAction();
        task.addAction(start);
        task.addAction(action);
        TaskRunnable run = new TaskRunnable(task, start);
        run.setDebug(false);
        run.pushStack(task, start);
        return run;
    }

    // 跳出入口保留当前值，下一轮的正常入口解绑元素。字典键一并覆盖，防止原键被清空破坏查找。
    @Test public void foreachMembers() {
        for (boolean nestedMap : new boolean[]{false, true}) {
            PinObject element = member(nestedMap, 7), key = member(!nestedMap, 9);
            PinList list = new PinList(member(nestedMap, 0));
            list.add(element);
            PinMap map = new PinMap(member(!nestedMap, 0), member(nestedMap, 0));
            map.put(key, element);
            for (ExecuteAction action : List.of(new ListForeachAction(), new MapForeachAction())) {
                TaskRunnable run = prepare(action);
                boolean isMap = action instanceof MapForeachAction;
                action.getPins().get(3).setValue(isMap ? map : list);
                action.resetReturnValue(run, action.getInPin());
                action.execute(run, action.getInPin());
                Pin value = action.getPins().get(isMap ? 5 : 4);
                action.resetReturnValue(run, action.getPins().get(2));
                assertSame(element, value.getValue());
                if (isMap) assertSame(key, action.getPins().get(4).getValue());
                action.resetReturnValue(run, action.getInPin());
                detached(value, element);
                if (isMap) detached(action.getPins().get(4), key);
                assertSame(element, list.get(0));
                assertSame(element, map.get(key));
                intact(element, 7);
                intact(key, 9);
            }
        }
    }

    // 拼接只复制外层。删除或替换后的旧标量仍归来源和其他槽位使用，第二轮不能将它清零。
    @Test public void sharedScalars() {
        for (boolean dictionary : new boolean[]{false, true}) {
            for (boolean replace : new boolean[]{false, true}) {
                PinInteger member = new PinInteger(7), key = new PinInteger(1);
                PinMap map = new PinMap(new PinInteger(), new PinInteger());
                PinList list = new PinList(new PinInteger());
                if (dictionary) map.put(key, member);
                else list.add(member);
                ExecuteAction append = dictionary ? new MapAppendAction() : new ListAppendAction();
                TaskRunnable run = prepare(append);
                append.getPins().get(2).setValue(dictionary ? map : list);
                append.getPins().get(3).setValue(dictionary ? map : list);
                append.resetReturnValue(run, append.getInPin());
                append.execute(run, append.getInPin());
                PinObject joined = append.getPins().get(5).getValue();
                assertSame(member, item(joined, 1));
                ExecuteAction write = dictionary ? (replace ? new MapSetAction() : new MapRemoveAction())
                        : (replace ? new ListSetAction() : new ListRemoveAction());
                run.getTask().addAction(write);
                write.getPins().get(2).setValue(joined);
                write.getPins().get(3).setValue(key);
                if (replace) write.getPins().get(4).setValue(new PinInteger(99));
                write.resetReturnValue(run, write.getInPin());
                write.execute(run, write.getInPin());
                Pin previous = write.getPins().get(dictionary && !replace ? 4 : 5);
                assertSame(member, previous.getValue());
                write.resetReturnValue(run, previous);
                assertSame(member, previous.getValue());
                write.resetReturnValue(run, write.getInPin());
                assertNotSame(member, previous.getValue());
                assertEquals(0, previous.getValue(PinInteger.class).intValue());
                assertEquals(7, member.intValue());
                assertSame(member, dictionary ? map.get(key) : list.get(0));
                if (!dictionary) assertSame(member, item(joined, replace ? 2 : 1));
            }
        }
    }

    // 每次进入循环体时观察已发布的输出。空成员不能跳过迭代，或重复上一个非空值。
    @Test public void foreachNullMembers() {
        for (boolean dictionary : new boolean[]{false, true}) {
            ExecuteAction loop = dictionary ? new MapForeachAction() : new ListForeachAction();
            TaskRunnable run = prepare(loop);
            DelayAction body = new DelayAction();
            body.getDelay().setValue(new PinValueArea(0, 0));
            run.getTask().addAction(body);
            loop.getOutPin().mutualAddLink(run.getTask(), body.getInPin());
            if (dictionary) {
                PinMap input = new PinMap(new PinInteger(), new PinInteger());
                input.put(new PinInteger(7), new PinInteger(9));
                input.put(null, new PinInteger(10));
                input.put(new PinInteger(8), null);
                loop.getPins().get(3).setValue(input);
            } else {
                PinList input = new PinList(new PinInteger());
                input.add(new PinInteger(9));
                input.add(null);
                input.add(new PinInteger(10));
                loop.getPins().get(3).setValue(input);
            }
            loop.getPins().get(4).setValue(new PinInteger());
            loop.getPins().get(5).setValue(new PinInteger());
            List<Integer> left = new ArrayList<>(), right = new ArrayList<>();
            run.addListener(new ITaskListener() {
                @Override public void onExecute(TaskRunnable task, Action action, int progress) {
                    assertSame(body, action);
                    left.add(loop.getPins().get(4).getValue(PinInteger.class).intValue());
                    right.add(loop.getPins().get(5).getValue(PinInteger.class).intValue());
                }
            });
            loop.resetReturnValue(run, loop.getInPin());
            loop.execute(run, loop.getInPin());
            assertEquals(3, run.getProgress());
            assertEquals(dictionary ? List.of(7, 0, 8) : List.of(9, 0, 10), left);
            assertEquals(dictionary ? List.of(9, 10, 0) : List.of(1, 2, 3), right);
        }
    }

    // 仅构造已选择的结果并调用 reset，不执行选择卡或请求悬浮窗。
    @Test public void choiceWithoutUi() {
        for (boolean nestedMap : new boolean[]{false, true}) {
            var choice = new ListChoiceAction();
            var run = prepare(choice);
            PinList source = new PinList(member(nestedMap, 0));
            PinObject selected = member(nestedMap, 8);
            source.add(selected);
            choice.getPins().get(2).setValue(source);
            Pin output = choice.getPins().get(8);
            output.setValue(selected);
            choice.resetReturnValue(run, output);
            assertSame(selected, output.getValue());
            choice.resetReturnValue(run, choice.getInPin());
            detached(output, selected);
            assertSame(selected, source.get(0));
            intact(selected, 8);
        }
    }
}
