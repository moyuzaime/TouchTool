package top.bogey.touch_tool.ui.blueprint.picker;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.ListPopupWindow;

import java.util.concurrent.RejectedExecutionException;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.databinding.FloatPickerImagePreviewBinding;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;
import top.bogey.touch_tool.ui.custom.float_view.TouchPathFloatView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.ImageMatcher;
import top.bogey.touch_tool.utils.MatchResult;
import top.bogey.touch_tool.utils.ThreadUtil;
import top.bogey.touch_tool.utils.callback.ResultCallback;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

@SuppressLint("ViewConstructor")
public class ImagePickerPreview extends BasePicker<Bitmap> {
    private final FloatPickerImagePreviewBinding binding;
    private Bitmap template;
    private boolean test;
    private final ImageMatchPins options;
    private ImageMatchPins.Mode mode;
    private int requestId;
    // 识别范围：默认全屏，框选后只在该区域内找图
    private boolean scopeRegion;
    private Rect testArea;

    public ImagePickerPreview(@NonNull Context context, ResultCallback<Bitmap> callback, Bitmap image,
                              ImageMatchPins cardOptions) {
        super(context, callback);
        binding = FloatPickerImagePreviewBinding.inflate(LayoutInflater.from(context), this, true);
        options = cardOptions == null ? new FindImageAction().imageOptions() : cardOptions;
        mode = options.selected();
        ImageMatcher.Options initial = options.resolve(null, mode);
        testArea = initial.area();
        scopeRegion = testArea != null;
        binding.threshold.setText(getResources().getString(R.string.vision_preview_threshold, initial.similarity()));
        binding.linkedHint.setVisibility(options.hasLinkedInputs() ? VISIBLE : GONE);
        template = image;
        binding.current.setImageBitmap(image);

        binding.switchButton.setVisibility(VISIBLE);
        binding.switchButton.setOnClickListener(v -> {
            requestId++;
            test = !test;
            binding.title.setText(test ? R.string.picker_test_title : R.string.picker_image_title);
            binding.current.setVisibility(test ? GONE : VISIBLE);
            binding.testBox.setVisibility(test ? VISIBLE : GONE);
            binding.similarity.setVisibility(test ? VISIBLE : GONE);
            if (test) runTest();
        });

        binding.backButton.setOnClickListener(v -> dismiss());

        binding.saveButton.setOnClickListener(v -> {
            if (callback != null) callback.onResult(template);
            dismiss();
        });

        binding.pickerButton.setOnClickListener(v -> new ImagePicker(context, result -> {
            if (result == null) return;
            template = result;
            binding.current.setImageBitmap(template);
        }, template).show());

        String[] array = getResources().getStringArray(R.array.vision_modes);
        String legacy = getResources().getString(R.string.vision_legacy);
        binding.spinner.setOnClickListener(v -> {
            ListPopupWindow popup = new ListPopupWindow(getContext());
            ArrayAdapter<String> adapter = new ArrayAdapter<>(getContext(), R.layout.widget_textview_item);
            adapter.addAll(array);
            if (options.selected() == ImageMatchPins.Mode.LEGACY) adapter.add(legacy);
            popup.setAdapter(adapter);
            popup.setAnchorView(binding.spinner);
            popup.setModal(true);
            popup.setWidth(DisplayUtil.measureArrayAdapterContentWidth(getContext(), adapter));
            popup.setOnItemClickListener((parent, view, position, id) -> {
                mode = ImageMatchPins.Mode.values()[position];
                binding.spinner.setText(adapter.getItem(position));
                popup.dismiss();
                runTest();
            });
            popup.show();
        });
        binding.spinner.setText(mode == ImageMatchPins.Mode.LEGACY ? legacy : array[mode.ordinal()]);

        // 识别范围：全屏 / 区域，以及框选、复制区域、粘贴区域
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
        binding.pasteAreaButton.setOnClickListener(v -> pasteAreaFromClipboard());
        applyScope();

        binding.matchButton.setOnClickListener(v -> runTest());

        binding.touchButton.setOnClickListener(v -> runTest(true));
    }

    @Override
    public void dismiss() {
        requestId++;
        super.dismiss();
    }

    // 从针脚剪贴板粘贴一块区域作为识别范围
    private void pasteAreaFromClipboard() {
        if (!(PinView.peekCopyValue() instanceof PinArea)) return;
        PinObject object = PinView.consumeCopyValue();
        if (!(object instanceof PinArea area)) return;
        Rect value = area.getValue();
        Rect screenArea = DisplayUtil.getScreenArea(getContext());
        testArea = (value == null || value.isEmpty()
                || (value.left <= 0 && value.top <= 0 && value.right >= screenArea.width() - 2 && value.bottom >= screenArea.height() - 2))
                ? null : new Rect(value);
        scopeRegion = true;
        applyScope();
        runTest();
    }

