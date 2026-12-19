package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.image.FindImageBatchAction;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.databinding.FloatPickerImagePreviewBinding;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.vision.VisionEngine;
import top.bogey.touch_tool.utils.MatchResult;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

@SuppressLint("ViewConstructor")
public class ImagePickerPreview extends BasePicker<Bitmap> {
    private final PickerPanel panel = new PickerPanel(this);
    private final FloatPickerImagePreviewBinding binding;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Bitmap template;
    private boolean test;
    private OcrTestPanel ocr;
    private RectF captureRegion;
    private ImageMatchPins.Preview preview;
    private ImageMatchPins.Mode mode;
    private volatile int requestId;
    private boolean measuring;
    private boolean scopeRegion;
    private Rect testArea;

    // 单模板直接从识图卡片读写图片和参数。
    public static ImagePickerPreview forTemplate(Context context, Bitmap image, ImageMatchPins options,
                                                  ResultCallback<Map<Pin, PinBase>> save) {
        ImagePickerPreview picker = new ImagePickerPreview(context, null, image);
        picker.initTest(options, null, save);
        return picker;
    }

    // 单张试识别沿用下游卡片的参数，图片仍属于上游列表的原针脚。
    public static ImagePickerPreview forListItem(Context context, Pin item, FindImageBatchAction batch,
                                                  ResultCallback<Map<Pin, PinBase>> save) {
        ImagePickerPreview picker = new ImagePickerPreview(context, null, item.getValue(PinImage.class).getImage());
        picker.initTest(batch.imageOptions(), item, save);
        picker.binding.linkedHint.setText(context.getString(R.string.vision_batch_preview_hint,
                batch.getPos().x, batch.getPos().y));
        return picker;
    }

    // 普通图片只提供预览、重新取图和保存，不创建识别参数。
    public ImagePickerPreview(@NonNull Context context, ResultCallback<Bitmap> callback, Bitmap image) {
        super(context, callback);
        binding = FloatPickerImagePreviewBinding.inflate(LayoutInflater.from(context), panel, true);
        setTemplate(image);
        binding.backButton.setOnClickListener(v -> dismiss());
        if (callback != null) {
            binding.saveButton.setOnClickListener(v -> {
                callback.onResult(template);
                dismiss();
            });
        }
        binding.pickerButton.setOnClickListener(v -> {
            requestId++;
            if (ocr != null) ocr.endEditing();
            new ImagePicker(context, result -> {
                if (result != null) setTemplate(result);
                if (test && ocr != null) runOcr();
                else if (test) retestAfterPicker();
            }, template, area -> {
                if (ocr == null || ocr.query() == null) return;
                var size = DisplayUtil.getScreenSize(context);
                captureRegion = PickerHitFrame.region(area, size.getWidth(), size.getHeight());
            }).show();
        });
    }

    public record OcrSelection(Bitmap image, int confidence, PinSingleSelect model, String query, RectF captureRegion) {}

    // OCR 只测试当前选取的图片，切换页面和重新选图保留参数和文本草稿。
    public static ImagePickerPreview forOcr(Context context, Bitmap image, RectF captureRegion, OcrTestOptions options,
                                            boolean linked, ResultCallback<OcrSelection> save) {
        ImagePickerPreview picker = new ImagePickerPreview(context, null, image);
        picker.captureRegion = captureRegion;
        picker.initOcr(options, linked, save);
        return picker;
    }

