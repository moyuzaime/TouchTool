package top.bogey.touch_tool.ui.blueprint.picker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.save.model.LiteRTModel;
import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.save.model.ModelSaver;
import top.bogey.touch_tool.databinding.FloatPickerOcrPanelBinding;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

// 图片和区域测试共用模型、置信度和文字过滤，图片来源由各自的选取窗决定。
final class OcrTestPanel {
    final FloatPickerOcrPanelBinding binding;
    private final List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
    private final List<String> names = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable matchDraft = this::matchDraft;
    private final BasePicker<?> picker;
    private String query;
    private List<ModelResult> rows;
    private int revision;
    private int index;

    // 按模型名回显，只修改本地草稿。没有模型时仍可保存选取内容和置信度。
    OcrTestPanel(BasePicker<?> picker, ViewGroup container, OcrTestOptions options, Runnable changed) {
        this.picker = picker;
        Context context = container.getContext();
        binding = FloatPickerOcrPanelBinding.inflate(LayoutInflater.from(context), container, true);
        query = options.query();
        if (query != null) {
            binding.ocrQueryBox.setVisibility(View.VISIBLE);
            if (options.queryLinked()) binding.ocrQueryBox.setHelperText(context.getString(R.string.ocr_query_local));
            binding.ocrQuery.setText(query);
            binding.ocrQuery.addTextChangedListener(new TextChangedListener() {
                @Override
                public void afterTextChanged(Editable s) {
                    query = s.toString();
                    if (rows != null) scheduleMatch();
                }
            });
            binding.ocrQuery.setOnEditorActionListener((v, action, event) -> {
                if (action != EditorInfo.IME_ACTION_DONE) return false;
                endEditing();
                return true;
            });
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

    // 收起悬浮窗键盘，避免重新选图或取屏时遮挡目标。
    void endEditing() {
        View focused = picker.findFocus();
        if (focused == null) return;
        focused.clearFocus();
        var helper = FloatWindow.getHelper(picker.tag);
        if (helper != null) helper.setFocusable(false, false);
    }

    // 输入框同步维护草稿，保存无需等待后台匹配。
    String query() {
        return query;
    }

    // 换图、调整识别参数或退出时，旧结果和排队中的匹配一并失效。
    void clearResults() {
        revision++;
        main.removeCallbacks(matchDraft);
        rows = null;
    }

    // 识别期间也允许输入。结果返回后按最新草稿判断，只保留文字和置信度等识别数据。
    void accept(Readout result) {
        if (result == null || result.text().length() == 0) {
            binding.status.setText(R.string.picker_match_missing);
            return;
        }
        if (query != null) rows = result.rows();
        if (Objects.equals(query, result.query())) {
            binding.status.setText(result.text());
        } else {
            binding.status.setText(R.string.ocr_query_matching);
            scheduleMatch();
        }
    }

    // 合并连续输入，只匹配最近一次识别的文字，不重复截图或调用模型。
    private void scheduleMatch() {
        revision++;
        main.removeCallbacks(matchDraft);
        // 保持结果区高度，避免连续输入时悬浮窗反复收缩。
        main.postDelayed(matchDraft, 100);
    }

    // 正则匹配放到后台，过期结果不能覆盖下一次编辑。
    private void matchDraft() {
        int id = revision;
        int level = confidence();
        String text = query;
        List<ModelResult> results = rows;
        try {
            ThreadUtil.getExecutorService().execute(() -> {
                try {
                    CharSequence message = describe(MainApplication.getInstance(), results, level, text);
                    main.post(() -> {
                        if (id == revision) binding.status.setText(message);
                    });
                } catch (RuntimeException error) {
                    AppLog.e(error);
                    main.post(() -> {
                        if (id == revision) binding.status.setText(R.string.vision_preview_error);
                    });
                }
            });
        } catch (RejectedExecutionException busy) {
            binding.status.setText(R.string.vision_busy);
        }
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

    record Readout(List<ModelResult> rows, String query, CharSequence text) {}

    record Request(LiteRTModel model, int confidence, String query) {
        // 图片与选区共用同一份识别结果，查找时无需再运行一次模型。
        Readout recognize(Bitmap image) {
            List<ModelResult> results;
            // 同一模型复用输入输出缓冲，快速切页后的两次试读不能并发覆盖。
            synchronized (model) {
                results = model.execute(MainApplication.getInstance(), image, confidence / 100f);
            }
            return new Readout(results, query, describe(MainApplication.getInstance(), results, confidence, query));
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
