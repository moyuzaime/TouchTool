package top.bogey.touch_tool.bean.action.start;

import android.app.KeyguardManager;
import android.content.Context;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinFloat;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.special_pin.NotLinkAblePin;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskInfoSummary;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.sensor.InvertDetector;

/**
 * 倒立开始卡：姿态判定由 MonitorService 完成（含亮屏快判与持续监听），
 * 这里只按本卡参数做过滤——角度档、生效范围、亮屏时是否复判——通过后启动任务。
 * 本卡不执行任何息屏动作，息屏交给蓝图里的「熄屏」卡。
 */
public class InvertStartAction extends StartAction {
    // 三个参数都要在 ready() 里按存储值过滤，不能用连线值，所以全部不可连线
    private final transient Pin anglePin = new NotLinkAblePin(new PinSingleSelect(R.array.invert_angle, InvertDetector.DEFAULT_ANGLE_INDEX), R.string.invert_start_action_angle);
    private final transient Pin scopePin = new NotLinkAblePin(new PinBoolean(true), R.string.invert_start_action_scope);
    private final transient Pin wakePin = new NotLinkAblePin(new PinBoolean(true), R.string.invert_start_action_wake);
    private final transient Pin angleValuePin = new Pin(new PinFloat(), R.string.invert_start_action_angle_value, true);

    public InvertStartAction() {
        super(ActionType.INVERT_START);
        addPins(anglePin, scopePin, wakePin, angleValuePin);
    }

    public InvertStartAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(anglePin, scopePin, wakePin, angleValuePin);
        // 老任务存档里带的是旧档位文案（选项随针脚一起序列化），按原下标换成当前文案
        refreshAngleOptions();
    }

    private void refreshAngleOptions() {
        PinSingleSelect select = anglePin.getValue(PinSingleSelect.class);
        int index = select.getIndex();
        select.setOptions(new ArrayList<>(Arrays.asList(MainApplication.getInstance().getResources().getStringArray(R.array.invert_angle))));
        select.setIndex(index);
    }

    @Override
    public boolean ready() {
        TaskInfoSummary.InvertInfo info = TaskInfoSummary.getInstance().getInvertInfo();
        if (info == null) return false;
        // 只响应本卡角度档的命中：MonitorService 按档各跑一个判定器，同一帧可能上报多档
        if (info.angleIndex() != getAngleIndex()) return false;
        // 亮屏快判触发时，没勾「亮屏时立即复判」的任务不响应
        if (info.fromScreenOn() && !wakePin.getValue(PinBoolean.class).getValue()) return false;
        // 角度档过滤：上报值要落在本档的倒立带内（防档位上报与过滤不一致）
        if (!info.inBand(getTriggerDegree())) return false;
        return inScope();
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        super.execute(runnable, pin);
        TaskInfoSummary.InvertInfo info = TaskInfoSummary.getInstance().getInvertInfo();
        // 输出本次触发的偏离角（0=完全倒立），便于日志与后续条件使用
        angleValuePin.getValue(PinFloat.class).setValue(info == null ? 0f : info.deviationDegrees());
        executeNext(runnable, executePin);
    }

    private int getAngleIndex() {
        return Math.clamp(anglePin.getValue(PinSingleSelect.class).getIndex(), 0, InvertDetector.ANGLE_DEGREES.length - 1);
    }

    private int getTriggerDegree() {
        return InvertDetector.ANGLE_DEGREES[getAngleIndex()];
    }

    // 生效范围：勾选「仅桌面与锁屏」时，只在锁屏或桌面触发
    private boolean inScope() {
        if (!scopePin.getValue(PinBoolean.class).getValue()) return true;
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null) return false;
        KeyguardManager keyguard = (KeyguardManager) service.getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard != null && keyguard.isKeyguardLocked()) return true;
        TaskInfoSummary summary = TaskInfoSummary.getInstance();
        TaskInfoSummary.PackageActivity activity = summary.getPackageActivity();
        return activity != null && summary.isLauncherApp(activity.packageName());
    }
}