    // OCR 与找图入口互斥，普通选图不初始化模型列表。
    private void initOcr(OcrTestOptions options, boolean linked, ResultCallback<OcrSelection> save) {
        editable = options.query() != null;
        ocr = new OcrTestPanel(panel, binding.ocrBox, options, this::resetOcr);
        ocr.binding.ocrLink.setVisibility(linked ? VISIBLE : GONE);
        ocr.binding.testButton.setOnClickListener(v -> runOcr());
        ocr.enableTouch(() -> ocr.liveProbe(null, captureRegion));
        panel.enableCollapse(binding.ocrBox, R.drawable.icon_text_fields, () -> ocr.liveProbe(null, captureRegion));
        binding.switchButton.setVisibility(VISIBLE);
        binding.switchButton.setContentDescription(getContext().getString(R.string.picker_ocr_test));
        binding.switchButton.setOnClickListener(v -> {
            test = !test;
            binding.ocrBox.setVisibility(test ? VISIBLE : GONE);
            binding.title.setText(test ? R.string.picker_ocr_test : R.string.picker_image_title);
            binding.switchButton.setContentDescription(getContext().getString(
                    test ? R.string.picker_image_title : R.string.picker_ocr_test));
            if (test) {
                binding.ocrBox.scrollTo(0, 0);
                runOcr();
            } else {
                ocr.endEditing();
                resetOcr();
            }
        });
        String label = getContext().getString(options.query() == null
                ? R.string.picker_ocr_image_save : R.string.ocr_query_image_save);
        binding.saveButton.setContentDescription(label);
        androidx.appcompat.widget.TooltipCompat.setTooltipText(binding.saveButton, label);
        binding.saveButton.setOnClickListener(v -> {
            save.onResult(new OcrSelection(template, ocr.confidence(), ocr.selectedModel(), ocr.query(), captureRegion));
            dismiss();
        });
    }

    // 换图、换模型或调置信度时，使上次识别结果失效。
    private void resetOcr() {
        requestId++;
        ocr.clearResults();
        boolean ready = template != null && !template.isRecycled();
        ocr.binding.status.setText(!ready ? R.string.picker_ocr_image_empty
                : ocr.hasModel() ? R.string.picker_match_ready : R.string.check_need_ocr_module_error);
        ocr.binding.testButton.setEnabled(ready && ocr.hasModel());
    }

    // 不取屏、不执行上游卡片，后台只读取本次图片和参数。
    private void runOcr() {
        resetOcr();
        if (!ocr.binding.testButton.isEnabled()) return;
        OcrTestPanel.Request request = ocr.request();
        int id = requestId;
        Bitmap image = template;
        ocr.binding.testButton.setEnabled(false);
        ocr.binding.status.setText(R.string.vision_preview_running);
        try {
            ThreadUtil.getExecutorService().execute(() -> {
                if (requestId != id) return;
                try {
                    OcrTestPanel.Readout result = request.recognize(image);
                    main.post(() -> finishOcr(id, result, 0));
                } catch (RuntimeException error) {
                    AppLog.e(error);
                    main.post(() -> finishOcr(id, null, R.string.vision_preview_error));
                }
            });
        } catch (RejectedExecutionException busy) {
            finishOcr(id, null, R.string.vision_busy);
        }
    }

    // 窗口已关闭或参数已变更时，不让旧结果覆盖新一轮试读。
    private void finishOcr(int id, OcrTestPanel.Readout result, int error) {
        if (!isCurrent(id)) return;
        ocr.binding.testButton.setEnabled(true);
        if (error != 0) ocr.binding.status.setText(error);
        else ocr.accept(result, captureRegion);
    }

