package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.text.Editable;
import android.view.LayoutInflater;

import androidx.annotation.NonNull;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.save.model.LiteRTModel;
import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.save.model.ModelSaver;
import top.bogey.touch_tool.databinding.FloatPickerAreaPreviewBinding;
import top.bogey.touch_tool.ui.custom.ChoiceMenu;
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
    private int ocrAppIndex = 0;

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
            if (test) binding.status.setText(R.string.picker_match_ready);
        }, area).show());
    }

    // 普通区域不查询模型，直连 OCR 卡后才初始化模型名与置信度。
    public static AreaPickerPreview forOcr(Context context, Rect area, int confidence, String model,
                                           ResultCallback<Selection> save) {
        AreaPickerPreview preview = new AreaPickerPreview(context, null, area);
        preview.bindOcr(confidence, model, save);
        return preview;
    }

    // 模型按名称回显，避免模型列表重排后写入错误的下标。
    private void bindOcr(int confidence, String model, ResultCallback<Selection> save) {
        PickerScreenTest screen = new PickerScreenTest(this, binding.status, null);
        List<LiteRTModel> models = ModelSaver.getInstance().getModelList(LiteRTModel.ModelType.OCR);
        List<String> names = new java.util.ArrayList<>();
        for (LiteRTModel item : models) names.add(item.getName());
        ocrAppIndex = Math.max(0, names.indexOf(model));
        binding.switchButton.setVisibility(VISIBLE);
        binding.switchButton.setOnClickListener(v -> {
            test = !test;
            binding.title.setText(test ? R.string.picker_ocr_test : R.string.picker_area_title);
            binding.contentBox.setVisibility(test ? GONE : VISIBLE);
            binding.testBox.setVisibility(test ? VISIBLE : GONE);
            screen.clear();
        });
        binding.timeSlider.setValue(Math.clamp(confidence, 0, 100));
        binding.timeSlider.setLabelFormatter(value -> getContext().getString(R.string.picker_area_offset, (int) value));
        binding.level.setText(getContext().getString(R.string.picker_area_offset, (int) binding.timeSlider.getValue()));
        binding.timeSlider.addOnChangeListener((slider, value, user) -> {
            binding.level.setText(getContext().getString(R.string.picker_area_offset, (int) value));
            screen.clear();
        });
        if (names.isEmpty()) {
            binding.spinner.setText(R.string.check_need_ocr_module_error);
            binding.spinner.setEnabled(false);
            binding.testButton.setEnabled(false);
        } else {
            binding.spinner.setText(names.get(ocrAppIndex));
            binding.spinner.setOnClickListener(v -> ChoiceMenu.show(v, names, ocrAppIndex, position -> {
                binding.spinner.setText(names.get(position));
                ocrAppIndex = position;
                screen.clear();
            }));
            binding.testButton.setOnClickListener(v -> recognize(screen, models.get(ocrAppIndex)));
        }
        binding.saveButton.setOnClickListener(v -> {
            PinSingleSelect selected = null;
            if (!names.isEmpty()) {
                selected = new PinSingleSelect(names);
                selected.setValue(names.get(ocrAppIndex));
            }
            save.onResult(new Selection(new Rect(area), (int) binding.timeSlider.getValue(), selected));
            dismiss();
        });
    }

    // 测试当前屏幕裁剪内容，不执行上游任务，也不改 OCR 卡的待查文字。
    private void recognize(PickerScreenTest screen, LiteRTModel model) {
        int confidence = (int) binding.timeSlider.getValue();
        screen.run(false, bitmap -> {
            Bitmap clip = DisplayUtil.safeClipBitmap(bitmap, area.left, area.top, area.width(), area.height());
            if (clip == null) return null;
            try {
                List<ModelResult> results = model.execute(MainApplication.getInstance().getService(), clip, confidence / 100f);
                StringBuilder text = new StringBuilder();
                for (ModelResult result : results) {
                    if (result.getValue() * 100 >= confidence) text.append(result.getText()).append("\n");
                }
                String value = text.toString().trim();
                return value.isEmpty() ? null : new PickerScreenTest.Result(value, null, null, null);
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
