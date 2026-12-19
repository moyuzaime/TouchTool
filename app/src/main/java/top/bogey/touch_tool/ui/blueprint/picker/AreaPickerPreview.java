package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;

import androidx.annotation.NonNull;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.databinding.FloatPickerAreaPreviewBinding;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

@SuppressLint("ViewConstructor")
public class AreaPickerPreview extends BasePicker<Rect> {
    private final PickerPanel panel = new PickerPanel(this);
    private final FloatPickerAreaPreviewBinding binding;
    private final Rect area;
    private boolean test;
    public record Selection(Rect area, int confidence, PinSingleSelect model, String query) {}
    private record Trial(OcrTestPanel.Readout result, Bitmap thumbnail, RectF region) {}
    private OcrTestPanel ocr;

    public AreaPickerPreview(@NonNull Context context, ResultCallback<Rect> callback, Rect rect) {
        super(context, callback);
        editable = true;

        area = new Rect(rect);
        binding = FloatPickerAreaPreviewBinding.inflate(LayoutInflater.from(context), panel, true);

        binding.leftEdit.setText(String.valueOf(area.left));
        binding.topEdit.setText(String.valueOf(area.top));
        binding.rightEdit.setText(String.valueOf(area.right));
        binding.bottomEdit.setText(String.valueOf(area.bottom));

        binding.leftEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                area.left = toInt(s);
            }
        });
        binding.topEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                area.top = toInt(s);
            }
        });
        binding.rightEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                area.right = toInt(s);
            }
        });
        binding.bottomEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                area.bottom = toInt(s);
            }
        });

        binding.backButton.setOnClickListener(v -> dismiss());

        binding.saveButton.setOnClickListener(v -> {
            if (callback != null) callback.onResult(area);
            dismiss();
        });

        binding.pickerButton.setOnClickListener(v -> {
            if (ocr != null) ocr.endEditing();
            new AreaPicker(context, result -> {
                if (result == null) return;
                binding.leftEdit.setText(String.valueOf(result.left));
                binding.topEdit.setText(String.valueOf(result.top));
                binding.rightEdit.setText(String.valueOf(result.right));
                binding.bottomEdit.setText(String.valueOf(result.bottom));
                if (test) resetOcr();
            }, area).show();
        });
    }

    // 切换页面、调整区域或识别参数后需要重新取屏。
    private void resetOcr() {
        ocr.clearResults();
        binding.ocrPreview.setImageDrawable(null);
        binding.ocrPreview.setVisibility(GONE);
        ocr.binding.status.setText(R.string.picker_match_ready);
    }

    // 保存和返回时立即移除标记，无需等待系统卸载窗口。
    @Override
    public void dismiss() {
        if (ocr != null) ocr.clearResults();
        super.dismiss();
    }

    // 选取窗临时被隐藏时，同步隐藏屏幕标记。
    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (ocr != null) ocr.syncFrameVisibility();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (ocr != null) resetOcr();
        super.onDetachedFromWindow();
    }

    // 普通区域不查询模型，直连 OCR 卡后才初始化模型名与置信度。
    public static AreaPickerPreview forOcr(Context context, Rect area, OcrTestOptions options,
                                           ResultCallback<Selection> save) {
        AreaPickerPreview preview = new AreaPickerPreview(context, null, area);
        preview.bindOcr(options, save);
        return preview;
    }

    // 区域测试截取当前主屏，参数来自直连的 OCR 卡片。
    private void bindOcr(OcrTestOptions options, ResultCallback<Selection> save) {
        ocr = new OcrTestPanel(this, binding.testBox, options, this::resetOcr);
        PickerScreenTest screen = new PickerScreenTest(this, ocr.binding.status, null);
        panel.enableCollapse(binding.testBox, R.drawable.icon_text_fields);
        binding.switchButton.setVisibility(VISIBLE);
        binding.switchButton.setOnClickListener(v -> {
            ocr.endEditing();
            test = !test;
            binding.title.setText(test ? R.string.picker_ocr_test : R.string.picker_area_title);
            binding.contentBox.setVisibility(test ? GONE : VISIBLE);
            binding.testBox.setVisibility(test ? VISIBLE : GONE);
            binding.testBox.scrollTo(0, 0);
            resetOcr();
        });
        ocr.binding.testButton.setOnClickListener(v -> recognize(screen, ocr.request()));
        if (options.query() != null) {
            String label = getContext().getString(R.string.ocr_query_area_save);
            binding.saveButton.setContentDescription(label);
            androidx.appcompat.widget.TooltipCompat.setTooltipText(binding.saveButton, label);
        }
        binding.saveButton.setOnClickListener(v -> {
            save.onResult(new Selection(new Rect(area), ocr.confidence(), ocr.selectedModel(), ocr.query()));
            dismiss();
        });
    }

    // 仅测试当前屏幕裁剪内容，修改待查文本时复用这次结果。
    private void recognize(PickerScreenTest screen, OcrTestPanel.Request request) {
        if (request == null) return;
        ocr.endEditing();
        resetOcr();
        float density = getResources().getDisplayMetrics().density;
        Rect selected = new Rect(area);
        screen.read(bitmap -> {
            Rect crop = DisplayUtil.safeClipBitmapArea(bitmap, selected.left, selected.top, selected.width(), selected.height());
            if (crop == null) return null;
            Bitmap clip = Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width(), crop.height());
            try {
                var result = request.recognize(clip);
                return new Trial(result, request.query() == null ? null : thumbnail(clip, density),
                        PickerHitFrame.region(crop, bitmap.getWidth(), bitmap.getHeight()));
            } finally {
                if (clip != bitmap) clip.recycle();
            }
        }, trial -> {
            if (trial != null && trial.thumbnail() != null) {
                binding.ocrPreview.setImageBitmap(trial.thumbnail());
                binding.ocrPreview.setVisibility(VISIBLE);
            }
            ocr.accept(trial == null ? null : trial.result(), trial == null ? null : trial.region());
        });
    }

    // 只保留本次选区的独立缩略图，红框单独绘制在实际屏幕上。
    private static Bitmap thumbnail(Bitmap clip, float density) {
        float scale = Math.min(1f, Math.min(240 * density / clip.getWidth(), 96 * density / clip.getHeight()));
        int width = Math.max(1, Math.round(clip.getWidth() * scale));
        int height = Math.max(1, Math.round(clip.getHeight() * scale));
        Bitmap preview = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        new Canvas(preview).drawBitmap(clip, null, new Rect(0, 0, width, height), new Paint(Paint.FILTER_BITMAP_FLAG));
        return preview;
    }

    private int toInt(Editable s) {
        if (s == null || s.length() == 0) return 0;
        try {
            return Integer.parseInt(s.toString());
        } catch (NumberFormatException e) {
            AppLog.e(e);
            return 0;
        }
    }
}