    // 只有能写回识别参数的目标图片针脚才开放找图测试。
    private void initTest(ImageMatchPins options, Pin item, ResultCallback<Map<Pin, PinBase>> save) {
        editable = true;
        panel.live.bind(binding.nextHit, this::showTarget);
        panel.enableCollapse(binding.testBox, R.drawable.icon_image, this::imageProbe);
        binding.settings.collapseSettingsButton.setOnClickListener(v -> panel.collapse());
        binding.switchButton.setVisibility(VISIBLE);
        String label = getContext().getString(item == null ? R.string.vision_preview_save_card : R.string.vision_batch_preview_save);
        binding.saveButton.setContentDescription(label);
        androidx.appcompat.widget.TooltipCompat.setTooltipText(binding.saveButton, label);
        binding.saveButton.setOnClickListener(v -> {
            Rect area = scopeRegion ? testArea : null;
            if (item == null) save.onResult(options.previewValues(preview, template, area));
            else if (item.getValue() instanceof PinImage) save.onResult(options.previewValues(preview, template, area, item));
            else Toast.makeText(getContext(), R.string.vision_batch_preview_changed, Toast.LENGTH_SHORT).show();
            dismiss();
        });
        preview = new ImageMatchPins.Preview(options);
        ImagePreviewSettings settings = new ImagePreviewSettings(binding.settings, options, this::closeSettings);
        mode = options.selected();
        VisionEngine.Options initial = options.resolve(null, mode);
        testArea = initial.area();
        scopeRegion = testArea != null;
        binding.threshold.setText(getResources().getString(R.string.vision_preview_threshold, initial.similarity()));
        binding.linkedHint.setVisibility(item != null || options.hasLinkedInputs() ? VISIBLE : GONE);

        binding.switchButton.setOnClickListener(v -> {
            requestId++;
            test = !test;
            binding.title.setText(test ? R.string.vision_preview_title : R.string.picker_image_title);
            binding.switchButton.setContentDescription(getResources().getString(
                    test ? R.string.picker_image_title : R.string.vision_preview_title));
            binding.current.setVisibility(test ? GONE : VISIBLE);
            binding.testBox.setVisibility(test ? VISIBLE : GONE);
            binding.parametersButton.setVisibility(test ? VISIBLE : GONE);
            if (test) runTest();
            else panel.live.clear();
        });

        List<String> modes = new ArrayList<>();
        Collections.addAll(modes, getResources().getStringArray(R.array.vision_modes));
        if (mode == ImageMatchPins.Mode.LEGACY) modes.add(getResources().getString(R.string.vision_legacy));
        binding.spinner.setText(modes.get(mode.ordinal()));
        binding.spinner.setOnClickListener(v -> ChoiceMenu.show(v, modes, mode.ordinal(), position -> {
            selectMode(ImageMatchPins.Mode.values()[position], modes.get(position));
        }));
        binding.threshold.setOnClickListener(v -> openSettings(settings));
        binding.parametersButton.setOnClickListener(v -> openSettings(settings));

        binding.scopeFullButton.setOnClickListener(v -> setScope(false));
        binding.scopeRegionButton.setOnClickListener(v -> {
            if (testArea == null) openRegionPicker();
            else setScope(true);
        });
        binding.regionSelectButton.setOnClickListener(v -> openRegionPicker());
        binding.copyAreaButton.setOnClickListener(v -> {
            if (testArea == null) return;
            PinView.copyPinValue(new PinArea(new Rect(testArea)));
            Toast.makeText(getContext(), R.string.copy_tips, Toast.LENGTH_SHORT).show();
        });
        binding.pasteAreaButton.setOnClickListener(v -> {
            if (PinView.peekCopyValue() instanceof PinArea && PinView.consumeCopyValue() instanceof PinArea area) {
                updateArea(area.getRegionOrNull());
                runTest();
            } else {
                Toast.makeText(getContext(), R.string.vision_preview_no_area, Toast.LENGTH_SHORT).show();
            }
        });
        applyScope();
        binding.benchButton.setOnClickListener(v -> {
            if (measuring) {
                requestId++;
                showResult(ImagePreviewResult.failure(R.string.cancel));
                return;
            }
            ChoiceMenu.show(v, java.util.Arrays.asList(getResources().getStringArray(R.array.vision_runs)), -1,
                    index -> runTest(false, new int[]{0, 10, 100, 1000}[index]));
        });
        binding.matchButton.setOnClickListener(v -> runTest());
        binding.touchButton.setOnClickListener(v -> runTest(true));
    }

    // 切换方式只更新当前预览，退出时由保存按钮决定是否提交。
    void selectMode(ImageMatchPins.Mode selected, String title) {
        mode = selected;
        preview.select(mode);
        binding.spinner.setText(title);
        runTest();
    }

