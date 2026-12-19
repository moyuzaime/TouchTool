package top.bogey.touch_tool.ui.blueprint.pin_widget;

import android.content.Context;
import android.view.View;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.image.CropImageAction;
import top.bogey.touch_tool.bean.action.image.FindColorsAction;
import top.bogey.touch_tool.bean.action.image.GetImageAction;
import top.bogey.touch_tool.bean.action.image.IsColorExistAction;
import top.bogey.touch_tool.bean.action.image.TouchColorAction;
import top.bogey.touch_tool.bean.action.node.FindNodeAction;
import top.bogey.touch_tool.bean.action.node.IsNodeExistAction;
import top.bogey.touch_tool.bean.action.node.TouchNodeFindAction;
import top.bogey.touch_tool.bean.action.point.GestureAction;
import top.bogey.touch_tool.bean.action.point.TouchAction;
import top.bogey.touch_tool.bean.action.point.TouchPointAction;
import top.bogey.touch_tool.bean.action.string.FindOcrTextAction;
import top.bogey.touch_tool.bean.action.string.GetOcrTextAction;
import top.bogey.touch_tool.bean.action.string.IsOcrTextExistAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathTextString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleLineString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.picker.AreaPickerPreview;
import top.bogey.touch_tool.ui.blueprint.picker.ColorPickerPreview;
import top.bogey.touch_tool.ui.blueprint.picker.ImagePickerPreview;
import top.bogey.touch_tool.ui.blueprint.picker.NodePickerPreview;
import top.bogey.touch_tool.ui.blueprint.picker.OcrTestOptions;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.blueprint.undo.PinValuesCommand;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;

// 按动作和实际输入针脚确定测试用途。窗口期间卡片视图可能被画布复用。
final class PickerTestPins {
    private final Context context;
    private final Task task;
    private final Action action;
    private final CardLayoutView layout;
    private final Pin pin;
    private final PinBase original;

    PickerTestPins(ActionCard card, PinView view) {
        context = card.getContext();
        task = card.getTask();
        action = card.getAction();
        layout = card.getParent() instanceof CardLayoutView parent ? parent : null;
        pin = view.getPin();
        original = pin.getValue();
    }

    // 使用资源标识区分同类型针脚，不依赖标题文本、展开状态和顺序。
    private static Pin input(Action owner, int title) {
        for (Pin candidate : owner.getPins()) {
            if (!candidate.isOut() && candidate.getTitleId() == title) return candidate;
        }
        return null;
    }

    // 返回普通选取时不创建测试面板的回调，也不加载模型。
    boolean openColor() {
        boolean touch = action instanceof TouchColorAction;
        if (!touch && !(action instanceof FindColorsAction || action instanceof IsColorExistAction)) return false;
        if (pin != input(action, touch ? R.string.touch_color_action_template : R.string.find_colors_action_template)) return false;
        Pin similarity = input(action, touch ? R.string.touch_color_action_similarity : R.string.find_colors_action_similarity);
        Pin region = touch ? input(action, R.string.touch_color_action_area) : null;
        PinView.commitActiveValueEdit();
        ColorPickerPreview.forTarget(context, ((PinColor) original).getValue(),
                similarity.getValue(PinInteger.class).intValue(), !(action instanceof IsColorExistAction),
                region == null ? null : region.getValue(PinArea.class), result -> {
                    Map<Pin, PinBase> values = new LinkedHashMap<>();
                    values.put(pin, new PinColor(result.color()));
                    values.put(similarity, new PinInteger(result.similarity()));
                    if (region != null && result.regionChanged()) {
                        values.put(region, result.region() == null ? new PinArea() : new PinArea(result.region()));
                    }
                    save(values);
                }).show();
        return true;
    }

    // 正则路径没有精确身份选项，不能改动普通路径的开关。
    boolean openNode() {
        boolean find = action instanceof FindNodeAction;
        if (!find && !(action instanceof IsNodeExistAction)) return false;
        boolean regex = original instanceof PinNodePathTextString;
        if (pin != input(action, regex ? R.string.find_node_action_regex_path
                : find ? R.string.find_node_action_path : R.string.is_node_exist_action_path)) return false;
        Pin exact = input(action, find ? R.string.find_node_action_full_path : R.string.is_node_exist_action_full_path);
        PinView.commitActiveValueEdit();
        NodePickerPreview.forTarget(context, ((PinNodePathString) original).getValue(),
                regex, exact.getValue(PinBoolean.class).getValue(), (path, full) -> {
                    if (regex) save(Map.of(pin, new PinNodePathTextString(path)));
                    else save(Map.of(pin, new PinNodePathString(path), exact, new PinBoolean(full)));
                }).show();
        return true;
    }

    // 图片输入和上游区域使用同一组 OCR 参数，查找卡只写入本地文本，不动连线和输出。
    private record OcrInputs(Pin image, Pin confidence, Pin model, Pin query) {
        static OcrInputs from(Action action) {
            boolean get = action instanceof GetOcrTextAction;
            boolean find = action instanceof FindOcrTextAction;
            if (!get && !find && !(action instanceof IsOcrTextExistAction)) return null;
            return new OcrInputs(input(action, R.string.pin_image),
                    input(action, get ? R.string.get_ocr_text_action_similar
                            : find ? R.string.find_ocr_text_action_similar : R.string.is_ocr_text_exist_action_similar),
                    input(action, get ? R.string.get_ocr_text_action_type
                            : find ? R.string.find_ocr_text_action_type : R.string.is_ocr_text_exist_action_type),
                    get ? null : input(action, R.string.pin_string));
        }

