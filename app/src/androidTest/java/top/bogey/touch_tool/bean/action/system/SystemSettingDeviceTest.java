package top.bogey.touch_tool.bean.action.system;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.string.StringAppendAction;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.ui.blueprint.code.TaskCode;

import static org.junit.Assert.*;

/** 仅运行受控后端，不启动任务、不写设备设置、不执行命令。 */
public class SystemSettingDeviceTest {
    @Before public void setup() {
        Bench.require("settings");
    }

    // 真实构造器和任务代码回读。入口只用于还原连线，绝不从入口启动任务。
    private static void verify(String name, int channel, String... expected) throws Exception {
        Task source = new Task();
        ManualStartAction start = new ManualStartAction();
        StringAppendAction input = new StringAppendAction();
        SystemSettingAction card = new SystemSettingAction(TaskCode.newAction(ActionType.SYSTEM_SETTING, 0, 12));
        DelayAction tail = new DelayAction();
        for (Action action : List.of(start, input, card, tail)) source.addAction(action);
        start.getExecutePin().mutualAddLink(source, card.getInPin());
        card.getOutPin().mutualAddLink(source, tail.getInPin());
        tail.getDelay().setValue(new PinValueArea(0, 0));
        input.getPins().get(0).setValue(new PinString("1"));
        input.getPins().get(1).setValue(new PinString("2"));
        input.getPins().get(2).mutualAddLink(source, card.getPins().get(3));
        card.getPins().get(2).getValue(PinSingleSelect.class).setIndex(0);
        if (channel != 0) card.getPins().get(4).getValue(PinSingleSelect.class).setIndex(channel);
        Task task = new Task();
        task.setId(source.getId());
        TaskCode.apply(task, TaskCode.dump(source));
        SystemSettingAction restored = (SystemSettingAction) task.getAction(card.getId());
        assertEquals(5, restored.getPins().size());
        for (int i = 0; i < 5; i++) assertEquals(card.getPins().get(i).getId(), restored.getPins().get(i).getId());
        PinSingleSelect choice = restored.getPins().get(4).getValue(PinSingleSelect.class);
        assertEquals(List.of("自动", "系统 API", "Shell（root/Shizuku）"), choice.getOptions());
        assertEquals(channel, choice.getIndex());
        assertEquals(20, restored.getPins().get(2).getValue(PinSingleSelect.class).getOptions().size());

        List<String> events = new ArrayList<>();
        TaskRunnable run = new TaskRunnable(task, (ManualStartAction) task.getAction(start.getId())) {
            @Override public void addCalculateProgress(Action action) {
                assertEquals(input.getId(), action.getId());
                super.addCalculateProgress(action);
                events.add("input");
                if (name.equals("stop")) stopCurrent();
            }

            @Override public void addLog(String message) {
                MainApplication app = MainApplication.getInstance();
                String label = switch (name) {
                    case "unknown" -> app.getString(R.string.system_setting_action_unknown);
                    case "rejected" -> app.getString(R.string.system_setting_action_fail,
                            app.getString(R.string.system_setting_action_api_rejected));
                    case "unavailable" -> app.getString(R.string.system_setting_action_shell_invalid);
                    default -> app.getString(R.string.system_setting_action_success, "screen_brightness", "12");
                };
                assertEquals(label, message);
                events.add("log");
            }

            @Override public void addExecuteProgress(Action action) {
                assertEquals(tail.getId(), action.getId());
                super.addExecuteProgress(action);
                events.add("next");
            }
        };
        run.setDebug(false);
        run.pushStack(task, task.getAction(start.getId()));
        try {
            restored.executeSetting(run, new SystemSettingWriter.Backend() {
                @Override public boolean canWrite(String namespace) {
                    assertEquals("system", namespace);
                    events.add("permission");
                    return !name.equals("denied");
                }

                @Override public boolean put(SystemSettingWriter.SettingDef def, Object value) {
                    assertEquals("screen_brightness", def.key());
                    assertEquals(12, value);
                    events.add("api");
                    if (name.equals("unknown")) throw new IllegalStateException();
                    return !(name.equals("rejected") || name.equals("fallback"));
                }

                @Override public Function<String, CmdResult> shell() {
                    events.add("service");
                    if (name.equals("unavailable")) return null;
                    return command -> {
                        assertEquals("settings put system screen_brightness '12'", command);
                        events.add("shell");
                        return new CmdResult(true, "");
                    };
                }
            });
        } finally {
            run.popStack();
        }
        assertEquals(List.of(expected), events);
        Bench.emit(new JSONObject().put("kind", "settings").put("case", name)
                .put("channel", channel).put("events", new JSONArray(events)));
    }

    // 显式通道在成功、拒绝和特权服务缺失时也不能跨通道提交。
    @Test public void explicitChannels() throws Exception {
        verify("api", 1, "input", "permission", "api", "log", "next");
        verify("rejected", 1, "input", "permission", "api", "log", "next");
        verify("shell", 2, "input", "service", "shell", "log", "next");
        verify("unavailable", 2, "input", "service", "log", "next");
    }

    // 自动模式只在拒绝和未授权时切换。中断不触发提交或下一张卡。
    @Test public void automaticAndStopped() throws Exception {
        verify("automatic", 0, "input", "permission", "api", "log", "next");
        verify("fallback", 0, "input", "permission", "api", "service", "shell", "log", "next");
        verify("denied", 0, "input", "permission", "service", "shell", "log", "next");
        verify("unknown", 0, "input", "permission", "api", "log", "next");
        verify("stop", 0, "input");
    }
}
