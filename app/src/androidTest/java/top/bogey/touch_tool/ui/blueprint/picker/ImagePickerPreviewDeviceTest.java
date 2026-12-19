package top.bogey.touch_tool.ui.blueprint.picker;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.picker.PickerTargetDeviceTest.visibleFrame;
import static top.bogey.touch_tool.ui.blueprint.picker.PickerTargetDeviceTest.screenFrame;

import android.app.Instrumentation;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.ui.blueprint.card.CreateListActionCard;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.image.FindImageBatchAction;
import top.bogey.touch_tool.bean.action.image.FindImagesAction;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.action.image.IsImageExistAction;
import top.bogey.touch_tool.bean.action.image.TouchImageAction;
import top.bogey.touch_tool.bean.action.list.MakeListAction;
import top.bogey.touch_tool.vision.VisionEngine;
import top.bogey.touch_tool.utils.ThemeUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

@RunWith(AndroidJUnit4.class)
public class ImagePickerPreviewDeviceTest {
    @BeforeClass public static void loadNative() {
        System.loadLibrary("native");
    }

    private static Action[] cards() {
        return new Action[]{new FindImageAction(), new FindImagesAction(), new FindImageBatchAction(), new IsImageExistAction(), new TouchImageAction()};
    }

    private static Pin pin(Action action, int title) {
        return action.getPins().stream().filter(p -> p.getTitleId() == title).findFirst().orElseThrow();
    }

    private static ImageMatchPins options(Action action) {
        return ((ImageMatchPins.Owner) action).imageOptions();
    }

    private static Bitmap solid(int w, int h, int color) {
        Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        image.eraseColor(color);
        return image;
    }

    // 与问题复现使用同一张 96 像素模板。
    static Bitmap icon() {
        Bitmap icon = solid(96, 96, Color.WHITE);
        Paint paint = new Paint();
        Canvas canvas = new Canvas(icon);
        paint.setColor(Color.RED);
        canvas.drawRect(16, 16, 80, 80, paint);
        paint.setColor(Color.BLUE);
        canvas.drawRect(40, 24, 64, 72, paint);
        paint.setColor(Color.GREEN);
        canvas.drawRect(24, 48, 48, 64, paint);
        return icon;
    }

