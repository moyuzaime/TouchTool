package top.bogey.touch_tool.ui.blueprint.picker;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.save.model.LiteRTModel;
import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.save.model.ModelSaver;
import top.bogey.touch_tool.databinding.FloatPickerOcrPanelBinding;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;

// 图片和区域测试共用模型、置信度和文字过滤，图片来源由各自的选取窗决定。
final class OcrTestPanel {
    final FloatPickerOcrPanelBinding binding;
    private final List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
    private final List<String> names = new ArrayList<>();
    private int index;

    // 按模型名回显，只修改本地草稿。没有模型时仍可保存选取内容和置信度。
    OcrTestPanel(ViewGroup container, int confidence, String model, Runnable changed) {
        Context context = container.getContext();
        binding = FloatPickerOcrPanelBinding.inflate(LayoutInflater.from(context), container, true);
        binding.timeSlider.setValue(Math.clamp(confidence, 0, 100));
        binding.timeSlider.setLabelFormatter(value -> context.getString(R.string.picker_area_offset, (int) value));
        binding.level.setText(context.getString(R.string.picker_area_offset, confidence()));
        binding.timeSlider.addOnChangeListener((slider, value, user) -> {
            binding.level.setText(context.getString(R.string.picker_area_offset, (int) value));
            changed.run();
        });
        for (LiteRTModel item : models) names.add(item.getName());
        if (names.isEmpty()) {
            binding.ocrModel.setText(R.string.check_need_ocr_module_error);
            binding.ocrModel.setEnabled(false);
            binding.testButton.setEnabled(false);
            return;
        }
        index = Math.max(0, names.indexOf(model));
        binding.ocrModel.setText(names.get(index));
        binding.ocrModel.setOnClickListener(v -> ChoiceMenu.show(v, names, index, position -> {
            index = position;
            binding.ocrModel.setText(names.get(position));
            changed.run();
        }));
    }

    boolean hasModel() {
        return !models.isEmpty();
    }

    int confidence() {
        return (int) binding.timeSlider.getValue();
    }

    // 只在确认保存时创建新值，保留完整选项供卡片显示和撤销。
    PinSingleSelect selectedModel() {
        if (models.isEmpty()) return null;
        PinSingleSelect selected = new PinSingleSelect(names);
        selected.setValue(names.get(index));
        return selected;
    }

    // 在主线程固定本次参数，后台识别期间不读取界面。
    Request request() {
        return models.isEmpty() ? null : new Request(models.get(index), confidence());
    }

    record Request(LiteRTModel model, int confidence) {
        // 试读全部满足置信度的文字，不运行查找卡的后续判断。
        String recognize(Bitmap image) {
            List<ModelResult> results;
            // 同一模型复用输入输出缓冲，快速切页后的两次试读不能并发覆盖。
            synchronized (model) {
                results = model.execute(MainApplication.getInstance(), image, confidence / 100f);
            }
            StringBuilder text = new StringBuilder();
            for (ModelResult result : results) {
                if (result.getValue() * 100 >= confidence) text.append(result.getText()).append("\n");
            }
            return text.toString().trim();
        }
    }
}
