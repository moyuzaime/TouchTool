package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.view.LayoutInflater;
import android.view.View;

import androidx.annotation.NonNull;

import java.util.List;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.databinding.FloatPickerColorPreviewBinding;
import top.bogey.touch_tool.ui.custom.float_view.KeepAliveFloatView;
import top.bogey.touch_tool.utils.AppLog;
import top.bogey.touch_tool.utils.AppUtil;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.utils.listener.TextChangedListener;

@SuppressLint("ViewConstructor")
public class ColorPickerPreview extends BasePicker<PinColor.ColorInfo> {
    private final PickerPanel panel = new PickerPanel(this);
    private final FloatPickerColorPreviewBinding binding;
    private final PinColor.ColorInfo colorInfo;
    private boolean test;
    private PickerScreenTest screen;
    private boolean useSize;
    private Rect region;
    private boolean regionChanged;

    public record Selection(PinColor.ColorInfo color, int similarity, Rect region, boolean regionChanged) {}

    public static void showPicker(ResultCallback<PinColor.ColorInfo> callback, int value) {
        KeepAliveFloatView keepView = (KeepAliveFloatView) FloatWindow.getView(KeepAliveFloatView.class.getName());
        if (keepView == null) return;
        new Handler(Looper.getMainLooper()).post(() -> {
            ColorPickerPreview colorPickerPreview = new ColorPickerPreview(keepView.getThemeContext(), callback, new PinColor.ColorInfo(value, 0, Integer.MAX_VALUE));
            colorPickerPreview.show();
        });
    }