    // 选图与测试共用同一张模板，切换页面保留已应用的参数。
    private void setTemplate(Bitmap image) {
        template = image;
        binding.current.setImageBitmap(image);
        binding.targetImage.setImageBitmap(image);
    }


    // 在同一悬浮窗内切换编辑页，不叠加窗口高度。
    private void openSettings(ImagePreviewSettings settings) {
        settings.edit(preview.copy(), mode);
        binding.header.setVisibility(GONE);
        binding.testBox.setVisibility(GONE);
        panel.live.hideFrame();
        binding.footer.setVisibility(GONE);
        binding.settings.getRoot().setVisibility(VISIBLE);
    }

    // 取消时复用原结果，应用时等待软键盘退场后重新识别。
    private void closeSettings(ImageMatchPins.Preview result) {
        var helper = FloatWindow.getHelper(tag);
        if (helper != null) helper.setFocusable(false, false);
        binding.settings.getRoot().setVisibility(GONE);
        binding.header.setVisibility(VISIBLE);
        binding.testBox.setVisibility(VISIBLE);
        binding.footer.setVisibility(VISIBLE);
        if (result == null) {
            panel.live.syncVisibility();
            return;
        }
        preview = result;
        binding.threshold.setText(getResources().getString(R.string.vision_preview_threshold, preview.resolve().similarity()));
        retestAfterPicker();
    }

    // 测试页取引擎支持的最多 100 个命中，不改变运行时卡片的数量限制。
    private VisionEngine.Options testOptions() {
        var o = preview.resolve();
        return new VisionEngine.Options(o.similarity(), o.downsample(), o.scales(), o.levels(), o.algorithm(),
                o.sensitivity(), o.review(), o.smart(), 100, o.area(), o.openCv(), o.lowPower());
    }

    // 实时跟随只读目标位置，不生成缩略图或触发手势。
    private PickerLiveTest.Probe imageProbe() {
        Bitmap target = template;
        if (target == null || target.isRecycled()) return null;
        var params = testOptions();
        Rect selected = scopeRegion && testArea != null ? new Rect(testArea) : null;
        return PickerLiveTest.Probe.screen(screen -> {
            Rect bounds = new Rect(0, 0, screen.getWidth(), screen.getHeight());
            if (selected != null && !bounds.intersect(selected)) return null;
            var local = params.withEngine(bounds, params.openCv());
            return PickerTarget.images(VisionEngine.search(new VisionEngine.Request(screen, target, local, null, () -> false)).hits());
        });
    }

    @Override
    public void dismiss() {
        requestId++;
        panel.live.clear();
        if (ocr != null) ocr.clearResults();
        super.dismiss();
    }

    @Override
    protected void onDetachedFromWindow() {
        requestId++;
        panel.live.clear();
        if (ocr != null) ocr.clearResults();
        main.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }

    // 打开选区时撤销旧请求，避免后台结果盖住框选窗口。
    private void openRegionPicker() {
        requestId++;
        Rect rect = testArea == null ? DisplayUtil.getScreenArea(getContext()) : new Rect(testArea);
        FloatWindow.hide(tag);
        new AreaPicker(getContext(), result -> {
            if (result != null) updateArea(result);
            retestAfterPicker();
        }, rect).show();
    }

    // 等选择器退场后再截屏，期间切回选图或开始新测试都会取消本次重测。
    private void retestAfterPicker() {
        int id = ++requestId;
        setRunning(true);
        main.postDelayed(() -> {
            if (isCurrent(id)) runTest();
        }, 250);
    }

    // 框选和粘贴一致地把整屏区域还原为全屏模式。
    void updateArea(Rect value) {
        Rect screen = DisplayUtil.getScreenArea(getContext());
        testArea = value == null || value.isEmpty() || (value.left <= 0 && value.top <= 0
                && value.right >= screen.width() - 2 && value.bottom >= screen.height() - 2) ? null : new Rect(value);
        scopeRegion = testArea != null;
        applyScope();
    }

