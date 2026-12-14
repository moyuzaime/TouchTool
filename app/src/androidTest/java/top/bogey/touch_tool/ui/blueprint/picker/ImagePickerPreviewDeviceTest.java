package top.bogey.touch_tool.ui.blueprint.picker;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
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
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.image.FindImagesAction;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.action.image.IsImageExistAction;
import top.bogey.touch_tool.bean.action.image.TouchImageAction;
import top.bogey.touch_tool.utils.ImageMatcher;
import top.bogey.touch_tool.utils.ThemeUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

@RunWith(AndroidJUnit4.class)
public class ImagePickerPreviewDeviceTest {
    @BeforeClass public static void loadNative() {
        System.loadLibrary("native");
    }

    private static Action[] cards() {
        return new Action[]{new FindImageAction(), new FindImagesAction(), new IsImageExistAction(), new TouchImageAction()};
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
    private static Bitmap icon() {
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
                if (action instanceof FindImageAction) {
                    NormalActionCard custom = new NormalActionCard(ctx, task, action);
                    custom.setNeedDraw(true);
                    saveView(custom, "vision-custom");
                    ImagePickerPreview preview = new ImagePickerPreview(ctx, null, icon(), options(action));
                    preview.findViewById(R.id.switchButton).performClick();
                    assertEquals("高级组合", ((TextView) preview.findViewById(R.id.spinner)).getText().toString());
                    Bitmap frame = solid(320, 480, Color.WHITE);
                    new Canvas(frame).drawBitmap(icon(), 64, 64, null);
                    ImageMatcher.Options params = options(action).resolve(null, options(action).selected());
                    ImagePreviewResult result = ImagePreviewResult.search(frame, icon(), params, params.area(), params.similarity(), 2f);
                    assertNotNull(result.outcome().first());
                    preview.showResult(result);
                    assertTrue(((TextView) preview.findViewById(R.id.resultTitle)).getText().toString().contains("112, 112"));
                    assertTrue(((TextView) preview.findViewById(R.id.similarity)).getText().toString().contains("ms"));
                    saveView(preview, "vision-preview");
                    preview.showResult(ImagePreviewResult.failure(R.string.vision_preview_capture_error));
                    assertNull(((ImageView) preview.findViewById(R.id.matchedImage)).getDrawable());
                    assertEquals(ctx.getString(R.string.vision_preview_capture_error),
                            ((TextView) preview.findViewById(R.id.similarity)).getText().toString());
                    assertEquals(View.GONE, preview.findViewById(R.id.progress).getVisibility());
                }
            }
        });
    }

    // 区域裁剪需保留屏幕坐标，越界交集、贴边目标和整屏模板均不能回收或改写原图。
    @Test public void previewCropsAndRestoresScreenCoordinates() {
        Bitmap frame = solid(320, 480, Color.WHITE);
        Bitmap target = icon();
        new Canvas(frame).drawBitmap(target, 224, 384, null);
        Action action = new FindImageAction();
        PinArea area = pin(action, R.string.vision_area).getValue();
        area.setValue(new Rect(150, 260, 460, 520));
        ImageMatcher.Options params = options(action).resolve(null, ImageMatchPins.Mode.STANDARD);
        ImagePreviewResult result = ImagePreviewResult.search(frame, target, params, params.area(), 95, 2f);
        assertEquals(new Rect(224, 384, 320, 480), result.outcome().first().area);
        assertNotNull(result.thumbnail());
        assertFalse(frame.isRecycled());
        assertEquals(Color.WHITE, frame.getPixel(224, 384));
        assertEquals(new Rect(150, 260, 460, 520), params.area());
        assertNull(ImagePreviewResult.search(frame, target, params,
                new Rect(400, 500, 420, 520), 95, 2f).outcome().first());
        result = ImagePreviewResult.search(target, target, params, null, 95, 2f);
        assertNotSame(target, result.thumbnail());
        assertNotNull(result.outcome().first());
        assertEquals(Color.WHITE, target.getPixel(0, 0));
    }

    // 无模板时给出明确提示，不能发起识别或点击。
    @Test public void emptyTemplateDisablesActions() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
            Context ctx = new ContextThemeWrapper(app, R.style.Theme_TouchTool_DayNight);
            ImagePickerPreview preview = new ImagePickerPreview(ctx, null, null, null);
            preview.findViewById(R.id.switchButton).performClick();
            assertEquals(ctx.getString(R.string.vision_preview_empty),
                    ((TextView) preview.findViewById(R.id.similarity)).getText().toString());
            assertFalse(preview.findViewById(R.id.matchButton).isEnabled());
            assertFalse(preview.findViewById(R.id.touchButton).isEnabled());
        });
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
                window[0] = new ImagePickerPreview(context, null, target, null);
                window[0].setFloatCallback(null);
                window[0].show();
            });
            ImagePickerPreview preview = window[0];
            awaitUi(preview::isShown);
            instrument.runOnMainSync(() -> preview.findViewById(R.id.switchButton).performClick());
            awaitUi(() -> preview.isShown() && preview.findViewById(R.id.touchButton).isEnabled());
            instrument.runOnMainSync(() -> {
                assertNotNull(((ImageView) preview.findViewById(R.id.matchedImage)).getDrawable());
                assertEquals(1, tapped.getCount());
                Rect layer = screenBounds(FloatWindow.getView(tag)), box = screenBounds(preview);
                assertTrue(box.contains(layer.centerX(), layer.centerY()));
                preview.findViewById(R.id.touchButton).performClick();
            });
            assertTrue("目标层未收到手势", tapped.await(8, TimeUnit.SECONDS));
            awaitUi(preview::isShown);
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
    private static void awaitUi(BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        AtomicBoolean done = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> done.set(condition.getAsBoolean()));
            if (done.get()) return;
            SystemClock.sleep(50);
        }
        fail("等待真机测试条件超时");
    }

    private static void saveView(View view, String name) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("visionDocs"))) return;
        int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        view.measure(View.MeasureSpec.makeMeasureSpec(850, View.MeasureSpec.AT_MOST), spec);
        view.measure(View.MeasureSpec.makeMeasureSpec(view.getMeasuredWidth(), View.MeasureSpec.EXACTLY), spec);
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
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