    public ColorPickerPreview(@NonNull Context context, ResultCallback<PinColor.ColorInfo> callback, PinColor.ColorInfo color) {
        super(context, callback);
        editable = true;

        binding = FloatPickerColorPreviewBinding.inflate(LayoutInflater.from(context), panel, true);

        colorInfo = new PinColor.ColorInfo(color.getColor(), color.getMinArea(), color.getMaxArea());

        int colorValue = colorInfo.getColor();
        binding.redEdit.setText(String.valueOf(Color.red(colorValue)));
        binding.greenEdit.setText(String.valueOf(Color.green(colorValue)));
        binding.blueEdit.setText(String.valueOf(Color.blue(colorValue)));

        refreshColorInfo(colorInfo);

        binding.redEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                colorInfo.setRed(toColorInt(s));
                refreshColorInfo(colorInfo);
            }
        });
        binding.greenEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                colorInfo.setGreen(toColorInt(s));
                refreshColorInfo(colorInfo);
            }
        });
        binding.blueEdit.addTextChangedListener(new TextChangedListener() {
            @Override
            public void afterTextChanged(Editable s) {
                colorInfo.setBlue(toColorInt(s));
                refreshColorInfo(colorInfo);
            }
        });

        binding.copyRgbButton.setOnClickListener(v -> AppUtil.copyToClipboard(context, binding.colorRgbText.getText().toString()));
        binding.copyHexButton.setOnClickListener(v -> AppUtil.copyToClipboard(context, binding.colorHexText.getText().toString()));

        binding.backButton.setOnClickListener(v -> dismiss());

        binding.saveButton.setOnClickListener(v -> {
            if (callback != null) callback.onResult(colorInfo);
            dismiss();
        });

        binding.pickerButton.setOnClickListener(v -> new ColorPicker(context, result -> {
            colorInfo.setColor(result.getColor());
            colorInfo.setMinArea(result.getMinArea());
            colorInfo.setMaxArea(result.getMaxArea());
            int resultColor = result.getColor();

            binding.redEdit.setText(String.valueOf(Color.red(resultColor)));
            binding.greenEdit.setText(String.valueOf(Color.green(resultColor)));
            binding.blueEdit.setText(String.valueOf(Color.blue(resultColor)));

            refreshColorInfo(colorInfo);
            if (test) post(() -> binding.matchButton.performClick());
        }, colorInfo, (int) binding.timeSlider.getValue()).show());
    }

    @Override
    public void dismiss() {
        if (screen != null) screen.close();
        super.dismiss();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (screen != null) screen.close();
        super.onDetachedFromWindow();
    }

    // 只给屏幕找色目标开放测试，查找区域仅对应点击颜色卡。
    public static ColorPickerPreview forTarget(Context context, PinColor.ColorInfo color, int similarity,
                                                boolean filterSize, PinArea area, ResultCallback<Selection> save) {
        ColorPickerPreview preview = new ColorPickerPreview(context, null, color);
        preview.bindTarget(similarity, filterSize, area, save);
        return preview;
    }

    // 调整的参数和选取的颜色均留在本窗口，返回时全部放弃。
    private void bindTarget(int similarity, boolean filterSize, PinArea area, ResultCallback<Selection> save) {
        useSize = filterSize;
        screen = new PickerScreenTest(panel, binding.status, binding.matchedImage);
        panel.live.bind(binding.nextHit, hit -> {
            if (hit == null || hit.preview() == null) binding.matchedImage.setImageDrawable(null);
            else binding.matchedImage.setImageBitmap(hit.preview());
            binding.status.setText(hit == null ? getContext().getString(R.string.picker_match_missing)
                    : getContext().getString(R.string.picker_match_found, hit.area().centerX(), hit.area().centerY()));
        });
        panel.enableCollapse(binding.testBox, R.drawable.icon_palette, this::colorProbe);
        binding.switchButton.setVisibility(VISIBLE);
        binding.switchButton.setOnClickListener(v -> {
            test = !test;
            binding.title.setText(test ? R.string.picker_color_test : R.string.picker_color_title);
            binding.contentBox.setVisibility(test ? GONE : VISIBLE);
            binding.testBox.setVisibility(test ? VISIBLE : GONE);
            if (test) binding.matchButton.performClick();
            else screen.close();
        });
        binding.timeSlider.setValue(Math.clamp(similarity, 0, 100));
        binding.timeSlider.setLabelFormatter(value -> getContext().getString(R.string.picker_color_offset, (int) value));
        binding.level.setText(getContext().getString(R.string.picker_color_offset, (int) binding.timeSlider.getValue()));
        binding.timeSlider.addOnChangeListener((slider, value, user) -> {
            binding.level.setText(getContext().getString(R.string.picker_color_offset, (int) value));
            screen.clear();
        });
        if (area != null) {
            binding.regionBox.setVisibility(VISIBLE);
            setRegion(area.getRegionOrNull());
            binding.fullButton.setOnClickListener(v -> {
                regionChanged = true;
                setRegion(null);
                screen.clear();
            });
            binding.regionButton.setOnClickListener(v -> new AreaPicker(getContext(), result -> {
                if (result == null) return;
                regionChanged = true;
                setRegion(new PinArea(result).getRegionOrNull());
                screen.clear();
            }, region == null ? DisplayUtil.getScreenArea(getContext()) : region).show());
        }
        binding.matchButton.setOnClickListener(v -> match(false));
        binding.touchButton.setOnClickListener(v -> match(true));
        binding.saveButton.setOnClickListener(v -> {
            save.onResult(new Selection(colorInfo, (int) binding.timeSlider.getValue(), region, regionChanged));
            dismiss();
        });
    }

    // 全屏与框选区域互斥，重选时沿用上次矩形。
    private void setRegion(Rect value) {
        region = value;
        binding.fullButton.setEnabled(region != null);
        binding.regionButton.setText(region == null ? R.string.picker_test_region_select : R.string.picker_test_region_reselect);
    }

    // 在主线程固定相似度、查找范围和面积限制，实时跟随与试点使用同一套规则。
    private PickerLiveTest.Probe colorProbe() {
        int similarity = (int) binding.timeSlider.getValue();
        int color = colorInfo.getColor();
        int min = colorInfo.getMinArea(), max = colorInfo.getMaxArea();
        Rect bounds = region == null ? null : new Rect(region);
        return new PickerLiveTest.Probe(bitmap -> {
            List<Rect> matches = DisplayUtil.matchColor(bitmap, color, bounds, similarity);
            if (matches == null) return List.of();
            return matches.stream().filter(rect -> {
                int size = rect.width() * rect.height();
                return !useSize || (size >= min && size <= max);
            }).map(rect -> new PickerTarget(new Rect(rect), null, null)).toList();
        }, null, color);
    }

    private void match(boolean touch) {
        var probe = colorProbe();
        screen.run(touch, probe);
    }

    @SuppressLint("DefaultLocale")
    private void refreshColorInfo(PinColor.ColorInfo colorInfo) {
        // 新建颜色的面积上下限均为零。手输 RGB 时先允许所有面积，已框定的范围原样保留。
        if (useSize && colorInfo.getMinArea() == 0 && colorInfo.getMaxArea() == 0) colorInfo.setMaxArea(Integer.MAX_VALUE);
        binding.color.setCardBackgroundColor(colorInfo.getColor());
        binding.colorRgbText.setText(String.format("%d,%d,%d", Color.red(colorInfo.getColor()), Color.green(colorInfo.getColor()), Color.blue(colorInfo.getColor())));
        binding.colorHexText.setText(String.format("#%06X", 0xFFFFFF & colorInfo.getColor()));
    }

    private int toColorInt(Editable s) {
        if (s == null || s.length() == 0) return 0;
        try {
            int i = Integer.parseInt(s.toString());
            return Math.clamp(i, 0, 255);
        } catch (NumberFormatException e) {
            AppLog.e(e);
            return 0;
        }
    }
}
