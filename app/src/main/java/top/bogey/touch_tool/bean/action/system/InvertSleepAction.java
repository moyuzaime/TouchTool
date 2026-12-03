package top.bogey.touch_tool.bean.action.system;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.InvertSleepController;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;

/**
 * 倒立息屏功能卡：执行时把开关、翻转角度、去抖时长与生效范围写入功能设置，
 * 再通知 InvertSleepController 重新加载参数；无障碍未启用时只落库，服务可用后自动生效。
 */
public class InvertSleepAction extends ExecuteAction {
    // 与 R.array.invert_sleep_angle 的下标对应
    private final static int[] ANGLE_DEGREES = {20, 30, 45};
    // 与 R.array.invert_sleep_dwell 的下标对应（0=立即 1/2/3 秒）
    private final static int DWELL_MAX_INDEX = 3;

    private final transient Pin enablePin = new Pin(new PinBoolean(true), R.string.invert_sleep_action_enable);
    // 下拉选项只能手动选，避免连到选项不一致的单选针脚上
    private final transient Pin anglePin = new NotLinkAblePin(new PinSingleSelect(R.array.invert_sleep_angle, 1), R.string.invert_sleep_action_angle);
    private final transient Pin dwellPin = new NotLinkAblePin(new PinSingleSelect(R.array.invert_sleep_dwell), R.string.invert_sleep_action_dwell);
    private final transient Pin scopePin = new Pin(new PinBoolean(true), R.string.invert_sleep_action_scope);

    public InvertSleepAction() {
        super(ActionType.INVERT_SLEEP);
        addPins(enablePin, anglePin, dwellPin, scopePin);
    }

    public InvertSleepAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(enablePin, anglePin, dwellPin, scopePin);
    }

    // 供控制器做归属校验：卡片保存的开关值（不等于运行期最终状态）
    public boolean isCardEnabled() {
        return enablePin.getValue(PinBoolean.class).getValue();
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinBoolean enableValue = getPinValue(runnable, enablePin);
        PinSingleSelect angleValue = getPinValue(runnable, anglePin);
        PinSingleSelect dwellValue = getPinValue(runnable, dwellPin);
        PinBoolean scopeValue = getPinValue(runnable, scopePin);

        boolean enable = enableValue.getValue();
        int angle = Math.clamp(angleValue.getIndex(), 0, ANGLE_DEGREES.length - 1);
        int dwell = Math.clamp(dwellValue.getIndex(), 0, DWELL_MAX_INDEX);
        boolean scope = scopeValue.getValue();

        // 写入内部设置键：设置页已移除，卡片是该功能唯一的配置入口
        // 归属任务用于「任务关闭/删除后自动关闭功能」：记录最后一次开启它的顶层任务
        Task runningTask = runnable.getTask();
        Task topTask = runningTask.getTopParent();
        String ownerId = (topTask != null ? topTask : runningTask).getId();
        SettingSaver.INVERT_SLEEP_OWNER.set(enable ? ownerId : "");
        SettingSaver.INVERT_SLEEP_ENABLED.set(enable);
        SettingSaver.INVERT_SLEEP_ANGLE.set(angle);
        SettingSaver.INVERT_SLEEP_DWELL.set(dwell);
        SettingSaver.INVERT_SLEEP_SCOPE.set(scope);
        // 控制器按新参数重建判定；服务未连接时这里直接返回，设置已落库
        InvertSleepController.refresh();

        // 无障碍没连时功能不会运行，记一条日志方便排查（设置已经保存）
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) {
            runnable.addLog(MainApplication.getInstance().getString(R.string.invert_sleep_action_no_service));
        }

        String dwellText = MainApplication.getInstance().getResources().getStringArray(R.array.invert_sleep_dwell)[dwell];
        String scopeText = MainApplication.getInstance().getString(scope ? R.string.invert_sleep_scope_on : R.string.invert_sleep_scope_off);
        // refresh 里的归属校验可能把开关关掉，按最终生效状态写日志
        boolean applied = SettingSaver.INVERT_SLEEP_ENABLED.get();
        runnable.addLog(MainApplication.getInstance().getString(R.string.invert_sleep_action_applied,
                MainApplication.getInstance().getString(applied ? R.string.invert_sleep_action_on : R.string.invert_sleep_action_off),
                ANGLE_DEGREES[angle], dwellText, scopeText));

        executeNext(runnable, outPin);
    }
}
