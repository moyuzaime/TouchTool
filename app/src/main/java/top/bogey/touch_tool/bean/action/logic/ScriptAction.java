package top.bogey.touch_tool.bean.action.logic;

import com.google.gson.JsonObject;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.action.parent.SyncAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.script.api.ScriptApi;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.script.ScriptEngineHost;

// 脚本卡（C2）：Rhino 沙箱执行 JavaScript，指令计数 + 截止时间 + 停止标志三重上限；
// 脚本不上主线程，运行在后台线程，结果/错误写输出针脚，失败走「未达成」
public class ScriptAction extends ExecuteAction implements SyncAction {
    private final transient Pin scriptPin = new Pin(new PinString(), R.string.script_action_script);
    private final transient Pin timeoutPin = new Pin(new PinInteger(3), R.string.script_action_timeout, false, false, true);
    private final transient Pin resultPin = new Pin(new PinString(), R.string.script_action_result, true);
    private final transient Pin errorPin = new Pin(new PinString(), R.string.script_action_error_pin, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public ScriptAction() {
        super(ActionType.SCRIPT);
        addPins(scriptPin, timeoutPin, resultPin, errorPin, elsePin);
    }

    public ScriptAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(scriptPin, timeoutPin, resultPin, errorPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinString script = getPinValue(runnable, scriptPin);
        PinInteger timeout = getPinValue(runnable, timeoutPin);

        long timeoutMs = Math.max(timeout.intValue(), 1) * 1000L;
        long deadline = System.currentTimeMillis() + timeoutMs;

        AtomicReference<ScriptEngineHost.Result> resultRef = new AtomicReference<>();
        AtomicBoolean pause = new AtomicBoolean(true);
        // 后台线程执行：脚本（含死循环）只受指令计数与截止时间约束，不阻塞主线程
        ThreadUtil.execute(() -> {
            try {
                ScriptApi api = new ScriptApi(runnable, deadline, runnable::isCurrentInterrupt);
                resultRef.set(ScriptEngineHost.execute(script.getValue(), Map.of("api", api), timeoutMs, runnable::isCurrentInterrupt));
            } catch (Throwable e) {
                resultRef.set(new ScriptEngineHost.Result(null, String.valueOf(e)));
            } finally {
                pause.set(false);
                runnable.resume();
            }
        });
        if (pause.get()) runnable.await();

        // 任务被停止直接返回：不写结果针脚
        if (runnable.isCurrentInterrupt()) return;

        ScriptEngineHost.Result result = resultRef.get();
        if (result == null) {
            resultPin.getValue(PinString.class).setValue("");
            errorPin.getValue(PinString.class).setValue("脚本执行结果为空");
            runnable.addLog(MainApplication.getInstance().getString(R.string.script_action_error, "脚本执行结果为空"));
            executeNext(runnable, elsePin);
            return;
        }

        resultPin.getValue(PinString.class).setValue(result.value == null ? "" : result.value);
        errorPin.getValue(PinString.class).setValue(result.error == null ? "" : result.error);
        if (result.success()) {
            executeNext(runnable, outPin);
        } else {
            runnable.addLog(MainApplication.getInstance().getString(R.string.script_action_error, result.error));
            executeNext(runnable, elsePin);
        }
    }

    @Override
    public void sync(Task context) {
        // 暂无需要同步的配置项
    }
}
