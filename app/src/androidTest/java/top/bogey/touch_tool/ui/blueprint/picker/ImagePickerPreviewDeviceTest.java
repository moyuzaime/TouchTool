package top.bogey.touch_tool.ui.blueprint.picker;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;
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

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.image.FindImagesAction;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.action.image.IsImageExistAction;
import top.bogey.touch_tool.bean.action.image.TouchImageAction;
import top.bogey.touch_tool.utils.ImageMatcher;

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
                    ImageMatcher.Outcome result = ImageMatcher.search(frame, icon(), params, null);
                    assertNotNull(result.first());
                    preview.showResult(frame, result);
                    assertTrue(((TextView) preview.findViewById(R.id.similarity)).getText().toString().contains("ms"));
                    saveView(preview, "vision-preview");
                }
            }
        });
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
