package top.bogey.touch_tool.bean.action.app;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.service.TaskRunnable;

// 运行中切屏（D2）：把当前虚拟屏上的应用任务挪回主屏，或把主屏上的目标应用收进虚拟屏。
// 成功后同步刷新 TaskRunnable.displayId（切回主屏会释放屏、切到虚拟屏会临时租屏）。
public class MoveAppDisplayAction extends ExecuteAction {
    private final transient Pin targetPin = new Pin(
            new PinSingleSelect(R.array.display_move_target), R.string.move_app_display_action_target);
    private final transient Pin appPin = new Pin(new PinApplication(PinSubType.SINGLE_APP),
            R.string.move_app_display_action_app, false, false, true);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);

    public MoveAppDisplayAction() {
        super(ActionType.MOVE_APP_DISPLAY);
        addPins(targetPin, appPin, elsePin);
    }

    public MoveAppDisplayAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(targetPin, appPin, elsePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect target = getPinValue(runnable, targetPin);
        PinApplication app = getPinValue(runnable, appPin);
        String packageName = app == null ? null : app.getPackageName();
        boolean moved;
        if (target.getIndex() == 0) {
            moved = runnable.moveAppToMainDisplay();
            runnable.addLog(moved ? "已把应用移到主屏" : "移到主屏失败：当前通道不支持或没有目标任务");
        } else {
            moved = runnable.moveAppToVirtualDisplay(packageName);
            runnable.addLog(moved ? "已把应用移到虚拟屏" : "移到虚拟屏失败，检查特权通道与目标应用");
        }
        executeNext(runnable, moved ? outPin : elsePin);
    }
}