    private void openRegionPicker() {
        Rect rect = testArea == null ? DisplayUtil.getScreenArea(getContext()) : new Rect(testArea);
        FloatWindow.hide(tag);
        new AreaPicker(getContext(), result -> {
            FloatWindow.show(tag);
            if (result == null) return;
            Rect screenArea = DisplayUtil.getScreenArea(getContext());
            if (result.left <= 0 && result.top <= 0 && result.right >= screenArea.width() - 2 && result.bottom >= screenArea.height() - 2) {
                scopeRegion = false;
                testArea = null;
            } else {
                scopeRegion = true;
                testArea = new Rect(result);
            }
            applyScope();
            postDelayed(this::runTest, 250);
        }, rect).show();
    }

    private void setScope(boolean region) {
        if (scopeRegion == region) return;
        scopeRegion = region;
        applyScope();
        runTest();
    }

    private void applyScope() {
        binding.scopeFullButton.setAlpha(scopeRegion ? 0.55f : 1f);
        binding.scopeRegionButton.setAlpha(scopeRegion ? 1f : 0.55f);
        binding.regionSelectButton.setText(testArea == null ? R.string.picker_test_region_select : R.string.picker_test_region_reselect);
        binding.copyAreaButton.setVisibility(testArea == null ? GONE : VISIBLE);
    }

    // 切换测试方式或区域只影响本次预览，不修改卡片。
    private void runTest() {
        runTest(false);
    }

    // 隐藏浮窗截屏，后台匹配。关闭或发起新测试后丢弃旧结果，避免延迟点击。
    private void runTest(boolean touch) {
        int id = ++requestId;
        ImageMatcher.Options initial = options.resolve(null, mode);
        ImageMatcher.Options params = new ImageMatcher.Options(initial.similarity(), initial.downsample(),
                initial.scales(), initial.levels(), initial.algorithm(), initial.sensitivity(),
                initial.review(), initial.smart(), initial.limit(), scopeRegion ? testArea : null);
        Bitmap target = template;
        binding.matchedImage.setImageDrawable(null);
        binding.similarity.setText("…");
        FloatWindow.hide(tag);
        postDelayed(() -> {
            if (id != requestId) return;
            MainAccessibilityService service = MainApplication.getInstance().getService();
            Runnable job = () -> {
                Bitmap bitmap;
                try {
                    bitmap = snapshot(service);
                } finally {
                    post(() -> {
                        if (id == requestId) FloatWindow.show(tag);
                    });
                }
                ImageMatcher.Outcome result = ImageMatcher.search(bitmap, target, params, null);
                post(() -> {
                    try {
                        if (id != requestId || !test || !isAttachedToWindow()) return;
                        showResult(bitmap, result);
                        MatchResult best = result.first();
                        if (touch && best != null && service != null && service.isEnabled()) {
                            int x = best.area.centerX(), y = best.area.centerY();
                            service.runGesture(x, y, 50, null);
                            TouchPathFloatView.showGesture(x, y);
                        }
                    } finally {
                        if (bitmap != null) bitmap.recycle();
                    }
                });
            };
            try {
                ThreadUtil.getExecutorService().execute(job);
            } catch (RejectedExecutionException busy) {
                FloatWindow.show(tag);
                binding.similarity.setText(R.string.vision_busy);
            }
        }, 100);
    }

    // 截图缓存可能被并行任务的下一次截图回收，预览独占一份直到绘制完成。
    private static Bitmap snapshot(MainAccessibilityService service) {
        if (service == null || !service.isEnabled()) return null;
        Bitmap src = service.tryGetScreenShot();
        try {
            return src == null || src.isRecycled() ? null : src.copy(Bitmap.Config.ARGB_8888, false);
        } catch (IllegalStateException recycled) {
            return null;
        }
    }

    // 展示实际命中结果，只在预览副本上绘制红框。
    void showResult(Bitmap bitmap, ImageMatcher.Outcome result) {
        MatchResult best = result.first();
        binding.matchedImage.setImageDrawable(null);
        if (best == null) {
            binding.similarity.setText(result.reason());
            return;
        }
        binding.similarity.setText(getResources().getString(R.string.vision_preview_info,
                (int) (best.value * 100), result.elapsed(), best.scale));
        Rect rect = best.area;
        int px = (int) DisplayUtil.dp2px(getContext(), 16);
        Rect area = DisplayUtil.safeClipBitmapArea(bitmap, rect.left - px, rect.top - px, rect.width() + px * 2, rect.height() + px * 2);
        if (area == null) return;
        Bitmap clipBitmap = DisplayUtil.safeClipBitmap(bitmap, area.left, area.top, area.width(), area.height());
        if (clipBitmap == null) return;
        Paint paint = new Paint();
        paint.setColor(Color.RED);
        paint.setStrokeWidth(2);
        paint.setStyle(Paint.Style.STROKE);
        if (clipBitmap == bitmap || !clipBitmap.isMutable()) clipBitmap = clipBitmap.copy(Bitmap.Config.ARGB_8888, true);
        Canvas canvas = new Canvas(clipBitmap);
        canvas.translate(rect.left - area.left, rect.top - area.top);
        canvas.drawRect(new Rect(0, 0, rect.width(), rect.height()), paint);
        clipBitmap.setDensity(Bitmap.DENSITY_NONE);
        binding.matchedImage.setImageBitmap(clipBitmap);
    }
}
