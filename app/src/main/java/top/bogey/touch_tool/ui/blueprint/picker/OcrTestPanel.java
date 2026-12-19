package top.bogey.touch_tool.ui.blueprint.picker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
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
import top.bogey.touch_tool.utils.AppUtil;

// 图片和区域测试共用模型、置信度和文字过滤，图片来源由各自的选取窗决定。
final class OcrTestPanel {
    final FloatPickerOcrPanelBinding binding;
    private final List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
    private final List<String> names = new ArrayList<>();
    private final String query;
    private int index;

    // 按模型名回显，只修改本地草稿。没有模型时仍可保存选取内容和置信度。
    OcrTestPanel(ViewGroup container, OcrTestOptions options, Runnable changed) {
        Context context = container.getContext();
        binding = FloatPickerOcrPanelBinding.inflate(LayoutInflater.from(context), container, true);
        query = options.query();
        if (query != null) {
            binding.ocrQueryBox.setVisibility(View.VISIBLE);
            if (query.isEmpty()) {
                binding.ocrQuery.setText(options.queryLinked() ? R.string.ocr_query_from_link : R.string.ocr_query_empty);
            } else {
                binding.ocrQuery.setText(context.getString(options.queryLinked() ? R.string.ocr_query_local
                        : R.string.ocr_query_label, query));
            }
        }
        binding.timeSlider.setValue(Math.clamp(options.confidence(), 0, 100));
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
        index = Math.max(0, names.indexOf(options.model()));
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
        return models.isEmpty() ? null : new Request(models.get(index), confidence(), query);
    }

    record Request(LiteRTModel model, int confidence, String query) {
        // 图片与选区共用同一份识别结果，查找时无需再运行一次模型。
        CharSequence recognize(Bitmap image) {
            List<ModelResult> results;
            // 同一模型复用输入输出缓冲，快速切页后的两次试读不能并发覆盖。
            synchronized (model) {
                results = model.execute(MainApplication.getInstance(), image, confidence / 100f);
            }
            return describe(MainApplication.getInstance(), results, confidence, query);
        }
    }

    // 和两张查找卡一样，逐条过滤置信度，按模型返回顺序只取首个命中。
    static CharSequence describe(Context context, List<ModelResult> results, int confidence, String query) {
        StringBuilder text = new StringBuilder();
        boolean search = query != null && !query.isEmpty();
        ModelResult hit = null;
        for (ModelResult result : results) {
            if (result.getValue() * 100 < confidence) continue;
            if (search && hit == null && AppUtil.isStringContains(result.getText(), query)) {
                hit = result;
                text.append("✓ ");
            }
            text.append(result.getText()).append('\n');
        }
        String raw = text.toString().trim();
        if (query == null) return raw;
        String title;
        if (!search) title = context.getString(R.string.ocr_query_skipped);
        else if (hit == null) title = context.getString(R.string.ocr_query_miss);
        else title = context.getString(R.string.ocr_query_hit, (int) (hit.getValue() * 100));
        SpannableStringBuilder message = new SpannableStringBuilder(title);
        message.setSpan(new StyleSpan(Typeface.BOLD), 0, title.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return message.append('\n').append(raw.isEmpty() ? context.getString(R.string.ocr_query_no_text) : raw);
    }
}
