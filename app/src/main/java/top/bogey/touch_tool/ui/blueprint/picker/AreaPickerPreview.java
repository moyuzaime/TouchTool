package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.text.Editable;
import android.view.LayoutInflater;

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
    private final FloatPickerAreaPreviewBinding binding;
    private final Rect area;
    private boolean test;
    public record Selection(Rect area, int confidence, PinSingleSelect model) {}
    private OcrTestPanel ocr;

    public AreaPickerPreview(@NonNull Context context, ResultCallback<Rect> callback, Rect rect) {
        super(context, callback);
        editable = true;

        area = new Rect(rect);
        binding = FloatPickerAreaPreviewBinding.inflate(LayoutInflater.from(context), this, true);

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

        binding.pickerButton.setOnClickListener(v -> new AreaPicker(context, result -> {
            if (result == null) return;
            binding.leftEdit.setText(String.valueOf(result.left));
            binding.topEdit.setText(String.valueOf(result.top));
            binding.rightEdit.setText(String.valueOf(result.right));
            binding.bottomEdit.setText(String.valueOf(result.bottom));
            if (test) ocr.binding.status.setText(R.string.picker_match_ready);
        }, area).show());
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
        ocr = new OcrTestPanel(binding.testBox, options,
                () -> ocr.binding.status.setText(R.string.picker_match_ready));
        PickerScreenTest screen = new PickerScreenTest(this, ocr.binding.status, null);
        binding.switchButton.setVisibility(VISIBLE);
        binding.switchButton.setOnClickListener(v -> {
            test = !test;
            binding.title.setText(test ? R.string.picker_ocr_test : R.string.picker_area_title);
            binding.contentBox.setVisibility(test ? GONE : VISIBLE);
            binding.testBox.setVisibility(test ? VISIBLE : GONE);
            binding.testBox.scrollTo(0, 0);
            screen.clear();
        });
        ocr.binding.testButton.setOnClickListener(v -> recognize(screen, ocr.request()));
        binding.saveButton.setOnClickListener(v -> {
            save.onResult(new Selection(new Rect(area), ocr.confidence(), ocr.selectedModel()));
            dismiss();
        });
    }

    // 测试当前屏幕裁剪内容，不执行上游任务，也不改 OCR 卡的待查文字。
    private void recognize(PickerScreenTest screen, OcrTestPanel.Request request) {
        if (request == null) return;
        screen.run(false, bitmap -> {
            Bitmap clip = DisplayUtil.safeClipBitmap(bitmap, area.left, area.top, area.width(), area.height());
            if (clip == null) return null;
            try {
                CharSequence value = request.recognize(clip);
                return value.length() == 0 ? null : new PickerScreenTest.Result(value, null, null, null);
            } finally {
                if (clip != bitmap) clip.recycle();
            }
        });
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