        // 不求值上游任务。读取输入原文，保留正则表达式和有意义的空格。
        OcrTestOptions options() {
            return new OcrTestOptions(confidence.getValue(PinInteger.class).intValue(),
                    model.getValue(PinSingleSelect.class).getValue(),
                    query == null ? null : query.getValue().toString(), query != null && query.isLinked());
        }

        // 没有可用模型时保留卡片原有的模型值。
        Map<Pin, PinBase> values(int level, PinSingleSelect selected, String text) {
            Map<Pin, PinBase> values = new LinkedHashMap<>();
            values.put(confidence, new PinInteger(level));
            if (selected != null) values.put(model, selected);
            if (query != null && text != null && !text.equals(query.getValue().toString())) {
                values.put(query, new PinSingleLineString(text));
            }
            return values;
        }
    }

    // 只接管三种 OCR 卡片的图片输入，沿用原图片引用时不产生图片快照。
    boolean openOcrImage() {
        OcrInputs inputs = OcrInputs.from(action);
        if (inputs == null || inputs.image() != pin || !(original instanceof PinImage image)) return false;
        PinView.commitActiveValueEdit();
        boolean linked = pin.isLinked() || inputs.confidence().isLinked() || inputs.model().isLinked();
        ImagePickerPreview.forOcr(context, image.getImage(), image.getCaptureRegion(), inputs.options(), linked, result -> {
            Map<Pin, PinBase> values = inputs.values(result.confidence(), result.model(), result.query());
            if (result.image() != image.getImage()) {
                PinImage replacement = (PinImage) image.copy();
                replacement.setImage(result.image(), result.captureRegion());
                values.put(pin, replacement);
            }
            save(values);
        }).show();
        return true;
    }

    // 只有直接使用这张截图或裁剪图的 OCR 卡片可以接收参数。
    boolean openArea(View anchor) {
        if (!(action instanceof GetImageAction || action instanceof CropImageAction)
                || pin != input(action, R.string.pin_area)) return false;
        for (Pin output : action.getPins()) {
            if (!output.isOut() || output.getTitleId() != R.string.pin_image) continue;
            List<Action> targets = new ArrayList<>();
            for (String id : output.getLinks().values()) {
                Action target = task.getAction(id);
                if (OcrInputs.from(target) != null && connected(output, target)) targets.add(target);
            }
            if (targets.isEmpty()) return false;
            PinView.commitActiveValueEdit();
            if (targets.size() == 1) {
                showOcr(output, targets.get(0));
            } else {
                targets.sort(Comparator.comparingInt((Action a) -> a.getPos().y)
                        .thenComparingInt(a -> a.getPos().x).thenComparing(Action::getId));
                List<String> names = new ArrayList<>();
                for (Action target : targets) {
                    names.add(context.getString(R.string.vision_batch_preview_card,
                            target.getValidDescription(), target.getPos().x, target.getPos().y));
                }
                ChoiceMenu.show(anchor, names, -1, index -> showOcr(output, targets.get(index)));
            }
            return true;
        }
        return false;
    }

    // 保存时重查两端，断线或锁定后放弃整组改动。
    private boolean connected(Pin output, Action target) {
        Pin image = input(target, R.string.pin_image);
        return image != null && !target.isLocked() && task.getAction(target.getId()) == target
                && action.getPinById(output.getId()) == output
                && target.getId().equals(output.getLinks().get(image.getId()))
                && action.getId().equals(image.getLinks().get(output.getId()));
    }

    // 区域留在来源卡，识别参数和待查文本写到选中的 OCR 卡。
    private void showOcr(Pin output, Action target) {
        OcrInputs inputs = OcrInputs.from(target);
        AreaPickerPreview.forOcr(context, ((PinArea) original).getValue(),
                inputs.options(), result -> {
                    if (!connected(output, target)) {
                        Toast.makeText(context, R.string.picker_target_changed, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Map<Pin, PinBase> values = inputs.values(result.confidence(), result.model(), result.query());
                    values.put(pin, new PinArea(result.area()));
                    save(values);
                }).show();
    }

    // 一次保存对应一次撤销；替换过的针脚不再接受旧窗口的结果。
    private void save(Map<Pin, PinBase> values) {
        if (task.getAction(action.getId()) != action || action.isLocked() || action.getPinById(pin.getId()) != pin
                || pin.getValue() != original || (layout != null && layout.getTask() != task)) {
            Toast.makeText(context, R.string.picker_target_changed, Toast.LENGTH_SHORT).show();
            return;
        }
        if (layout == null) new PinValuesCommand(task, values).redo();
        else layout.applyPinValues(values);
    }

    // 坐标定位和手势执行才有试点或回放语义。
    boolean canPlay() {
        if (action instanceof TouchPointAction) return pin == input(action, R.string.pin_point);
        if (action instanceof TouchNodeFindAction) return pin == input(action, R.string.touch_node_find_action_point)
                && input(action, R.string.touch_node_find_action_type).getValue(PinSingleSelect.class).getIndex() == 4;
        if (action instanceof TouchAction) return pin == input(action, R.string.pin_touch);
        return action instanceof GestureAction && pin == input(action, R.string.gesture_action_path);
    }
}