    // 临时切到全屏时仍保留上一次选区。
    private void setScope(boolean region) {
        if (scopeRegion == region) return;
        scopeRegion = region;
        applyScope();
        runTest();
    }

    // 高亮当前实际参与识别的范围。
    private void applyScope() {
        binding.scopeFullButton.setChecked(!scopeRegion);
        binding.scopeRegionButton.setChecked(scopeRegion);
        binding.regionSelectButton.setText(testArea == null ? R.string.picker_test_region_select : R.string.picker_test_region_reselect);
        binding.copyAreaButton.setEnabled(testArea != null);
    }

    // 测试中禁用重复提交，切换参数仍可发起新请求。
    private void setRunning(boolean running) {
        boolean ready = !running && template != null && !template.isRecycled();
        if (!running) measuring = false;
        binding.benchButton.setEnabled(ready || measuring);
        binding.benchButton.setText(measuring ? R.string.vision_stop : R.string.vision_bench);
        binding.matchButton.setEnabled(ready);
        binding.touchButton.setEnabled(ready);
        binding.progress.setVisibility(running ? VISIBLE : GONE);
        if (running) {
            panel.live.clear();
            binding.timings.setVisibility(GONE);
            binding.matchedImage.setImageDrawable(null);
            binding.resultTitle.setText(R.string.vision_preview_result);
            binding.similarity.setText(R.string.vision_preview_running);
        }
    }

    // 过期请求不得修改新窗口或执行点击。
    private boolean isCurrent(int id) {
        return id == requestId && test && isAttachedToWindow();
    }

    // 切换参数只影响预览，不修改卡片。
    private void runTest() {
        runTest(false);
    }

    // 普通识别截完图即恢复窗口，测试点击则等手势结束再恢复，避免点到浮窗。
    private void runTest(boolean touch) {
        runTest(touch, 1);
    }

    // 测速只获取一份截图，切换方式、停止或退出时让旧请求在轮次之间退出。
    private void runTest(boolean touch, int count) {
        measuring = count != 1;
        int id = ++requestId;
        Bitmap target = template;
        if (target == null || target.isRecycled()) {
            showResult(ImagePreviewResult.failure(R.string.vision_preview_empty));
            return;
        }
        PickerTarget previous = panel.live.currentHit();
        VisionEngine.Options params = count == 1 ? testOptions() : preview.resolve();
        Rect area = scopeRegion ? testArea : null;
        float density = getResources().getDisplayMetrics().density;
        setRunning(true);
        FloatWindow.hide(tag);
        main.postDelayed(() -> {
            if (!isCurrent(id)) return;
            MainAccessibilityService service = MainApplication.getInstance().getService();
            try {
                ThreadUtil.getExecutorService().execute(() -> {
                    long start = System.nanoTime();
                    try (var frame = service == null || !service.isEnabled() ? null : service.acquireScreenFrame()) {
                        long capture = System.nanoTime() - start;
                        Bitmap screen = frame == null ? null : frame.bitmap();
                        if (!touch) main.post(() -> {
                            if (isCurrent(id)) FloatWindow.show(tag);
                        });
                        ImagePreviewResult result = ImagePreviewResult.measure(screen, target, params, area, density,
                                count, capture, () -> id != requestId, done -> main.post(() -> {
                                    if (isCurrent(id)) binding.similarity.setText(done + " / " + count);
                                }));
                        main.post(() -> finishTest(id, result, touch, service, previous));
                    } catch (RuntimeException e) {
                        AppLog.e(e);
                        main.post(() -> finishTest(id, ImagePreviewResult.failure(R.string.vision_preview_error), touch, service, previous));
                    }
                });
            } catch (RejectedExecutionException busy) {
                FloatWindow.show(tag);
                showResult(ImagePreviewResult.failure(R.string.vision_busy));
            }
        }, 100);
    }

