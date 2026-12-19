package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.method.ScrollingMovementMethod;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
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
import top.bogey.touch_tool.utils.DisplayUtil;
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
    private final PickerLiveTest live;
    private final PickerScreenTest trial;
    private RectF region;
    private int width, height;
    private String query;
    private Recognized recognized;
    private boolean expanded;
    private int revision;
    private int index;

    // 按模型名回显，只修改本地草稿。没有模型时仍可保存选取内容和置信度。
    OcrTestPanel(PickerPanel panel, ViewGroup container, OcrTestOptions options, Runnable changed) {
        picker = panel.picker;
        live = panel.live;
        Context context = container.getContext();
        binding = FloatPickerOcrPanelBinding.inflate(LayoutInflater.from(context), container, true);
        query = options.query();
        trial = new PickerScreenTest(panel, binding.status, null);
        live.bind(binding.ocrNextHit, this::showMatch);
        initResults(container);
        if (query != null) {
            binding.ocrQueryBox.setVisibility(View.VISIBLE);
            if (options.queryLinked()) binding.ocrQueryBox.setHelperText(context.getString(R.string.ocr_query_local));
            binding.ocrQuery.setText(query);
            binding.ocrQuery.addTextChangedListener(new TextChangedListener() {
                @Override
                public void afterTextChanged(Editable s) {
                    query = s.toString();
                    if (recognized != null) scheduleMatch();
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

    // 原文在自己的六行范围内滚动，窄屏时也允许滚动外层面板，标题仍可拖动悬浮窗。
    @SuppressLint("ClickableViewAccessibility")
    private void initResults(ViewGroup container) {
        binding.ocrRaw.setMovementMethod(query == null ? ScrollingMovementMethod.getInstance() : new OcrRowMovement());
        View.OnTouchListener scroll = (v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                    && (v.canScrollVertically(-1) || v.canScrollVertically(1))) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            }
            return false;
        };
        binding.ocrRaw.setOnTouchListener(scroll);
        container.setOnTouchListener(scroll);
        binding.ocrDetails.setOnClickListener(v -> {
            endEditing();
            showDetails(!expanded);
        });
    }

    // 点选和手动输入共用匹配逻辑，保留展开状态和原文位置，保存前只修改草稿。
    private void pickText(String text) {
        if (recognized == null || query == null || !binding.ocrRaw.isShown()) return;
        endEditing();
        binding.ocrQuery.setText(text);
        binding.ocrQuery.setSelection(binding.ocrQuery.length());
    }

    // 试点只读取当前屏幕，不直接使用已保存图片上的旧坐标。
    void enableTouch(java.util.function.Supplier<PickerLiveTest.Probe> source) {
        binding.ocrTouchButton.setOnClickListener(v -> {
            var probe = source.get();
            if (probe == null || live.currentHit() == null || live.currentHit().area() == null) return;
            endEditing();
            trial.run(true, probe);
        });
    }

    // 图片模式读取原截图对应的屏幕范围，区域模式沿用指定像素矩形。只跟随非空待查文本。
    PickerLiveTest.Probe liveProbe(Rect selected, RectF capture) {
        Request request = request();
        if (request == null || query == null || query.isEmpty()) return null;
        return PickerLiveTest.Probe.screen(screen -> {
            int w = screen.getWidth(), h = screen.getHeight();
            Rect crop = new Rect(0, 0, w, h);
            if (selected != null && !crop.intersect(selected)) return null;
            if (capture != null && !crop.intersect(Math.round(capture.left * w), Math.round(capture.top * h),
                    Math.round(capture.right * w), Math.round(capture.bottom * h))) return null;
            if (crop.isEmpty()) return null;
            Bitmap clip = Bitmap.createBitmap(screen, crop.left, crop.top, crop.width(), crop.height());
            try {
                List<PickerTarget> hits = new ArrayList<>();
                for (ModelResult row : request.recognize(clip).hits()) {
                    if (row.getArea() == null || row.getArea().isEmpty()) continue;
                    Rect box = new Rect();
                    row.getArea().roundOut(box);
                    box.offset(crop.left, crop.top);
                    if (box.intersect(crop)) hits.add(new PickerTarget(box, row, null));
                }
                return hits;
            } finally {
                if (clip != screen) clip.recycle();
            }
        });
    }

    // 换图、调整识别参数或退出时，旧结果和排队中的匹配一并失效。
    void clearResults() {
        revision++;
        main.removeCallbacks(matchDraft);
        recognized = null;
        trial.close();
        binding.ocrTouchButton.setVisibility(View.GONE);
        expanded = false;
        binding.ocrHitBox.setVisibility(View.GONE);
        binding.ocrDetails.setVisibility(View.GONE);
        binding.ocrPickHint.setVisibility(View.GONE);
        binding.ocrRaw.setVisibility(View.GONE);
        binding.ocrRaw.setText(null);
        binding.ocrHit.setText(null);
    }

    // 识别期间也允许输入。原文只绑定一次，后续输入只更新命中摘要。
    void accept(Readout result, RectF region) {
        if (result == null) {
            binding.status.setText(R.string.picker_match_missing);
            return;
        }
        recognized = result.recognized();
        int count = recognized.rows().size();
        if (count == 0) {
            recognized = null;
            binding.status.setText(query == null ? R.string.picker_match_missing : R.string.ocr_query_no_text);
            return;
        }
        if (query == null && recognized.shortText()) {
            binding.status.setText(recognized.text());
            return;
        }
        binding.ocrRaw.setGravity(recognized.shortText() ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        binding.ocrRaw.setText(query == null ? recognized.text() : OcrRowMovement.links(recognized.rows(), this::pickText));
        binding.ocrRaw.scrollTo(0, 0);
        if (query == null) {
            binding.status.setText(picker.getContext().getString(R.string.ocr_result_count, count));
            binding.ocrRaw.setVisibility(View.VISIBLE);
            return;
        }
        this.region = region;
        width = result.width();
        height = result.height();
        if (!recognized.shortText()) {
            showDetails(false);
            binding.ocrDetails.setVisibility(View.VISIBLE);
        }
        if (Objects.equals(query, result.query())) {
            present(result.hits());
        } else {
            binding.status.setText(R.string.ocr_query_matching);
            scheduleMatch();
        }
    }

    // 查找结果始终放在输入框下，单条短文本直接展示，无需再展开一遍。
    private void present(List<ModelResult> rows) {
        var size = DisplayUtil.getScreenSize(picker.getContext());
        List<PickerTarget> hits = new ArrayList<>();
        for (ModelResult row : rows) {
            RectF mapped = PickerHitFrame.map(row.getArea(), width, height, region, size.getWidth(), size.getHeight());
            Rect box = mapped == null ? null : new Rect();
            if (mapped != null) mapped.roundOut(box);
            hits.add(new PickerTarget(box, row, null));
        }
        live.present(hits, 0);
    }

    // 文字、置信度和可点击状态总是对应同一个红框。
    private void showMatch(PickerTarget target) {
        ModelResult hit = target == null ? null : target.text();
        Context context = picker.getContext();
        binding.ocrTouchButton.setVisibility(target != null && target.area() != null ? View.VISIBLE : View.GONE);
        binding.ocrHitBox.setVisibility(hit == null ? View.GONE : View.VISIBLE);
        if (hit == null) {
            binding.ocrHit.setText(null);
            binding.status.setText(query.isEmpty() ? R.string.ocr_query_skipped : R.string.ocr_query_miss);
        } else {
            binding.status.setText(context.getString(R.string.ocr_query_hit, (int) (hit.getValue() * 100)));
            binding.ocrHit.setText(context.getString(R.string.ocr_hit_text, hit.getText()));
        }
        if (recognized != null && recognized.shortText()) binding.ocrRaw.setVisibility(hit == null ? View.VISIBLE : View.GONE);
    }

    // 展开状态跟随本次图片或选区，改搜索词时保留原文的滚动位置。
    private void showDetails(boolean show) {
        expanded = show;
        binding.ocrDetails.setText(picker.getContext().getString(show ? R.string.ocr_hide_text : R.string.ocr_show_text,
                recognized.rows().size()));
        binding.ocrDetails.setIconResource(show ? R.drawable.icon_keyboard_arrow_up : R.drawable.icon_keyboard_arrow_down);
        binding.ocrPickHint.setVisibility(show ? View.VISIBLE : View.GONE);
        binding.ocrRaw.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    // 合并连续输入，只匹配最近一次识别的文字，不重复截图或调用模型。
    private void scheduleMatch() {
        revision++;
        live.clear();
        binding.ocrTouchButton.setVisibility(View.GONE);
        main.removeCallbacks(matchDraft);
        // 保持结果区高度，避免连续输入时悬浮窗反复收缩。
        main.postDelayed(matchDraft, 100);
    }

    // 正则匹配放到后台，过期结果不能覆盖下一次编辑。
    private void matchDraft() {
        int id = revision;
        String text = query;
        Recognized results = recognized;
        try {
            ThreadUtil.getExecutorService().execute(() -> {
                try {
                    var hits = results.findAll(text);
                    main.post(() -> {
                        if (id == revision) present(hits);
                    });
                } catch (RuntimeException error) {
                    AppLog.e(error);
                    main.post(() -> {
                        if (id == revision) matchFailed(R.string.vision_preview_error);
                    });
                }
            });
        } catch (RejectedExecutionException busy) {
            matchFailed(R.string.vision_busy);
        }
    }

    // 重匹配失败时仍能查看原文，但不能继续显示上一个条件的命中。
    private void matchFailed(int message) {
        binding.ocrHitBox.setVisibility(View.GONE);
        binding.status.setText(message);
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

    // 过滤只在试读完成后执行一次，保留模型原始顺序，重新匹配时不再拼接整屏文字。
    record Recognized(List<ModelResult> rows, String text) {
        static Recognized filter(List<ModelResult> results, int confidence) {
            List<ModelResult> rows = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            for (ModelResult result : results) {
                if (result.getValue() * 100 < confidence) continue;
                rows.add(result);
                text.append(result.getText()).append('\n');
            }
            return new Recognized(rows, text.toString().trim());
        }

        // 每条识别结果只算一次，保留原文顺序。
        List<ModelResult> findAll(String query) {
            if (query == null || query.isEmpty()) return List.of();
            return rows.stream().filter(row -> AppUtil.isStringContains(row.getText(), query)).toList();
        }

        // 多条或可能换行的长文本始终可以查看完整原文。
        boolean shortText() {
            return rows.size() == 1 && text.length() <= 16 && !text.contains("\n");
        }
    }

    record Readout(Recognized recognized, String query, List<ModelResult> hits, int width, int height) {}

    record Request(LiteRTModel model, int confidence, String query) {
        // 图片与选区共用同一份识别结果，查找时无需再运行一次模型。
        Readout recognize(Bitmap image) {
            List<ModelResult> results;
            // 同一模型复用输入输出缓冲，快速切页后的两次试读不能并发覆盖。
            synchronized (model) {
                results = model.execute(MainApplication.getInstance(), image, confidence / 100f);
            }
            Recognized recognized = Recognized.filter(results, confidence);
            return new Readout(recognized, query, recognized.findAll(query), image.getWidth(), image.getHeight());
        }
    }
}
