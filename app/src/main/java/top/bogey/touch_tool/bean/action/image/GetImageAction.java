package top.bogey.touch_tool.bean.action.image;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;

import com.google.gson.JsonObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.ExecuteOrCalculateAction;
import top.bogey.touch_tool.bean.action.system.SwitchCaptureAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.ScreenFrame;
import top.bogey.touch_tool.service.TaskRunnable;

public class GetImageAction extends ExecuteOrCalculateAction {
    private final transient Pin areaPin = new Pin(new PinArea(), R.string.pin_area, false, false, true);
    private final transient Pin useAccPin = new NotShowPin(new PinBoolean(true), R.string.get_image_action_use_accessibility, false, false, true);
    private final transient Pin imagePin = new Pin(new PinImage(), R.string.pin_image, true);
    private final transient Pin posPin = new Pin(new PinPoint(), R.string.pin_point, true);

    public GetImageAction() {
        super(ActionType.GET_IMAGE);
        addPins(areaPin, useAccPin, imagePin, posPin);
    }

    public GetImageAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(areaPin, useAccPin, imagePin, posPin);
    }

    @Override
    protected void doAction(TaskRunnable runnable, Pin pin) {
        PinArea area = getPinValue(runnable, areaPin);
        Rect areaRect = area.getRegionOrNull();
        try (ScreenFrame frame = runnable.acquireVisionFrame()) {
            Bitmap bitmap = frame.bitmap();
            if (bitmap == null || bitmap.isRecycled()) return;
            // 用交集起点回传实际偏移，负坐标与越界矩形都按转正后的像素解析。
            if (areaRect != null && !areaRect.intersect(0, 0, bitmap.getWidth(), bitmap.getHeight())) return;
            Bitmap clip = frame.takeBitmap(areaRect);
            if (clip == null) return;
            if (!frame.isCurrent(runnable)) {
                clip.recycle();
                return;
            }
            imagePin.getValue(PinImage.class).setImage(clip);
            posPin.getValue(PinPoint.class).setValue(areaRect == null ? 0 : areaRect.left, areaRect == null ? 0 : areaRect.top);
        }
    }

    @Override
    public void check(ActionCheckResult result, Task task) {
        super.check(result, task);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            List<Action> actions = task.getActions(SwitchCaptureAction.class);
            if (actions.isEmpty()) {
                result.addResult(ActionCheckResult.ResultType.WARNING, R.string.check_need_capture_warning);
            }
        }

        Pin linkedPin = imagePin.getLinkedPin(task);
        if (linkedPin == null) return;

        Action action = task.getAction(linkedPin.getOwnerId());
        if (action == null) return;

        Set<ActionType> types = new HashSet<>(Arrays.asList(ActionType.FIND_IMAGE, ActionType.FIND_IMAGES, ActionType.FIND_IMAGE_BATCH, ActionType.FIND_COLORS, ActionType.FIND_OCR_TEXT, ActionType.GET_OCR_TEXT, ActionType.YOLO_DETECT));
        if (types.contains(action.getType()) && !posPin.isLinked()) {
            result.addResult(ActionCheckResult.ResultType.INFO, R.string.check_may_need_use_pos_pin_warning);
        }
    }
}