    // 只有本次重新截屏命中的位置才可以点击。
    private void finishTest(int id, ImagePreviewResult result, boolean touch, MainAccessibilityService service, PickerTarget previous) {
        if (!isCurrent(id)) return;
        var hits = result.targets();
        int index = PickerTarget.locate(hits, previous);
        if (touch && previous != null && index < 0) {
            showResult(ImagePreviewResult.failure(R.string.picker_match_missing));
            binding.similarity.setText("当前目标已变化，已取消试点");
            FloatWindow.show(tag);
            return;
        }
        showResult(result, Math.max(0, index));
        MatchResult best = hits.isEmpty() ? null : hits.get(Math.max(0, index)).image();
        if (!touch || best == null) {
            if (!isShown()) FloatWindow.show(tag);
            return;
        }
        if (service == null || !service.isEnabled()) {
            finishTouch(id, false);
            return;
        }
        int x = best.area.centerX(), y = best.area.centerY();
        Runnable timeout = () -> finishTouch(id, false);
        main.postDelayed(timeout, 1500);
        try {
            service.runGesture(x, y, 50, success -> {
                main.removeCallbacks(timeout);
                if (isCurrent(id) && success) TouchPathFloatView.showGesture(x, y);
                finishTouch(id, success);
            });
        } catch (RuntimeException e) {
            AppLog.e(e);
            main.removeCallbacks(timeout);
            finishTouch(id, false);
        }
    }

    // 系统取消手势或未回调时也要恢复悬浮窗。
    private void finishTouch(int id, boolean success) {
        if (!isCurrent(id)) return;
        requestId++;
        FloatWindow.show(tag);
        Toast.makeText(getContext(), success ? R.string.vision_preview_touch_done
                : R.string.vision_preview_touch_failed, Toast.LENGTH_SHORT).show();
    }

    // 命中和失败都替换上次的图片与说明。
    void showResult(ImagePreviewResult result) {
        showResult(result, 0);
    }

    private int elapsed;

    private void showResult(ImagePreviewResult result, int index) {
        var hits = result.targets();
        setRunning(false);
        VisionEngine.Outcome outcome = result.outcome();
        elapsed = outcome.elapsed();
        panel.live.present(hits, index);
        if (index == 0 && result.thumbnail() != null) binding.matchedImage.setImageBitmap(result.thumbnail());
        binding.timings.setText(result.details());
        binding.timings.setVisibility(index != 0 || result.details().isEmpty() ? GONE : VISIBLE);
        if (hits.isEmpty()) {
            binding.resultTitle.setText(R.string.vision_preview_miss);
            binding.similarity.setText(outcome.elapsed() == 0 ? outcome.reason()
                    : getResources().getString(R.string.vision_preview_failed, outcome.reason(), outcome.elapsed()));
        }
    }

    // 切换时同步更新缩略图和坐标，隐藏只对应首项的测速摘要。
    private void showTarget(PickerTarget hit) {
        if (hit == null || hit.preview() == null) binding.matchedImage.setImageDrawable(null);
        else binding.matchedImage.setImageBitmap(hit.preview());
        binding.timings.setVisibility(GONE);
        if (hit == null) {
            binding.resultTitle.setText(R.string.vision_preview_miss);
            binding.similarity.setText(null);
            return;
        }
        if (panel.live.tracking()) elapsed = -1;
        MatchResult best = hit.image();
        if (binding.testBox.getVisibility() != VISIBLE) panel.live.hideFrame();
        binding.resultTitle.setText(getResources().getString(R.string.vision_preview_hit,
                best.area.centerX(), best.area.centerY()));
        binding.similarity.setText(elapsed < 0
                ? String.format(java.util.Locale.ROOT, "相似度 %d%%  ·  ×%.2f", (int) (best.value * 100), best.scale)
                : getResources().getString(R.string.vision_preview_info,
                (int) (best.value * 100), elapsed, best.scale));
    }
}
