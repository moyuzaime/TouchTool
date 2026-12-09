package top.bogey.touch_tool.bean.action.image;

import android.graphics.Bitmap;
import android.os.Build;

import com.google.gson.JsonObject;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.ActionCheckResult;
import top.bogey.touch_tool.bean.action.ActionType;
import top.bogey.touch_tool.bean.action.parent.FindExecuteAction;
import top.bogey.touch_tool.bean.action.system.SwitchCaptureAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ImageMatchUtil;
import top.bogey.touch_tool.utils.MatchResult;

public class FindImagesAction extends FindExecuteAction {
    // 多尺度候选比例（百分比整数：80 表示模板缩到 0.8 倍）
    private final static int[] SEARCH_SCALES = {50, 80, 100, 120, 150};
    // 金字塔最多 4 层，再往上小模板会缩没
    private final static int PYRAMID_LEVEL = 4;

    private final transient Pin sourcePin = new Pin(new PinImage(), R.string.pin_image_full, false, false, true);
    private final transient Pin templatePin = new Pin(new PinImage(), R.string.find_images_action_template);
    private final transient Pin similarityPin = new Pin(new PinInteger(80), R.string.find_images_action_similarity);
    private final transient Pin scalePin = new Pin(new PinSingleSelect(R.array.match_image_scale, 1), R.string.image_action_scale, false, false, true);
    private final transient Pin scalesPin = new Pin(new PinMultiSelect(new PinInteger()), R.string.image_action_scales, false, false, true);
    private final transient Pin cannyPin = new Pin(new PinBoolean(false), R.string.image_action_canny);
    private final transient Pin areasPin = new Pin(new PinList(new PinArea()), true);
    private final transient Pin similaritiesPin = new Pin(new PinList(new PinInteger()), true);
    // 金字塔加速（B10）：低分辨率粗搜候选后回原分辨率精化
    private final transient Pin pyramidPin = new Pin(new PinBoolean(false), R.string.image_action_pyramid, false, false, true);
    // 金字塔层数档位（G9）：0 表示沿用开关自动档（开启=4 层），1–4 按给定层数；追加在末尾不抢占旧针脚
    private final transient Pin pyramidLevelPin = new Pin(new PinInteger(0), R.string.image_action_pyramid_level, false, false, true);

    public FindImagesAction() {
        super(ActionType.FIND_IMAGES);
        intervalPin.getValue(PinInteger.class).setValue(200);
        addPins(sourcePin, templatePin, similarityPin, scalePin, scalesPin, cannyPin, areasPin, similaritiesPin, pyramidPin, pyramidLevelPin);
        initScaleSelection();
    }

    public FindImagesAction(JsonObject jsonObject) {
        super(jsonObject);
        reAddPins(sourcePin, templatePin, similarityPin, scalePin, scalesPin, cannyPin, areasPin, similaritiesPin, pyramidPin, pyramidLevelPin);
        initScaleSelection();
    }

    // 多尺度勾选项：标题即缩放比例，值存百分比整数
    private void initScaleSelection() {
        PinMultiSelect multiSelect = scalesPin.getValue(PinMultiSelect.class);
        multiSelect.resetSelectObjects();
        String[] names = MainApplication.getInstance().getResources().getStringArray(R.array.image_search_scales);
        String[] desc = MainApplication.getInstance().getResources().getStringArray(R.array.image_search_scales_desc);
        for (int i = 0; i < SEARCH_SCALES.length; i++) {
            multiSelect.addSelectObject(new PinMultiSelect.MultiSelectObject(names[i], desc[i], SEARCH_SCALES[i]));
        }
    }

    @Override
    public boolean find(TaskRunnable runnable) {
        Bitmap bitmap;
        if (sourcePin.isLinked()) {
            PinImage source = getPinValue(runnable, sourcePin);
            bitmap = source.getImage();
        } else {
            MainAccessibilityService service = MainApplication.getInstance().getService();
            bitmap = runnable.tryGetScreenShot();
        }
        PinImage template = getPinValue(runnable, templatePin);
        PinNumber<?> similarity = getPinValue(runnable, similarityPin);
        PinSingleSelect scale = getPinValue(runnable, scalePin);
        PinList scales = getPinValue(runnable, scalesPin);
        PinBoolean canny = getPinValue(runnable, cannyPin);

        ImageMatchUtil.MatchScale matchScale = ImageMatchUtil.resolve(scale, scales);
        PinBoolean pyramid = getPinValue(runnable, pyramidPin);
        PinInteger pyramidLevel = getPinValue(runnable, pyramidLevelPin);
        // 金字塔层数：0 且开关为真按自动 4 层；显式 1–4 直接按层数走（越界收敛到 0–4）
        int maxLevel = ImageMatchUtil.resolvePyramidLevel(pyramid.getValue(), pyramidLevel.intValue(), PYRAMID_LEVEL, PYRAMID_LEVEL);
        List<MatchResult> rectList = maxLevel > 0
                ? DisplayUtil.matchAllTemplatePyramid(bitmap, template.getImage(), null, similarity.intValue(), matchScale.scales(), canny.getValue(), maxLevel)
                : DisplayUtil.matchAllTemplate(bitmap, template.getImage(), null, similarity.intValue(), matchScale.downsample(), matchScale.scales(), canny.getValue());
        if (rectList != null && !rectList.isEmpty()) {
            rectList.forEach(result -> {
                areasPin.getValue(PinList.class).add(new PinArea(result.area));
                similaritiesPin.getValue(PinList.class).add(new PinInteger((int) (result.value * 100)));
            });
        }
        return !areasPin.getValue(PinList.class).isEmpty();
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
