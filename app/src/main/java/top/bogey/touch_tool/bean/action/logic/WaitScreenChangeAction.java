package top.bogey.touch_tool.bean.action.logic;

import android.graphics.Rect;
import android.os.SystemClock;

import com.google.gson.JsonObject;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.utils.screen.FrameMath;

// 等待画面变化/换页/稳定：像素网格 + dHash 感知哈希（C2），支持 ROI 与变化格阈值
public class WaitScreenChangeAction extends ExecuteAction {
    private final transient Pin typePin = new Pin(new PinSingleSelect(R.array.screen_change_type), R.string.screen_change_wait_action_type);
    private final transient Pin timeoutPin = new Pin(new PinInteger(10), R.string.screen_change_wait_action_timeout);
    private final transient Pin elsePin = new Pin(new PinExecute(), R.string.node_touch_action_else, true);
    // C2 新增：ROI（默认整屏）与变化格阈值（默认 3）
    private final transient Pin roiPin = new Pin(new PinArea(), R.string.screen_change_wait_action_roi, false, false, true);
    private final transient Pin thresholdPin = new Pin(new PinInteger(FrameMath.CHANGED_CELLS), R.string.screen_change_wait_action_threshold, false, false, true);

    public WaitScreenChangeAction() {
        super(ActionType.WAIT_SCREEN_CHANGE);
        addPins(typePin, timeoutPin, elsePin, roiPin, thresholdPin);
    }

    public WaitScreenChangeAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(typePin, timeoutPin, elsePin, roiPin, thresholdPin);
    }

    @Override
    public void execute(TaskRunnable runnable, Pin pin) {
        PinSingleSelect typeValue = getPinValue(runnable, typePin);
        PinInteger timeoutValue = getPinValue(runnable, timeoutPin);
        PinArea roiValue = getPinValue(runnable, roiPin);
        PinInteger thresholdValue = getPinValue(runnable, thresholdPin);
        int type = typeValue.getIndex();
        int timeoutSeconds = Math.max(1, Math.min(120, timeoutValue.intValue()));
        int threshold = Math.max(1, Math.min(FrameMath.GRID_COLUMNS * FrameMath.GRID_ROWS, thresholdValue.intValue()));
        Rect roi = roiValue == null ? null : roiValue.getRegionOrNull();
        long end = SystemClock.uptimeMillis() + timeoutSeconds * 1000L;

        Object token = new Object();
        DisplaySession session = runnable.addFrameConsumer(token);
        ScreenFrame base = null;
        boolean met = false;
        long stableSince = SystemClock.uptimeMillis();
        int lastChanged = 0;
        int lastHashDistance = 0;
        float lastRatio = 0;
        FrameMath.Result lastResult = null;
        try {
            while (!runnable.isCurrentInterrupt() && SystemClock.uptimeMillis() < end) {
                ScreenFrame current = runnable.acquireVisionFrame();
                long now = SystemClock.uptimeMillis();
                if (current.bitmap() == null) {
                    current.close();
                    stableSince = now;
                    runnable.sleep(200);
                    continue;
                }
                // 比较期间同时持有两帧。换屏后重设基准，比较抛错或被停止也归还两份租约。
                try (ScreenFrame previous = base) {
                    base = current;
                    if (previous == null || !sameGeometry(previous, current)) {
                        stableSince = now;
                    } else {
                        // 同一来源的同一帧没有变化，缓存回退时无需再逐像素采样。
                        lastResult = previous.version() > 0 && previous.version() == current.version()
                                ? FrameMath.ofCounts(0, FrameMath.GRID_COLUMNS * FrameMath.GRID_ROWS)
                                : FrameMath.compare(previous.bitmap(), current.bitmap(), roi, threshold, FrameMath.HASH_CHANGED);
                        lastChanged = lastResult.changedCells;
                        lastHashDistance = lastResult.hashDistance;
                        lastRatio = lastResult.ratio;
                        if (!current.isCurrent(runnable)) {
                            stableSince = now;
                        } else if (type == 2) {
                            if (lastResult.changed) stableSince = now;
                            met = now - stableSince >= 600;
                        } else {
                            met = type == 1 ? lastResult.pageChanged : lastResult.changed;
                        }
                    }
                }
                if (met) break;
                runnable.sleep(200);
            }
        } finally {
            if (base != null) base.close();
            if (session != null) session.removeConsumer(token);
        }

        runnable.addLog("等待屏幕变化：" + (met ? "已达成" : "超时")
                + "，变化格 " + lastChanged + "（阈值 " + threshold + "）"
                + "，dHash 距离 " + lastHashDistance
                + (lastResult == null ? "" : "，占比 " + (int) (lastRatio * 100) + "%"));
        executeNext(runnable, met ? outPin : elsePin);
    }

    // 尺寸、方向或会话变化时重新取基准帧。
    private static boolean sameGeometry(ScreenFrame left, ScreenFrame right) {
        if (left.bitmap().getWidth() != right.bitmap().getWidth()
                || left.bitmap().getHeight() != right.bitmap().getHeight()) return false;
        return left.sameSource(right);
    }
}
