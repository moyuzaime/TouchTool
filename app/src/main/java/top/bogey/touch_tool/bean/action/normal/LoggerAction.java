package top.bogey.touch_tool.bean.action.normal;

import android.graphics.Point;
import android.util.Size;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.other.log.LogInfo;
import top.bogey.touch_tool.bean.other.log.NormalLog;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.pin.special_pin.ShowAblePin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.custom.float_view.ToastFloatView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;

public class LoggerAction extends ExecuteAction {
    private final transient Pin logPin = new Pin(new PinString(), R.string.log_action_text);
    private final transient Pin showPin = new Pin(new PinBoolean(true), R.string.log_action_show, false, false, true);
    // 悬浮窗锚点只保留「提示框哪个点固定」这一层含义，位置一律存屏幕绝对坐标
    private final transient Pin anchorPin = new LogShowAblePin(new PinSingleSelect(R.array.anchor, 7), R.string.log_action_alignment, false, false, true);
    private final transient Pin showPosPin = new LogShowAblePin(new PinPoint(), R.string.log_action_position, false, false, true);
    private final transient Pin savePin = new Pin(new PinBoolean(true), R.string.log_action_save, false, false, true);

    public LoggerAction() {
        super(ActionType.LOG);
        Size size = DisplayUtil.getScreenSize(MainApplication.getInstance());
        // 绝对锚点位置：水平居中、屏幕底部往上 1/5，配合默认「下」对齐点与旧观感一致
        showPosPin.getValue(PinPoint.class).setValue(new Point(size.getWidth() / 2, size.getHeight() * 4 / 5));
        addPins(logPin, showPin, anchorPin, showPosPin, savePin);
    }

    public LoggerAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(logPin, showPin, anchorPin, showPosPin, savePin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinObject logObject = getPinValue(runnable, logPin);
        PinBoolean show = getPinValue(runnable, showPin);
        PinSingleSelect anchor = getPinValue(runnable, anchorPin);
        PinPoint showPos = getPinValue(runnable, showPosPin);
        PinBoolean save = getPinValue(runnable, savePin);

        if (show.getValue()) {
            // 屏幕基准固定为左上角，showPos 即锚点的屏幕绝对坐标
            ToastFloatView.showToastAt(logObject.toString(), EAnchor.values()[anchor.getIndex()], showPos.getValue());
        }

        if (save.getValue()) {
            runnable.addLog(new LogInfo(new NormalLog(logObject.toString())), 0);
        }

        executeNext(runnable, outPin);
    }

    public Pin getLogPin() {
        return logPin;
    }

    public Pin getShowPin() {
        return showPin;
    }

    public Pin getAnchorPin() {
        return anchorPin;
    }

    public Pin getShowPosPin() {
        return showPosPin;
    }

    // 位置选择器按当前对齐点还原/保存提示框锚点
    public EAnchor getAnchor() {
        return EAnchor.values()[anchorPin.getValue(PinSingleSelect.class).getIndex()];
    }

    // 当前锚点的屏幕绝对坐标
    public Point getShowPos() {
        return showPosPin.getValue(PinPoint.class).getValue();
    }

    public boolean switchLog() {
        boolean show = showPin.getValue(PinBoolean.class).getValue();
        show = !show;
        showPin.setValue(new PinBoolean(show));
        savePin.setValue(new PinBoolean(show));
        return show;
    }

    public boolean getLogSwitch() {
        return showPin.getValue(PinBoolean.class).getValue();
    }

    // 位置/对齐点只在弹出提示开启时有意义，收起对应两行
    private static class LogShowAblePin extends ShowAblePin {
        public LogShowAblePin(PinBase value, int titleId, boolean out, boolean dynamic, boolean hide) {
            super(value, titleId, out, dynamic, hide);
        }

        @Override
        public boolean showAble(Task context) {
            LoggerAction action = (LoggerAction) context.getAction(getOwnerId());
            return action != null && action.getLogSwitch();
        }
    }
}