    // 真机使用实际卡片与预览布局。显式带 -e visionDocs true 时保留文档原图。
    @Test public void modeVisibilityAndPreview() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
            Configuration config = new Configuration(app.getResources().getConfiguration());
            config.densityDpi = 320;
            config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_NO;
            Context ctx = new ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_TouchTool_DayNight);
            for (Action action : cards()) {
                Task task = new Task();
                task.addAction(action);
                action.setExpandType(Action.ExpandType.FULL);
                NormalActionCard card = new NormalActionCard(ctx, task, action);
                card.setNeedDraw(true);
                Pin mode = pin(action, R.string.vision_mode);
                assertEquals(View.VISIBLE, card.getPinView(mode.getId()).getVisibility());
                saveView(card, action.getType().name());
                mode.getValue(PinSingleSelect.class).setIndex(6);
                mode.notifyValueUpdated(task);
                Pin strategy = pin(action, R.string.vision_strategy);
                assertEquals(View.VISIBLE, card.getPinView(strategy.getId()).getVisibility());
                strategy.getValue(PinSingleSelect.class).setIndex(2);
                strategy.notifyValueUpdated(task);
                assertEquals(View.VISIBLE, card.getPinView(pin(action, R.string.vision_levels).getId()).getVisibility());
                assertEquals(View.GONE, card.getPinView(pin(action, R.string.vision_speed).getId()).getVisibility());
                if (action instanceof FindImageBatchAction batch) {
                    MakeListAction list = new MakeListAction();
                    task.addAction(list);
                    list.getListPin().mutualAddLink(task, pin(batch, R.string.vision_targets));
                    batch.setPos(36, 18);
                    Pin item = list.getDynamicPins().get(0);
                    Bitmap target = icon();
                    item.getValue(PinImage.class).setImage(target);
                    var picker = ImagePickerPreview.forListItem(ctx, item, batch, values -> fail());
                    picker.findViewById(R.id.switchButton).performClick();
                    Bitmap frame = solid(320, 480, Color.WHITE);
                    new Canvas(frame).drawBitmap(target, 64, 64, null);
                    var params = options(batch).resolve(null, options(batch).selected());
                    picker.showResult(ImagePreviewResult.search(frame, target, params, null, 2f));
                    assertNotNull(((ImageView) picker.findViewById(R.id.matchedImage)).getDrawable());
                    assertEquals(View.VISIBLE, picker.findViewById(R.id.linkedHint).getVisibility());
                    saveView(picker, "vision-batch-preview");
                }
                if (action instanceof FindImageAction) {
                    NormalActionCard custom = new NormalActionCard(ctx, task, action);
                    custom.setNeedDraw(true);
                    saveView(custom, "vision-custom");
                    var plain = new ImagePickerPreview(ctx, image -> fail(), icon());
                    saveView(plain, "vision-picker-plain");
                    var smart = ImagePickerPreview.forTemplate(ctx, icon(), new FindImageAction().imageOptions(), values -> fail());
                    saveView(smart, "vision-picker-target");
                    smart.findViewById(R.id.switchButton).performClick();
                    smart.findViewById(R.id.parametersButton).performClick();
                    assertNotNull(smart.findViewWithTag(R.string.vision_preference));
                    saveView(smart, "vision-smart");
                    ImagePickerPreview preview = ImagePickerPreview.forTemplate(ctx, icon(), options(action), values -> fail());
                    preview.findViewById(R.id.switchButton).performClick();
                    assertEquals("高级组合", ((TextView) preview.findViewById(R.id.spinner)).getText().toString());
                    Bitmap frame = solid(320, 480, Color.WHITE);
                    new Canvas(frame).drawBitmap(icon(), 64, 64, null);
                    VisionEngine.Options params = options(action).resolve(null, options(action).selected());
                    ImagePreviewResult result = ImagePreviewResult.search(frame, icon(), params, params.area(), 2f);
                    assertNotNull(result.outcome().first());
                    preview.showResult(result);
                    assertTrue(((TextView) preview.findViewById(R.id.resultTitle)).getText().toString().contains("112, 112"));
                    assertTrue(((TextView) preview.findViewById(R.id.similarity)).getText().toString().contains("ms"));
                    saveView(preview, "vision-preview");
                    preview.showResult(ImagePreviewResult.measure(frame, icon(), params, params.area(), 2f,
                            0, 0, () -> false, done -> {}));
                    saveView(preview, "vision-compare");
                    preview.findViewById(R.id.parametersButton).performClick();
                    EditText input = preview.findViewById(R.id.thresholdInput);
                    assertTrue(input instanceof com.google.android.material.textfield.TextInputEditText);
                    input.setText("");
                    preview.findViewById(R.id.applyButton).performClick();
                    assertEquals(View.VISIBLE, preview.findViewById(R.id.thresholdError).getVisibility());
                    input.setText("100");
                    assertEquals(View.GONE, preview.findViewById(R.id.thresholdError).getVisibility());
                    preview.findViewById(R.id.increaseButton).performClick();
                    assertEquals("100", input.getText().toString());
                    input.setText("0");
                    preview.findViewById(R.id.decreaseButton).performClick();
                    assertEquals("0", input.getText().toString());
                    input.setText("101");
                    preview.findViewById(R.id.applyButton).performClick();
                    assertEquals(View.VISIBLE, preview.findViewById(R.id.thresholdError).getVisibility());
                    input.setText("86");
                    preview.findViewById(R.id.increaseButton).performClick();
                    assertEquals("87", input.getText().toString());
                    assertNotNull(preview.findViewWithTag(R.string.vision_levels));
                    choose(preview, R.string.vision_strategy, 1);
                    assertNull(preview.findViewWithTag(R.string.vision_levels));
                    assertNotNull(preview.findViewWithTag(R.string.vision_review));
                    choose(preview, R.string.vision_algorithm, 2);
                    choose(preview, R.string.vision_speed, 1);
                    choose(preview, R.string.vision_sensitivity, 2);
                    assertNull(preview.findViewWithTag(R.string.vision_review));
                    assertNotNull(preview.findViewWithTag(R.string.vision_color_check));
                    assertEquals("87", input.getText().toString());
                    saveView(preview, "vision-settings");
                    preview.findViewById(R.id.applyButton).performClick();
                    assertEquals("阈值 87%", ((TextView) preview.findViewById(R.id.threshold)).getText().toString());
                    preview.findViewById(R.id.threshold).performClick();
                    assertNotNull(preview.findViewWithTag(R.string.vision_speed));
                    preview.findViewById(R.id.restoreButton).performClick();
                    assertEquals("80", input.getText().toString());
                    assertNotNull(preview.findViewWithTag(R.string.vision_levels));
                    preview.findViewById(R.id.cancelButton).performClick();
                    assertEquals("阈值 87%", ((TextView) preview.findViewById(R.id.threshold)).getText().toString());
                    assertEquals(2, strategy.getValue(PinSingleSelect.class).getIndex());
                    preview.showResult(ImagePreviewResult.failure(R.string.vision_preview_capture_error));
                    assertNull(((ImageView) preview.findViewById(R.id.matchedImage)).getDrawable());
                    assertEquals(ctx.getString(R.string.vision_preview_capture_error),
                            ((TextView) preview.findViewById(R.id.similarity)).getText().toString());
                    assertEquals(View.GONE, preview.findViewById(R.id.progress).getVisibility());
                }
            }
        });
    }

    // 同一行第一个控件是参数名，其余按卡片选项顺序排列。
    private static void choose(View preview, int title, int index) {
        ViewGroup row = preview.findViewWithTag(title);
        assertNotNull(row);
        row.getChildAt(index + 1).performClick();
    }

    // 使用真实卡片的匹配入口核对草稿隔离、临时切换、比例多选和复核分支。
    @Test public void previewSettingsFollowModeAndStayLocal() {
        for (Action card : cards()) {
            ImageMatchPins source = options(card);
            ImageMatchPins.Preview preview = new ImageMatchPins.Preview(source);
            for (ImageMatchPins.Mode mode : ImageMatchPins.Mode.values()) {
                if (mode == ImageMatchPins.Mode.LEGACY) continue;
                preview.select(mode);
                VisionEngine.Options expected = source.resolve(null, mode);
                VisionEngine.Options actual = preview.resolve();
                assertEquals(expected.smart(), actual.smart());
                assertEquals(expected.algorithm(), actual.algorithm());
                assertEquals(expected.levels(), actual.levels());
                assertEquals(expected.downsample(), actual.downsample());
                assertArrayEquals(expected.scales(), actual.scales(), 0);
            }
            preview.setThreshold(87);
            field(preview, R.string.vision_strategy).getValue(PinSingleSelect.class).setIndex(1);
            field(preview, R.string.vision_algorithm).getValue(PinSingleSelect.class).setIndex(2);
            field(preview, R.string.vision_speed).getValue(PinSingleSelect.class).setIndex(2);
            field(preview, R.string.vision_sensitivity).getValue(PinSingleSelect.class).setIndex(3);
            field(preview, R.string.vision_color_check).getValue(PinBoolean.class).setValue(true);
            PinMultiSelect scales = field(preview, R.string.vision_scales).getValue();
            scales.add(new PinInteger(80));
            scales.add(new PinInteger(120));
            ImageMatchPins.Preview copy = preview.copy();
            scales.clear();
            copy.select(ImageMatchPins.Mode.STANDARD);
            assertTrue(copy.visibleOptions().isEmpty());
            assertEquals(0, copy.resolve().algorithm());
            copy.select(ImageMatchPins.Mode.CUSTOM);
            VisionEngine.Options result = copy.resolve();
            assertEquals(87, result.similarity());
            assertEquals(2, result.algorithm());
            assertEquals(4, result.downsample());
            assertEquals(3, result.sensitivity());
            assertTrue(result.review());
            assertArrayEquals(new double[]{0.8, 1.2}, result.scales(), 0);
            assertEquals(80, source.resolve(null, source.selected()).similarity());
            assertEquals(0, source.resolve(null, ImageMatchPins.Mode.CUSTOM).algorithm());
        }
    }

    // 只从当前已显示的参数取值。
    private static Pin field(ImageMatchPins.Preview preview, int title) {
        return preview.visibleOptions().stream().filter(p -> p.getTitleId() == title).findFirst().orElseThrow();
    }

    // 区域裁剪需保留屏幕坐标，越界交集、贴边目标和整屏模板均不能回收或改写原图。
    @Test public void previewCropsAndRestoresScreenCoordinates() {
        Bitmap frame = solid(320, 480, Color.WHITE);
        Bitmap target = icon();
        new Canvas(frame).drawBitmap(target, 224, 384, null);
        Action action = new FindImageAction();
        PinArea area = pin(action, R.string.vision_area).getValue();
        area.setValue(new Rect(150, 260, 460, 520));
        VisionEngine.Options params = options(action).resolve(null, ImageMatchPins.Mode.STANDARD);
        ImagePreviewResult result = ImagePreviewResult.search(frame, target, params, params.area(), 2f);
        assertEquals(new Rect(224, 384, 320, 480), result.outcome().first().area);
        assertNotNull(result.thumbnail());
        assertFalse(frame.isRecycled());
        assertEquals(Color.WHITE, frame.getPixel(224, 384));
        assertEquals(new Rect(150, 260, 460, 520), params.area());
        assertNull(ImagePreviewResult.search(frame, target, params,
                new Rect(400, 500, 420, 520), 2f).outcome().first());
        result = ImagePreviewResult.search(target, target, params, null, 2f);
        assertNotSame(target, result.thumbnail());
        assertEquals(Color.WHITE, result.thumbnail().getPixel(0, 0));
        assertNotNull(result.outcome().first());
        assertEquals(Color.WHITE, target.getPixel(0, 0));
    }

    // 同帧重复测量必须稳定；取消后不再提交剩余轮次。
    @Test public void repeatedAndComparedPreview() {
        Bitmap target = icon();
        var params = VisionEngine.Options.reference(80, 1, null);
        for (int count : new int[]{0, 10, 100, 1000}) {
            var result = ImagePreviewResult.measure(target, target, params, null, 1f, count, 0,
                    () -> false, done -> {});
            assertNotNull(result.outcome().first());
            assertTrue(result.details(), result.details().contains(count == 0 ? "一致" : count + " 次"));
            if (count > 0) assertTrue(result.details().contains("差异 0"));
        }
        var stop = new AtomicBoolean();
        var result = ImagePreviewResult.measure(target, target, params, null, 1f, 1000, 0, stop::get,
                done -> { assertEquals(10, done); stop.set(true); });
        assertNull(result.outcome().first());
        assertTrue(stop.get());
    }

    // 无模板时给出明确提示，不能发起识别或点击。
    @Test public void emptyTemplateDisablesActions() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
            Context ctx = new ContextThemeWrapper(app, R.style.Theme_TouchTool_DayNight);
            var preview = ImagePickerPreview.forTemplate(ctx, null, new FindImageAction().imageOptions(), values -> fail());
            assertEquals(View.VISIBLE, preview.findViewById(R.id.switchButton).getVisibility());
            preview.findViewById(R.id.switchButton).performClick();
            assertEquals(ctx.getString(R.string.vision_preview_empty),
                    ((TextView) preview.findViewById(R.id.similarity)).getText().toString());
            assertFalse(preview.findViewById(R.id.matchButton).isEnabled());
            assertFalse(preview.findViewById(R.id.touchButton).isEnabled());
        });
    }

    // 在测试图层上框选当前列表项，实际截图匹配后同时保存图片和阈值。
    @Test public void pickAndMatchBatchItemOnDevice() {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("visionOverlay")));
        var instrument = InstrumentationRegistry.getInstrumentation();
        var app = MainApplication.getInstance();
        awaitUi(() -> app.getService() != null && app.getService().isEnabled());
        String tag = "vision-batch-target";
        var batch = new FindImageBatchAction();
        var list = new MakeListAction();
        var item = list.getDynamicPins().get(0);
        try {
            instrument.runOnMainSync(() -> {
                Context ctx = ThemeUtil.wrap(app.getService());
                var layer = new ImageView(ctx);
                layer.setImageBitmap(icon());
                layer.setScaleType(ImageView.ScaleType.CENTER);
                layer.setBackgroundColor(Color.WHITE);
                assertTrue(FloatWindow.with(app.getService()).setLayout(layer).setTag(tag).setSpecial(true)
                        .setDragAble(false).setSize(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).show());
                Task task = new Task() { @Override public void save() {} };
                task.addAction(list);
                task.addAction(batch);
                list.getListPin().mutualAddLink(task, pin(batch, R.string.vision_targets));
                list.setExpandType(Action.ExpandType.FULL);
                var card = new CreateListActionCard(ctx, task, list);
                card.setNeedDraw(true);
                card.ensureWidgets();
                card.getPinView(item.getId()).findViewById(R.id.pickButton).performClick();
            });
            var preview = (ImagePickerPreview) FloatWindow.getView(ImagePickerPreview.class.getName());
            awaitUi(preview::isShown);
            instrument.runOnMainSync(() -> preview.findViewById(R.id.pickerButton).performClick());
            var picker = (ImagePicker) FloatWindow.getView(ImagePicker.class.getName());
            awaitUi(() -> picker.isShown() && picker.screenInfo != null && picker.screenInfo.getScreenShot() != null);
            instrument.runOnMainSync(() -> {
                Rect layer = screenBounds(FloatWindow.getView(tag)), box = screenBounds(picker);
                int x = layer.centerX() - box.left, y = layer.centerY() - box.top;
                for (int event : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}) {
                    long now = SystemClock.uptimeMillis();
                    int delta = event == MotionEvent.ACTION_DOWN ? -60 : 60;
                    MotionEvent touch = MotionEvent.obtain(now, now, event, x + delta, y + delta, 0);
                    picker.onTouchEvent(touch);
                    touch.recycle();
                }
                picker.findViewById(R.id.saveButton).performClick();
                assertNull(item.getValue(PinImage.class).getImage());
                var picked = (ImageView) preview.findViewById(R.id.current);
                assertNotNull("取图窗口未回传图片", picked.getDrawable());
                var bitmap = ((android.graphics.drawable.BitmapDrawable) picked.getDrawable()).getBitmap();
                assertEquals(120, bitmap.getWidth());
                assertEquals("框选区域没有覆盖测试图层", Color.BLUE, bitmap.getPixel(64, 60));
            });
            // 取图窗口摘除时才会重新显示预览，不能在隐藏状态提前点击测试。
            awaitUi(() -> !picker.isAttachedToWindow() && preview.isShown());
            instrument.runOnMainSync(() -> preview.findViewById(R.id.switchButton).performClick());
            awaitUi(() -> preview.isShown() && preview.findViewById(R.id.matchButton).isEnabled() && visibleFrame() != null);
            instrument.runOnMainSync(() -> {
                assertNotNull(((TextView) preview.findViewById(R.id.similarity)).getText().toString(),
                        ((ImageView) preview.findViewById(R.id.matchedImage)).getDrawable());
                Rect target = screenBounds(FloatWindow.getView(tag));
                Rect red = screenFrame();
                assertEquals(target.centerX(), red.centerX(), 4);
                assertEquals(target.centerY(), red.centerY(), 4);
                assertEquals(120, red.width(), 14);
                preview.findViewById(R.id.threshold).performClick();
                assertNull(visibleFrame());
                ((EditText) preview.findViewById(R.id.thresholdInput)).setText("89");
                preview.findViewById(R.id.applyButton).performClick();
                preview.findViewById(R.id.saveButton).performClick();
                assertEquals(120, item.getValue(PinImage.class).getImage().getWidth());
                assertEquals(89, batch.imageOptions().resolve(null, batch.imageOptions().selected()).similarity());
                assertTrue(batch.usesTargetsFrom(list.getListPin()));
            });
        } finally {
            instrument.runOnMainSync(() -> {
                FloatWindow.dismiss(ImagePicker.class.getName());
                FloatWindow.dismiss(ImagePickerPreview.class.getName());
                FloatWindow.dismiss(tag);
            });
        }
    }

    // 显式指定 -e visionOverlay true 时，用独立测试层接收真实手势，不点击桌面或其他应用。
    @Test public void tapThroughPreviewOnDevice() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("visionOverlay")));
        Instrumentation instrument = InstrumentationRegistry.getInstrumentation();
        MainApplication app = MainApplication.getInstance();
        awaitUi(() -> app.getService() != null && app.getService().isEnabled());
        String tag = "vision-test-target";
        CountDownLatch tapped = new CountDownLatch(1);
        ImagePickerPreview[] window = new ImagePickerPreview[1];
        try {
            instrument.runOnMainSync(() -> {
                Context context = ThemeUtil.wrap(app.getService());
                Bitmap target = icon();
                ImageView layer = new ImageView(context);
                layer.setBackgroundColor(Color.WHITE);
                layer.setScaleType(ImageView.ScaleType.CENTER);
                layer.setImageBitmap(target);
                layer.setOnClickListener(v -> tapped.countDown());
                assertTrue(FloatWindow.with(app.getService()).setLayout(layer).setTag(tag).setSpecial(true)
                        .setDragAble(false).setSize(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).show());
                window[0] = ImagePickerPreview.forTemplate(context, target, new FindImageAction().imageOptions(), values -> fail());
                window[0].setFloatCallback(null);
                window[0].show();
            });
            ImagePickerPreview preview = window[0];
            awaitUi(preview::isShown);
            instrument.runOnMainSync(() -> preview.findViewById(R.id.switchButton).performClick());
            awaitUi(() -> preview.isShown() && preview.findViewById(R.id.touchButton).isEnabled() && visibleFrame() != null);
            instrument.runOnMainSync(() -> {
                preview.findViewById(R.id.threshold).performClick();
                ((EditText) preview.findViewById(R.id.thresholdInput)).setText("87");
                choose(preview, R.string.vision_preference, 0);
            });
            awaitUi(() -> preview.findViewById(R.id.thresholdInput).getWidth() > 0);
            instrument.runOnMainSync(() -> {
                EditText input = preview.findViewById(R.id.thresholdInput);
                float left = input.getLayout().getLineLeft(0) - input.getScrollX();
                float right = input.getLayout().getLineRight(0) - input.getScrollX();
                assertTrue("阈值文本超出输入框", left >= 0 && right <= input.getWidth() && right > left);
                preview.findViewById(R.id.applyButton).performClick();
            });
            awaitUi(() -> preview.isShown() && preview.findViewById(R.id.touchButton).isEnabled() && visibleFrame() != null);
            instrument.runOnMainSync(() -> {
                assertNotNull(((ImageView) preview.findViewById(R.id.matchedImage)).getDrawable());
                assertEquals(1, tapped.getCount());
                Rect layer = screenBounds(FloatWindow.getView(tag)), box = screenBounds(preview);
                assertTrue(box.contains(layer.centerX(), layer.centerY()));
                assertTrue(screenFrame().contains(layer.centerX(), layer.centerY()));
                preview.findViewById(R.id.touchButton).performClick();
            });
            assertTrue("目标层未收到手势", tapped.await(8, TimeUnit.SECONDS));
            awaitUi(() -> preview.isShown() && visibleFrame() != null);
            instrument.runOnMainSync(() -> PickerTargetDeviceTest.tapButton(preview, R.id.collapseButton));
            awaitUi(() -> PickerTargetDeviceTest.isButtonOnly(preview));
            PickerTargetDeviceTest.moveAside(preview);
            instrument.runOnMainSync(() -> {
                Rect layer = screenBounds(FloatWindow.getView(tag));
                assertTrue(screenFrame().contains(layer.centerX(), layer.centerY()));
                PickerTargetDeviceTest.saveScreenHit(FloatWindow.getView(tag), preview, "vision-screen-hit");
            });
            ImageView layer = (ImageView) FloatWindow.getView(tag);
            instrument.runOnMainSync(() -> layer.setPadding(480, 0, 0, 0));
            awaitUi(() -> visibleFrame() != null && ((PickerHitFrame) visibleFrame()).outline().centerX()
                    > screenBounds(layer).centerX() + 180);
            instrument.runOnMainSync(() -> layer.setImageDrawable(null));
            awaitUi(() -> visibleFrame() == null);
            instrument.runOnMainSync(() -> layer.setImageBitmap(icon()));
            awaitUi(() -> visibleFrame() != null);
            instrument.runOnMainSync(() -> {
                PickerTargetDeviceTest.tapButton(preview, R.id.restorePickerButton);
            });
            awaitUi(() -> preview.findViewById(R.id.testBox).isShown() && preview.getWidth() > 300);
            instrument.runOnMainSync(() -> {
                android.graphics.RectF mark = ((PickerHitFrame) visibleFrame()).outline();
                String title = preview.getContext().getString(R.string.vision_preview_hit, (int) mark.centerX(), (int) mark.centerY());
                assertEquals(title, ((TextView) preview.findViewById(R.id.resultTitle)).getText().toString());
                assertNotNull(visibleFrame());
                preview.findViewById(R.id.switchButton).performClick();
                assertTrue(FloatWindow.getViews(PickerHitFrame.class).isEmpty());
            });
        } finally {
            instrument.runOnMainSync(() -> {
                if (window[0] != null) window[0].dismiss();
                FloatWindow.dismiss(tag);
            });
        }
    }

    // 比较不同窗口内控件的位置时统一使用屏幕坐标。
    private static Rect screenBounds(View view) {
        int[] point = new int[2];
        view.getLocationOnScreen(point);
        return new Rect(point[0], point[1], point[0] + view.getWidth(), point[1] + view.getHeight());
    }

    // 在主线程读取悬浮窗状态，避免按固定延时猜测截图和匹配的完成时间。
    static void awaitUi(BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        AtomicBoolean done = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> done.set(condition.getAsBoolean()));
            if (done.get()) return;
            SystemClock.sleep(50);
        }
        fail("等待真机测试条件超时");
    }

    static void saveView(View view, String name) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("visionDocs"))) return;
        int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        view.measure(View.MeasureSpec.makeMeasureSpec(850, View.MeasureSpec.AT_MOST), spec);
        view.measure(View.MeasureSpec.makeMeasureSpec(view.getMeasuredWidth(), View.MeasureSpec.EXACTLY), spec);
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
        // 居中的单行输入框在绘制前才会定位可见文本。
        view.getViewTreeObserver().dispatchOnPreDraw();
        Bitmap bitmap = solid(view.getWidth() + 48, view.getHeight() + 48, Color.WHITE);
        bitmap.setDensity(view.getResources().getDisplayMetrics().densityDpi);
        Canvas canvas = new Canvas(bitmap);
        canvas.translate(24, 24);
        view.draw(canvas);
        File file = new File(view.getContext().getCacheDir(), "vision-doc-" + name + ".png");
        try (FileOutputStream stream = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
