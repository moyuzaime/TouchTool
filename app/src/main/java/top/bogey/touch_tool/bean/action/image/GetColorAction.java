package top.bogey.touch_tool.bean.action.image;

import android.graphics.Bitmap;
import android.graphics.Point;
import android.os.Build;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.CalculateAction;
import top.bogey.touch_tool.bean.action.system.SwitchCaptureAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.service.TaskRunnable;

public class GetColorAction extends CalculateAction {
    private final transient Pin sourcePin = new Pin(new PinImage(), R.string.pin_image, false, false, true);
    private final transient Pin posPin = new Pin(new PinPoint(), R.string.pin_point);
    private final transient Pin colorPin = new Pin(new PinColor(), R.string.pin_color, true);

    private transient int lastError;

    public GetColorAction() {
        super(ActionType.GET_COLOR);
        addPins(sourcePin, posPin, colorPin);
    }

    public GetColorAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(sourcePin, posPin, colorPin);
    }

    @Override
    public void calculate(TaskRunnable runnable, Pin pin) {
        try (ScreenFrame frame = sourcePin.isLinked()
                ? ScreenFrame.borrowed(this.<PinImage>getPinValue(runnable, sourcePin).getImage())
                : runnable.acquireVisionFrame()) {
            Bitmap bitmap = frame.bitmap();
            if (bitmap == null || bitmap.isRecycled()) {
                fail(runnable, R.string.frame_color_no_image);
                return;
            }
            PinPoint pos = getPinValue(runnable, posPin);
            Point point = pos.getValue();
            if (point.x < 0 || point.y < 0 || point.x >= bitmap.getWidth() || point.y >= bitmap.getHeight()) {
                fail(runnable, R.string.frame_color_out_of_bounds);
                return;
            }
            int pixel = bitmap.getPixel(point.x, point.y);
            colorPin.getValue(PinColor.class).setValue(new PinColor.ColorInfo(pixel, 0, Integer.MAX_VALUE));
            lastError = 0;
        }
    }

    // 重置旧颜色，循环内连续出现相同错误只记一次。
    private void fail(TaskRunnable runnable, int message) {
        colorPin.getValue(PinColor.class).reset();
        if (lastError == message) return;
        lastError = message;
        if (runnable != null) runnable.addLog(MainApplication.getInstance().getString(message));
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        if (!sourcePin.isLinked()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                List<Action> actions = task.getActions(SwitchCaptureAction.class);
                if (actions.isEmpty()) {
                    result.addResult(ActionCheckResult.ResultType.WARNING, R.string.check_need_capture_warning);
                }
            }
        }
    }
}
