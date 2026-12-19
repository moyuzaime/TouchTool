package top.bogey.touch_tool.ui.blueprint.picker;

import static org.junit.Assert.*;
import static top.bogey.touch_tool.ui.blueprint.picker.ImagePickerPreviewDeviceTest.awaitUi;
import static top.bogey.touch_tool.ui.blueprint.picker.ImagePickerPreviewDeviceTest.saveView;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.Spannable;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.google.android.material.textfield.TextInputLayout;

import org.junit.Test;

import java.util.List;
import java.util.concurrent.FutureTask;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.image.ColorEqualAction;
import top.bogey.touch_tool.bean.action.image.CropImageAction;
import top.bogey.touch_tool.bean.action.image.FindColorsAction;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.image.GetImageAction;
import top.bogey.touch_tool.bean.action.image.IsColorExistAction;
import top.bogey.touch_tool.bean.action.image.TouchColorAction;
import top.bogey.touch_tool.bean.action.node.FindNodeAction;
import top.bogey.touch_tool.bean.action.node.IsNodeExistAction;
import top.bogey.touch_tool.bean.action.point.GestureAction;
import top.bogey.touch_tool.bean.action.point.PointOffsetAction;
import top.bogey.touch_tool.bean.action.point.TouchAction;
import top.bogey.touch_tool.bean.action.point.TouchPointAction;
import top.bogey.touch_tool.bean.action.string.FindOcrTextAction;
import top.bogey.touch_tool.bean.action.string.GetOcrTextAction;
import top.bogey.touch_tool.bean.action.string.IsOcrTextExistAction;
import top.bogey.touch_tool.bean.other.NodeInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathString;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleLineString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinNodePathTextString;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.save.model.ModelResult;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.ui.custom.float_view.NodeInfoFloatView;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.EAnchor;
import top.bogey.touch_tool.utils.GsonUtil;
import top.bogey.touch_tool.utils.ThemeUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;

public class PickerTargetDeviceTest {
    // 只验证内存任务和序列化结果，不写入用户任务库。
    private static final class Probe extends Task {
        transient String saved;
        @Override public void save() { saved = GsonUtil.gson.toJson(this, Task.class); }
    }

    private static Pin input(Action action, int title) {
        return action.getPins().stream().filter(pin -> !pin.isOut() && pin.getTitleId() == title).findFirst().orElseThrow();
    }

    // 从实际卡片针脚拉起选取窗。
    private static class Fixture {
        final Probe task = new Probe();
        final BlueprintUndoManager history = new BlueprintUndoManager();
        final CardLayoutView layout;
        final NormalActionCard card;

        Fixture(Action action) {
            this(action, ThemeUtil.wrap(MainApplication.getInstance().getService()));
        }

        Fixture(Action action, Context context) {
            task.addAction(action);
            action.setExpandType(Action.ExpandType.FULL);
            layout = new CardLayoutView(context, null);
            layout.setTask(task);
            layout.setUndoManager(history);
            card = new NormalActionCard(context, task, action);
            layout.addView(card);
            card.setNeedDraw(true);
            card.ensureWidgets();
        }

        View open(Pin pin, Class<?> type, boolean test) {
            assertTrue(card.getPinView(pin.getId()).findViewById(R.id.pickButton).performClick());
            View preview = FloatWindow.getView(type.getName());
            assertNotNull(preview);
            View button = preview.findViewById(R.id.switchButton);
            if (button == null) button = preview.findViewById(R.id.playButton);
            assertEquals(test ? View.VISIBLE : View.GONE, button.getVisibility());
            assertEquals(test, button.hasOnClickListeners());
            return preview;
        }
    }

    private static void ui(Runnable block) throws Exception {
        FutureTask<Void> task = new FutureTask<>(block, null);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(task);
        task.get();
    }

    // 统一选取窗图例的密度和主题。
    static Context dayContext(Context app) {
        Configuration config = new Configuration(app.getResources().getConfiguration());
        config.densityDpi = 320;
        config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_NO;
        return new ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_TouchTool_DayNight);
    }

    // 仅在显式要求真实悬浮窗时运行。
    private static void overlay() {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("visionOverlay")));
        var app = MainApplication.getInstance();
        awaitUi(() -> app.getService() != null && app.getService().isEnabled());
    }

    @Test public void colorDraftCancelSaveUndoAndRegion() throws Exception {
        overlay();
        ui(() -> {
            for (Action action : new Action[]{new ColorEqualAction(), new FindColorsAction(), new IsColorExistAction(), new TouchColorAction()}) {
                boolean touch = action instanceof TouchColorAction;
                Pin target = input(action, touch ? R.string.touch_color_action_template : R.string.find_colors_action_template);
                if (action instanceof ColorEqualAction) {
                    new Fixture(action).open(target, ColorPickerPreview.class, false).findViewById(R.id.backButton).performClick();
                    continue;
                }
                Pin level = input(action, touch ? R.string.touch_color_action_similarity : R.string.find_colors_action_similarity);
                level.getValue(PinInteger.class).setValue(72);
                Rect region = new Rect(10, 20, 200, 300);
                if (touch) input(action, R.string.touch_color_action_area).getValue(PinArea.class).setValue(region);
                var f = new Fixture(action);
                for (boolean save : new boolean[]{false, true}) {
                    View preview = f.open(target, ColorPickerPreview.class, true);
                    ((EditText) preview.findViewById(R.id.redEdit)).setText("203");
                    preview.findViewById(R.id.switchButton).performClick();
                    Slider slider = preview.findViewById(R.id.timeSlider);
                    assertEquals(72, (int) slider.getValue());
                    slider.setValue(93);
                    assertEquals(touch ? View.VISIBLE : View.GONE, preview.findViewById(R.id.regionBox).getVisibility());
                    if (touch) preview.findViewById(R.id.fullButton).performClick();
                    assertEquals(72, level.getValue(PinInteger.class).intValue());
                    preview.findViewById(save ? R.id.saveButton : R.id.backButton).performClick();
                    assertEquals(save ? 93 : 72, level.getValue(PinInteger.class).intValue());
                    assertEquals(save ? 203 : 0, Color.red(target.getValue(PinColor.class).getValue().getColor()));
                    assertEquals(save, f.history.canUndo());
                }
                if (touch) assertNull(input(action, R.string.touch_color_action_area).getValue(PinArea.class).getRegionOrNull());
                Task loaded = GsonUtil.gson.fromJson(f.task.saved, Task.class);
                assertEquals(93, loaded.getAction(action.getId()).getPinById(level.getId()).getValue(PinInteger.class).intValue());
                if (!(action instanceof IsColorExistAction)) assertTrue(target.getValue(PinColor.class).getValue().getMaxArea() > 0);
                assertTrue(f.layout.undo());
                assertFalse(f.history.canUndo());
                assertEquals(72, level.getValue(PinInteger.class).intValue());
                if (touch) assertEquals(region, input(action, R.string.touch_color_action_area).getValue(PinArea.class).getRegionOrNull());
                assertTrue(f.layout.redo());
                assertEquals(93, level.getValue(PinInteger.class).intValue());
            }
        });
    }

    @Test public void exactAndRegexAreIndependent() throws Exception {
        overlay();
        ui(() -> {
            for (Action action : new Action[]{new FindNodeAction(), new IsNodeExistAction()}) {
                boolean find = action instanceof FindNodeAction;
                Pin exact = input(action, find ? R.string.find_node_action_full_path : R.string.is_node_exist_action_full_path);
                exact.getValue(PinBoolean.class).setValue(false);
                var f = new Fixture(action);
                View preview = f.open(input(action, find ? R.string.find_node_action_path : R.string.is_node_exist_action_path),
                        NodePickerPreview.class, true);
                preview.findViewById(R.id.switchButton).performClick();
                MaterialSwitch check = preview.findViewById(R.id.exactSwitch);
                assertFalse(check.isChecked());
                check.setChecked(true);
                ((EditText) preview.findViewById(R.id.pathEdit)).setText("android.view.View[2]");
                preview.findViewById(R.id.saveButton).performClick();
                assertTrue(exact.getValue(PinBoolean.class).getValue());
                assertEquals("android.view.View[2]", input(action, find ? R.string.find_node_action_path
                        : R.string.is_node_exist_action_path).getValue(PinNodePathString.class).getValue());
                assertTrue(f.layout.undo());
                assertFalse(exact.getValue(PinBoolean.class).getValue());
            }
            var regex = new FindNodeAction();
            input(regex, R.string.find_node_action_type).getValue(PinSingleSelect.class).setIndex(3);
            String pattern = ".*TextView\\[\\d+\\]";
            Pin path = input(regex, R.string.find_node_action_regex_path);
            path.getValue(PinNodePathTextString.class).setValue(pattern);
            View preview = new Fixture(regex).open(path, NodePickerPreview.class, true);
            preview.findViewById(R.id.switchButton).performClick();
            assertEquals(View.GONE, preview.findViewById(R.id.exactSwitch).getVisibility());
            pattern = ".*FrameLayout.*\n.*TextView.*";
            ((EditText) preview.findViewById(R.id.pathEdit)).setText(pattern);
            preview.findViewById(R.id.saveButton).performClick();
            assertEquals(pattern, path.getValue(PinNodePathTextString.class).getValue());
        });
    }

    @Test public void directOcrLinkRequiredAtOpenAndSave() throws Exception {
        overlay();
        ui(() -> {
            for (Action target : new Action[]{new GetOcrTextAction(), new FindOcrTextAction(), new IsOcrTextExistAction()}) {
                Action action = target instanceof FindOcrTextAction ? new CropImageAction() : new GetImageAction();
                Pin area = input(action, R.string.pin_area);
                Pin output = action.getPins().stream().filter(pin -> pin.isOut() && pin.getTitleId() == R.string.pin_image).findFirst().orElseThrow();
                Pin source = input(target, R.string.pin_image);
                Pin level = input(target, target instanceof GetOcrTextAction ? R.string.get_ocr_text_action_similar :
                        target instanceof FindOcrTextAction ? R.string.find_ocr_text_action_similar : R.string.is_ocr_text_exist_action_similar);
                level.getValue(PinInteger.class).setValue(66);
                boolean search = !(target instanceof GetOcrTextAction);
                if (search) input(target, R.string.pin_string).getValue(PinSingleLineString.class).setValue("区域目标");
                var f = new Fixture(action);
                f.task.addAction(target);
                f.open(area, AreaPickerPreview.class, false).findViewById(R.id.backButton).performClick();
                output.mutualAddLink(f.task, source);
                target.setLocked(true);
                f.open(area, AreaPickerPreview.class, false).findViewById(R.id.backButton).performClick();
                target.setLocked(false);
                for (boolean keep : new boolean[]{false, true}) {
                    View preview = f.open(area, AreaPickerPreview.class, true);
                    ((EditText) preview.findViewById(R.id.leftEdit)).setText("51");
                    preview.findViewById(R.id.switchButton).performClick();
                    assertEquals(search ? View.VISIBLE : View.GONE, preview.findViewById(R.id.ocrQueryBox).getVisibility());
                    if (search) {
                        EditText edit = preview.findViewById(R.id.ocrQuery);
                        assertEquals("区域目标", edit.getText().toString());
                        edit.setText("改过的目标");
                    }
                    Slider slider = preview.findViewById(R.id.timeSlider);
                    assertEquals(66, (int) slider.getValue());
                    slider.setValue(78);
                    if (!keep) output.mutualRemoveLink(f.task, source);
                    preview.findViewById(R.id.saveButton).performClick();
                    assertEquals(keep ? 78 : 66, level.getValue(PinInteger.class).intValue());
                    if (search) assertEquals(keep ? "改过的目标" : "区域目标", input(target, R.string.pin_string).getValue().toString());
                    assertEquals(keep ? 51 : 0, area.getValue(PinArea.class).getValue().left);
                    if (!keep) output.mutualAddLink(f.task, source);
                }
                Task loaded = GsonUtil.gson.fromJson(f.task.saved, Task.class);
                Action restored = loaded.getAction(target.getId());
                assertEquals(78, restored.getPinById(level.getId()).getValue(PinInteger.class).intValue());
                assertTrue(restored.getPinById(source.getId()).isLinked());
                if (search) assertEquals("改过的目标", input(restored, R.string.pin_string).getValue().toString());
                assertEquals(51, loaded.getAction(action.getId()).getPinById(area.getId()).getValue(PinArea.class).getValue().left);
                assertTrue(f.layout.undo());
                assertFalse(f.history.canUndo());
                assertEquals(66, level.getValue(PinInteger.class).intValue());
                if (search) assertEquals("区域目标", input(target, R.string.pin_string).getValue().toString());
                assertEquals(0, area.getValue(PinArea.class).getValue().left);
                assertTrue(output.isLinked());
            }
        });
    }

    @Test public void replayOnlyOnTouchInputs() throws Exception {
        overlay();
        ui(() -> {
            for (Action action : new Action[]{new PointOffsetAction(), new TouchPointAction(), new GestureAction(), new TouchAction()}) {
                boolean point = action instanceof PointOffsetAction || action instanceof TouchPointAction;
                int title = point ? R.string.pin_point : action instanceof GestureAction ? R.string.gesture_action_path : R.string.pin_touch;
                new Fixture(action).open(input(action, title), point ? PointPickerPreview.class : TouchPickerPreview.class,
                        !(action instanceof PointOffsetAction)).findViewById(R.id.backButton).performClick();
            }
        });
    }

    // 仅截取合成色块，验证面积不符时不会退回第一个结果。测试不向其他应用发送手势。
    @Test public void matchScreenAndRejectWrongSize() throws Exception {
        overlay();
        System.loadLibrary("native");
        var app = MainApplication.getInstance();
        String tag = "picker-test-patch";
        ColorPickerPreview[] preview = new ColorPickerPreview[1];
        int rgb = Color.BLUE;
        try {
            ui(() -> {
                Context context = ThemeUtil.wrap(app.getService());
                var layer = new FrameLayout(context);
                layer.setBackgroundColor(Color.WHITE);
                var patch = new View(context);
                patch.setBackgroundColor(rgb);
                layer.addView(patch, new FrameLayout.LayoutParams(160, 160, Gravity.CENTER));
                assertTrue(FloatWindow.with(app.getService()).setLayout(layer).setTag(tag).setSpecial(true)
                        .setDragAble(false).setSize(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).show());
            });
            awaitUi(() -> FloatWindow.getView(tag).getWidth() > 0);
            // 等待测试层完成合成，避免读到上一帧。
            android.os.SystemClock.sleep(350);
            for (boolean valid : new boolean[]{true, false}) {
                ui(() -> {
                    var color = new PinColor.ColorInfo(rgb, 10000, valid ? 40000 : 10100);
                    preview[0] = ColorPickerPreview.forTarget(dayContext(app), color, 90, true, null, result -> fail());
                    preview[0].setFloatCallback(null);
                    preview[0].show();
                });
                awaitUi(preview[0]::isShown);
                ui(() -> preview[0].findViewById(R.id.switchButton).performClick());
                awaitUi(() -> preview[0].isShown() && !((TextView) preview[0].findViewById(R.id.status))
                        .getText().toString().equals(app.getString(R.string.picker_match_ready)));
                if (valid) {
                    awaitUi(() -> visibleFrame() != null);
                    moveAside(preview[0]);
                }
                ui(() -> {
                    ImageView image = preview[0].findViewById(R.id.matchedImage);
                    assertEquals(((TextView) preview[0].findViewById(R.id.status)).getText().toString(), valid, image.getDrawable() != null);
                    assertEquals(valid, visibleFrame() != null);
                    if (valid) {
                        var layer = (FrameLayout) FloatWindow.getView(tag);
                        Rect bounds = screenFrame();
                        int[] pos = new int[2];
                        layer.getChildAt(0).getLocationOnScreen(pos);
                        assertEquals(pos[0] + 80, bounds.centerX(), 5);
                        assertEquals(pos[1] + 80, bounds.centerY(), 5);
                        assertEquals(160, bounds.width(), 12);
                        saveScreenHit(layer, preview[0], "picker-color-screen");
                        preview[0].findViewById(R.id.collapseButton).performClick();
                        assertNotNull(visibleFrame());
                        preview[0].findViewById(R.id.restorePickerButton).performClick();
                        ((Slider) preview[0].findViewById(R.id.timeSlider)).setValue(95);
                        assertNull(visibleFrame());
                    }
                    preview[0].dismiss();
                    assertTrue(FloatWindow.getViews(PickerHitFrame.class).isEmpty());
                });
            }
        } finally {
            ui(() -> {
                FloatWindow.dismiss(ColorPickerPreview.class.getName());
                FloatWindow.dismiss(tag);
            });
        }
    }

    // 模拟录屏中连续拖动短面板，在松手前逐帧检查卡片缩放和窗口尺寸。
    @Test public void dragDoesNotShrinkPickers() throws Exception {
        overlay();
        var app = MainApplication.getInstance();
        for (int type = 0; type < 4; type++) {
            BasePicker<?>[] active = new BasePicker<?>[1];
            int index = type;
            try {
                ui(() -> {
                    Context ctx = ThemeUtil.wrap(app.getService());
                    active[0] = switch (index) {
                        case 0 -> NodePickerPreview.forTarget(ctx, "", false, true, (v, exact) -> fail());
                        case 1 -> ColorPickerPreview.forTarget(ctx, new PinColor.ColorInfo(Color.RED, 0, 500), 90, true, null, r -> fail());
                        case 2 -> ImagePickerPreview.forTemplate(ctx, null,
                                new FindImageAction().imageOptions(), r -> fail());
                        default -> AreaPickerPreview.forOcr(ctx, new Rect(100, 200, 300, 400),
                                new OcrTestOptions(70, "", "2026", false), r -> fail());
                    };
                    active[0].setFloatCallback(null);
                    active[0].show();
                });
                var picker = active[0];
                awaitUi(() -> picker.isShown() && picker.getWidth() > 0 && !picker.getRootView().isLayoutRequested());
                var params = (android.view.WindowManager.LayoutParams) picker.getRootView().getLayoutParams();
                // 窗口刚创建时系统坐标可能还停在上一帧，先等待实际位置与请求位置一致。
                awaitUi(() -> screenBounds(picker).left == params.x);
                Rect start = screenBounds(picker);
                Rect title = new Rect();
                View root = picker.getRootView();
                long down = android.os.SystemClock.uptimeMillis();
                ui(() -> {
                    assertTrue(picker.findViewById(R.id.title).getGlobalVisibleRect(title));
                    sendTouch(root, down, MotionEvent.ACTION_DOWN, title.centerX(), title.centerY());
                });
                for (int step = 1; step <= 6; step++) {
                    int offset = step * 22;
                    ui(() -> sendTouch(root, down + offset, MotionEvent.ACTION_MOVE, title.centerX() + offset, title.centerY() + offset));
                    android.os.SystemClock.sleep(40);
                    ui(() -> {
                        View card = ((PickerPanel) picker.getChildAt(0)).getChildAt(0);
                        assertEquals(1f, card.getScaleX(), 0f);
                        assertEquals(1f, card.getScaleY(), 0f);
                        assertEquals(start.width(), picker.getWidth());
                        assertEquals(start.height(), picker.getHeight());
                    });
                }
                ui(() -> {
                    sendTouch(root, down + 280, MotionEvent.ACTION_UP, title.centerX() + 132, title.centerY() + 132);
                    assertTrue(picker.tag + " start=" + start + " x=" + params.x, params.x > start.left);
                });
                awaitUi(() -> screenBounds(picker).left == params.x && screenBounds(picker).left > start.left);
            } finally {
                ui(() -> { if (active[0] != null) active[0].dismiss(); });
            }
        }
    }

    // 只在专用测试浮层上发送试点，检查三种识别的实际点击位置。
    @Test public void cycleVisualTargets() throws Exception {
        overlay();
        System.loadLibrary("native");
        for (String mode : List.of("color", "image", "ocr")) cycleVisualTargets(mode);
    }

    private static void cycleVisualTargets(String mode) throws Exception {
        var app = MainApplication.getInstance();
        String tag = "picker-two-" + mode;
        boolean ocr = mode.equals("ocr");
        int[] clicks = new int[2];
        BasePicker<?>[] active = new BasePicker<?>[1];
        try {
            ui(() -> {
                Context ctx = dayContext(app);
                FrameLayout layer = new FrameLayout(ctx);
                layer.setBackgroundColor(Color.WHITE);
                layer.setClickable(true);
                Bitmap icon = ImagePickerPreviewDeviceTest.icon();
                icon.setDensity(Bitmap.DENSITY_NONE);
                for (int i = 0; i < 2; i++) {
                    View patch;
                    if (ocr) {
                        TextView text = new TextView(ctx);
                        text.setText("TOUCH 2026");
                        text.setTextColor(Color.BLACK);
                        text.setGravity(Gravity.CENTER);
                        text.setTextSize(42);
                        patch = text;
                    } else if (mode.equals("image")) {
                        ImageView image = new ImageView(ctx);
                        image.setScaleType(ImageView.ScaleType.CENTER);
                        image.setImageBitmap(icon);
                        patch = image;
                    } else {
                        patch = new View(ctx);
                        patch.setBackgroundColor(Color.RED);
                    }
                    int index = i;
                    patch.setOnClickListener(v -> clicks[index]++);
                    patch.setTranslationY(i == 0 ? -215 : 215);
                    layer.addView(patch, new FrameLayout.LayoutParams(ocr ? 800 : 140, 160, Gravity.CENTER));
                }
                assertTrue(FloatWindow.with(app.getService()).setLayout(layer).setTag(tag).setSpecial(true)
                        .setDragAble(false).setSize(-1, -1).show());
                Rect bounds = DisplayUtil.getScreenArea(app);
                int x = bounds.centerX(), y = bounds.centerY();
                active[0] = switch (mode) {
                    case "ocr" -> AreaPickerPreview.forOcr(ctx, new Rect(x - 500, y - 410, x + 500, y + 410),
                            new OcrTestOptions(50, "", "2026", false), r -> fail());
                    case "image" -> ImagePickerPreview.forTemplate(ctx, icon, new FindImageAction().imageOptions(), r -> fail());
                    default -> ColorPickerPreview.forTarget(ctx, new PinColor.ColorInfo(Color.RED, 0, Integer.MAX_VALUE),
                            95, true, null, r -> fail());
                };
                active[0].setFloatCallback(null);
                active[0].show();
            });
            var picker = active[0];
            FrameLayout layer = (FrameLayout) FloatWindow.getView(tag);
            awaitUi(picker::isShown);
            View next = picker.findViewById(ocr ? R.id.ocrNextHit : R.id.nextHit);
            ui(() -> {
                picker.findViewById(R.id.switchButton).performClick();
                if (ocr) picker.findViewById(R.id.testButton).performClick();
            });
            try {
                awaitUi(() -> picker.isShown() && next.isShown() && visibleFrame() != null);
            } catch (AssertionError error) {
                TextView result = picker.findViewById(mode.equals("image") ? R.id.similarity : R.id.status);
                throw new AssertionError(mode + " " + result.getText(), error);
            }
            int[] selected = new int[1];
            ui(() -> {
                Rect first = screenFrame();
                assertFalse(screenFrame(true).isEmpty());
                next.performClick();
                Rect second = screenFrame();
                assertFalse(mode, Rect.intersects(first, second));
                assertTrue(mode, screenFrame(true).contains(first.centerX(), first.centerY()));
                selected[0] = second.centerY() > screenBounds(layer).centerY() ? 1 : 0;
                assertTrue(mode, screenBounds(layer.getChildAt(selected[0])).contains(second.centerX(), second.centerY()));
                picker.findViewById(ocr ? R.id.ocrTouchButton : R.id.touchButton).performClick();
            });
            awaitUi(() -> picker.isShown() && clicks[selected[0]] == 1);
            ui(() -> {
                assertEquals(mode, 0, clicks[1 - selected[0]]);
                if (!ocr) assertNotNull(((ImageView) picker.findViewById(R.id.matchedImage)).getDrawable());
                saveView(picker, "picker-multi-" + mode);
                layer.getChildAt(selected[0]).setVisibility(View.INVISIBLE);
            });
            android.os.SystemClock.sleep(600);
            ui(() -> picker.findViewById(ocr ? R.id.ocrTouchButton : R.id.touchButton).performClick());
            awaitUi(() -> picker.isShown() && ((TextView) picker.findViewById(mode.equals("image")
                    ? R.id.similarity : R.id.status)).getText().toString().contains("取消试点"));
            ui(() -> {
                assertEquals(mode, 0, clicks[1 - selected[0]]);
                assertEquals(mode, 1, clicks[selected[0]]);
            });
        } finally {
            ui(() -> {
                if (active[0] != null) active[0].dismiss();
                FloatWindow.dismiss(tag);
            });
        }
    }

    // 连续移动红色目标，覆盖红框自匹配、消失与重新出现，展开后必须停止检测。
    @Test public void liveColorTracksUntilRestore() throws Exception {
        overlay();
        System.loadLibrary("native");
        var app = MainApplication.getInstance();
        String tag = "picker-follow-color";
        ColorPickerPreview[] preview = new ColorPickerPreview[1];
        try {
            ui(() -> {
                Context ctx = dayContext(app);
                FrameLayout layer = new FrameLayout(ctx);
                layer.setBackgroundColor(Color.WHITE);
                View patch = new View(ctx);
                patch.setBackgroundColor(Color.RED);
                layer.addView(patch, new FrameLayout.LayoutParams(140, 140, Gravity.CENTER));
                assertTrue(FloatWindow.with(app.getService()).setLayout(layer).setTag(tag).setSpecial(true)
                        .setDragAble(false).setSize(-1, -1).show());
                preview[0] = ColorPickerPreview.forTarget(ctx, new PinColor.ColorInfo(Color.RED, 0, Integer.MAX_VALUE),
                        91, true, null, result -> fail());
                preview[0].setFloatCallback(null);
                preview[0].show();
            });
            var picker = preview[0];
            awaitUi(picker::isShown);
            moveAside(picker);
            ui(() -> picker.findViewById(R.id.switchButton).performClick());
            awaitUi(() -> picker.isShown() && visibleFrame() != null);
            ui(() -> tapButton(picker, R.id.collapseButton));
            awaitUi(() -> isButtonOnly(picker));
            var layer = (FrameLayout) FloatWindow.getView(tag);
            View patch = layer.getChildAt(0);
            ui(() -> patch.setTranslationX(-300));
            awaitUi(() -> follows(patch));
            ui(() -> saveScreenHit(layer, picker, "picker-follow-left"));
            ui(() -> patch.setTranslationX(300));
            awaitUi(() -> follows(patch));
            ui(() -> saveScreenHit(layer, picker, "picker-follow-right"));
            ui(() -> patch.setVisibility(View.INVISIBLE));
            awaitUi(() -> visibleFrame() == null);
            android.os.SystemClock.sleep(500);
            ui(() -> {
                assertNull(visibleFrame());
                patch.setVisibility(View.VISIBLE);
            });
            awaitUi(() -> follows(patch));
            ui(() -> FloatWindow.hide(picker.tag));
            awaitUi(() -> visibleFrame() == null);
            ui(() -> FloatWindow.show(picker.tag));
            awaitUi(() -> follows(patch));
            ui(() -> tapButton(picker, R.id.restorePickerButton));
            awaitUi(() -> picker.findViewById(R.id.testBox).isShown());
            ui(() -> patch.setVisibility(View.INVISIBLE));
            android.os.SystemClock.sleep(750);
            ui(() -> assertNotNull(visibleFrame()));
        } finally {
            ui(() -> {
                FloatWindow.dismiss(ColorPickerPreview.class.getName());
                FloatWindow.dismiss(tag);
            });
        }
        awaitUi(() -> FloatWindow.getViews(PickerHitFrame.class).isEmpty());
    }

    // 先等红框到达目标，再核对屏幕绘制的实际坐标。
    private static boolean follows(View target) {
        PickerHitFrame frame = (PickerHitFrame) visibleFrame();
        if (frame == null || frame.outline() == null) return false;
        Rect box = screenBounds(target);
        return Math.abs(frame.outline().centerX() - box.centerX()) < 8 && screenFrame().contains(box.centerX(), box.centerY());
    }

    // 系统可保留根容器或跳过无障碍无关的中间层。
    private static NodeInfo childByText(NodeInfo node, String label) {
        if (label.equals(node.text)) return node;
        for (NodeInfo child : node.getChildren()) {
            NodeInfo match = childByText(child, label);
            if (match != null) return match;
        }
        return null;
    }

    // 右边缘的长菜单上下都要能完整显示，末项滚动后可选。
    @Test public void edgeChoicesStayOnScreen() throws Exception {
        overlay();
        var app = MainApplication.getInstance();
        String tag = "picker-edge-menu";
        for (int mode : new int[]{Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES}) {
            try {
                Configuration config = new Configuration(app.getResources().getConfiguration());
                config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | mode;
                Context ctx = new ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_TouchTool_DayNight);
                String[] labels = ctx.getResources().getStringArray(R.array.picker_node_filter);
                int[] chosen = {-1};
                ui(() -> {
                    FrameLayout layer = new FrameLayout(ctx);
                    TextView anchor = new TextView(ctx);
                    anchor.setText(labels[0]);
                    layer.addView(anchor, new FrameLayout.LayoutParams(180, 120, Gravity.END | Gravity.CENTER_VERTICAL));
                    assertTrue(FloatWindow.with(app).setLayout(layer).setTag(tag).setSpecial(true)
                            .setDragAble(false).setSize(-1, -1).show());
                });
                FrameLayout layer = (FrameLayout) FloatWindow.getView(tag);
                awaitUi(() -> layer.getWidth() > 0);
                ui(() -> top.bogey.touch_tool.ui.custom.ChoiceMenu.show(layer.getChildAt(0),
                        java.util.Arrays.asList(labels), 0, i -> chosen[0] = i));
                android.widget.ListView[] menu = new android.widget.ListView[1];
                awaitUi(() -> {
                    for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                        View item = root.findViewById(R.id.choiceMenuItem);
                        if (item != null && item.getWidth() > 0) {
                            menu[0] = (android.widget.ListView) item.getParent();
                            return true;
                        }
                    }
                    return false;
                });
                int last = labels.length - 1;
                ui(() -> {
                    Rect box = screenBounds(menu[0].getRootView());
                    Rect safe = DisplayUtil.getSafeArea(app);
                    assertTrue(box + " / " + safe, safe.contains(box));
                    menu[0].setSelection(last);
                });
                awaitUi(() -> menu[0].getLastVisiblePosition() == last);
                // 等待弹窗入场动画结束再采集图例。
                if ("true".equals(InstrumentationRegistry.getArguments().getString("visionDocs")))
                    android.os.SystemClock.sleep(500);
                ui(() -> {
                    View row = menu[0].getChildAt(last - menu[0].getFirstVisiblePosition());
                    assertTrue(screenBounds(menu[0]).contains(screenBounds(row)));
                    if (mode == Configuration.UI_MODE_NIGHT_NO) saveEdgeMenu(layer.getChildAt(0), menu[0].getRootView());
                    menu[0].performItemClick(row, last, last);
                    assertEquals(last, chosen[0]);
                });
            } finally {
                ui(() -> FloatWindow.dismiss(tag));
            }
        }
    }

    // 在原位置绘制锚点和弹窗，避免重新测量改变正在滚动的列表。
    private static void saveEdgeMenu(View anchor, View popup) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("visionDocs"))) return;
        Rect box = screenBounds(popup);
        box.union(screenBounds(anchor));
        box.inset(-12, -12);
        Bitmap image = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(Color.WHITE);
        for (View view : new View[]{anchor, popup}) {
            Rect pos = screenBounds(view);
            canvas.save();
            canvas.translate(pos.left - box.left, pos.top - box.top);
            view.draw(canvas);
            canvas.restore();
        }
        ImageView screen = new ImageView(anchor.getContext());
        screen.setImageBitmap(image);
        saveView(screen, "picker-node-menu");
        image.recycle();
    }

    // 只试点独立应用浮层中的测试节点，验证目标切换与消失保护。
    @Test public void liveNodeFollowsVisibleTarget() throws Exception {
        overlay();
        var app = MainApplication.getInstance();
        org.junit.Assume.assumeTrue(android.provider.Settings.canDrawOverlays(app));
        int[] clicks = new int[2];
        String tag = "picker-live-node";
        String label = "TouchToolLiveTarget";
        NodePickerPreview[] preview = new NodePickerPreview[1];
        try {
            ui(() -> {
                Context ctx = ThemeUtil.wrap(app.getService());
                FrameLayout layer = new FrameLayout(ctx);
                layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                TextView patch = new TextView(ctx);
                patch.setId(R.id.restorePickerButton);
                patch.setText(label);
                patch.setOnClickListener(v -> clicks[0]++);
                patch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                layer.addView(patch, new FrameLayout.LayoutParams(300, 120, Gravity.CENTER));
                assertTrue(FloatWindow.with(app).setLayout(layer).setTag(tag).setSpecial(true)
                        .setDragAble(false).setSize(-1, -1).show());
            });
            FrameLayout layer = (FrameLayout) FloatWindow.getView(tag);
            awaitUi(layer::isShown);
            View patch = layer.getChildAt(0);
            NodeInfo target = null;
            for (int i = 0; i < 20 && target == null; i++) {
                android.os.SystemClock.sleep(100);
                for (var root : NodeInfo.getWindows()) {
                    if (!app.getPackageName().equals(String.valueOf(root.node.getPackageName()))) continue;
                    target = childByText(root, label);
                    if (target != null) break;
                }
            }
            assertNotNull(target);
            var pin = new PinNodePathString();
            pin.setValue(target);
            String path = pin.getValue();
            ui(() -> {
                preview[0] = NodePickerPreview.forTarget(dayContext(app), path, false, true, (v, exact) -> fail());
                preview[0].setFloatCallback(null);
                preview[0].show();
            });
            var picker = preview[0];
            awaitUi(picker::isShown);
            ui(() -> tapButton(picker, R.id.collapseButton));
            awaitUi(() -> isButtonOnly(picker) && follows(patch));
            ui(() -> patch.setTranslationX(-260));
            awaitUi(() -> follows(patch));
            ui(() -> patch.setVisibility(View.GONE));
            awaitUi(() -> visibleFrame() == null);
            ui(() -> patch.setVisibility(View.VISIBLE));
            awaitUi(() -> follows(patch));
            String regex = NodePickerPreview.regexPath(target);
            String both = regex.substring(0, regex.lastIndexOf('\n') + 1) + ".*TextView.*restorePickerButton.*";
            ui(() -> {
                picker.dismiss();
                layer.setBackgroundColor(Color.WHITE);
                ((TextView) patch).setText("第一个目标");
                TextView second = new TextView(layer.getContext());
                second.setId(R.id.restorePickerButton);
                second.setText("第二个目标");
                second.setOnClickListener(v -> clicks[1]++);
                second.setTranslationX(260);
                second.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                layer.addView(second, new FrameLayout.LayoutParams(300, 120, Gravity.CENTER));
            });
            awaitUi(() -> !picker.isAttachedToWindow());
            ui(() -> {
                preview[0] = NodePickerPreview.forTarget(dayContext(app), both, true, false, (v, exact) -> fail());
                preview[0].setFloatCallback(null);
                preview[0].show();
            });
            var multi = preview[0];
            awaitUi(multi::isShown);
            ui(() -> multi.findViewById(R.id.switchButton).performClick());
            awaitUi(() -> multi.isShown() && status(multi).contains("2 个") && visibleFrame() != null);
            ui(() -> {
                assertTrue(follows(patch));
                multi.findViewById(R.id.nextHit).performClick();
                assertTrue(((TextView) multi.findViewById(R.id.nodeSummary)).getText().toString().contains("第二个目标"));
                assertTrue(follows(layer.getChildAt(1)));
                Rect other = screenBounds(patch);
                assertTrue(screenFrame(true).contains(other.centerX(), other.centerY()));
                saveView(multi, "picker-node-multi");
                multi.findViewById(R.id.touchButton).performClick();
            });
            awaitUi(() -> multi.isShown() && clicks[1] == 1 && follows(layer.getChildAt(1)));
            ui(() -> {
                assertEquals(0, clicks[0]);
                multi.findViewById(R.id.nodeInfo).performClick();
            });
            String infoTag = NodeInfoFloatView.class.getName();
            awaitUi(() -> FloatWindow.getView(infoTag) != null && FloatWindow.getView(infoTag).isShown());
            View info = FloatWindow.getView(infoTag);
            awaitUi(() -> info.findViewById(R.id.recyclerView).getHeight() > 0);
            ui(() -> {
                assertTrue(DisplayUtil.getSafeArea(app).contains(screenBounds(info)));
                saveView(info, "picker-node-details");
                info.findViewById(R.id.allFields).performClick();
                info.findViewById(R.id.closeButton).performClick();
                layer.getChildAt(1).setVisibility(View.GONE);
            });
            android.os.SystemClock.sleep(300);
            ui(() -> multi.findViewById(R.id.touchButton).performClick());
            awaitUi(() -> status(multi).contains("消失"));
            ui(() -> {
                assertEquals(0, clicks[0]);
                assertEquals(1, clicks[1]);
                layer.getChildAt(1).setVisibility(View.VISIBLE);
                ((EditText) multi.findViewById(R.id.pathEdit)).setText(".*\n[");
            });
            awaitUi(() -> status(multi).contains("第 2 层正则") && visibleFrame() == null);
            var button = (com.google.android.material.button.MaterialButton) multi.findViewById(R.id.restorePickerButton);
            int error = button.getBackgroundTintList().getDefaultColor();
            ui(() -> ((EditText) multi.findViewById(R.id.pathEdit)).setText(".*\nNO_SUCH_NODE_XYZ"));
            awaitUi(() -> status(multi).contains("第 2 层未匹配"));
            int miss = button.getBackgroundTintList().getDefaultColor();
            assertNotEquals(error, miss);
            ui(() -> ((EditText) multi.findViewById(R.id.pathEdit)).setText(both));
            awaitUi(() -> status(multi).contains("2 个") && visibleFrame() != null);
            ui(() -> {
                multi.findViewById(R.id.nextHit).performClick();
                multi.findViewById(R.id.collapseButton).performClick();
            });
            awaitUi(() -> isButtonOnly(multi) && follows(layer.getChildAt(1)));
            moveAside(multi);
            ui(() -> saveScreenHit(layer, multi, "picker-node-highlight"));
            assertNotEquals(miss, button.getBackgroundTintList().getDefaultColor());
            ui(() -> patch.setVisibility(View.GONE));
            awaitUi(() -> status(multi).contains("1 个") && follows(layer.getChildAt(1)));
        } finally {
            ui(() -> {
                FloatWindow.dismiss(NodeInfoFloatView.class.getName());
                FloatWindow.dismiss(NodePickerPreview.class.getName());
                FloatWindow.dismiss(tag);
            });
        }
        awaitUi(() -> FloatWindow.getViews(PickerHitFrame.class).isEmpty());
    }

    // 仅查找主屏上的窗口根节点，既不点击也不把屏幕内容写入图例。
    @Test public void matchCurrentWindowByIdentityAndRegex() throws Exception {
        overlay();
        var app = MainApplication.getInstance();
        NodeInfo root = NodeInfo.getWindows().stream().filter(n -> n.area != null && !n.area.isEmpty()).findFirst().orElseThrow();
        var literal = new PinNodePathString();
        literal.setValue(root);
        for (boolean regex : new boolean[]{false, true}) {
            NodePickerPreview[] preview = new NodePickerPreview[1];
            String path = regex ? NodePickerPreview.regexPath(root) : literal.getValue();
            try {
                ui(() -> {
                    preview[0] = NodePickerPreview.forTarget(ThemeUtil.wrap(app.getService()), path, regex, true, (value, full) -> fail());
                    preview[0].setFloatCallback(null);
                    preview[0].show();
                });
                awaitUi(preview[0]::isShown);
                ui(() -> preview[0].findViewById(R.id.switchButton).performClick());
                awaitUi(() -> preview[0].isShown() && !((TextView) preview[0].findViewById(R.id.status))
                        .getText().toString().equals(app.getString(R.string.picker_match_ready)));
                awaitUi(() -> visibleFrame() != null);
                ui(() -> {
                    assertNotNull(((ImageView) preview[0].findViewById(R.id.matchedImage)).getDrawable());
                    Rect bounds = screenFrame();
                    assertTrue(bounds.toString(), bounds.contains(root.area.centerX(), root.area.centerY()));
                    preview[0].findViewById(R.id.collapseButton).performClick();
                    assertNotNull(visibleFrame());
                    preview[0].findViewById(R.id.restorePickerButton).performClick();
                    if (regex) preview[0].findViewById(R.id.switchButton).performClick();
                    else preview[0].findViewById(R.id.exactSwitch).performClick();
                    assertTrue(FloatWindow.getViews(PickerHitFrame.class).isEmpty());
                });
            } finally {
                ui(() -> FloatWindow.dismiss(NodePickerPreview.class.getName()));
            }
        }
    }

    // 从真实截图卡的选区打开下游 OCR 测试，验证模型、置信度和正则条件。
    @Test public void recognizeFixtureText() throws Exception {
        overlay();
        System.loadLibrary("native");
        var app = MainApplication.getInstance();
        String tag = "picker-ocr-fixture";
        AreaPickerPreview[] preview = new AreaPickerPreview[1];
        try {
            ui(() -> {
                Context ctx = ThemeUtil.wrap(app.getService());
                TextView layer = new TextView(ctx);
                layer.setText("TOUCH 2026");
                layer.setTextColor(Color.BLACK);
                layer.setBackgroundColor(Color.WHITE);
                layer.setGravity(Gravity.CENTER);
                layer.setTextSize(32);
                assertTrue(FloatWindow.with(app.getService()).setLayout(layer).setTag(tag).setSpecial(true)
                        .setDragAble(false).setSize(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).show());
            });
            awaitUi(() -> FloatWindow.getView(tag).getWidth() > 0);
            ui(() -> {
                View layer = FloatWindow.getView(tag);
                int[] pos = new int[2];
                layer.getLocationOnScreen(pos);
                int y = pos[1] + layer.getHeight() / 2;
                Rect rect = new Rect(pos[0], y - 190, pos[0] + layer.getWidth(), y + 190);
                var source = new GetImageAction();
                var target = new IsOcrTextExistAction();
                Pin area = input(source, R.string.pin_area);
                area.getValue(PinArea.class).setValue(rect);
                input(target, R.string.pin_string).getValue(PinSingleLineString.class).setValue("20\\d{2}");
                input(target, R.string.is_ocr_text_exist_action_similar).getValue(PinInteger.class).setValue(55);
                var f = new Fixture(source, dayContext(app));
                f.task.addAction(target);
                Pin output = source.getPins().stream().filter(p -> p.isOut() && p.getTitleId() == R.string.pin_image)
                        .findFirst().orElseThrow();
                output.mutualAddLink(f.task, input(target, R.string.pin_image));
                preview[0] = (AreaPickerPreview) f.open(area, AreaPickerPreview.class, true);
            });
            awaitUi(preview[0]::isShown);
            org.junit.Assume.assumeTrue(preview[0].findViewById(R.id.testButton).isEnabled());
            ui(() -> {
                preview[0].findViewById(R.id.switchButton).performClick();
                preview[0].findViewById(R.id.testButton).performClick();
            });
            awaitUi(() -> preview[0].isShown() && preview[0].findViewById(R.id.ocrPreview).getWidth() > 0
                    && visibleFrame() != null);
            moveAside(preview[0]);
            ui(() -> {
                assertTrue(status(preview[0]), hit(preview[0]).contains("2026"));
                assertEquals(55, (int) ((Slider) preview[0].findViewById(R.id.timeSlider)).getValue());
                View layer = FloatWindow.getView(tag);
                saveScreenHit(layer, preview[0], "ocr-screen-hit");
                saveView(preview[0], "ocr-query-area");
                ImageView thumbnail = preview[0].findViewById(R.id.ocrPreview);
                assertTrue(thumbnail.isShown());
                assertNull(thumbnail.getForeground());
                int[] pos = new int[2];
                layer.getLocationOnScreen(pos);
                Rect frame = screenFrame();
                assertTrue(frame.toString(), frame.contains(pos[0] + layer.getWidth() / 2, pos[1] + layer.getHeight() / 2));
                // 底图改变后，输入只匹配上一次读到的文字。
                ((TextView) FloatWindow.getView(tag)).setText("TOUCH 2030");
                ((EditText) preview[0].findViewById(R.id.ocrQuery)).setText("2030");
            });
            awaitUi(() -> status(preview[0]).startsWith(app.getString(R.string.ocr_query_miss))
                    && preview[0].findViewById(R.id.ocrRaw).getHeight() > 0);
            ui(() -> {
                assertTrue(raw(preview[0]).contains("2026"));
                assertNull(visibleFrame());
                tapOriginal(preview[0].findViewById(R.id.ocrRaw), 0);
                assertEquals(raw(preview[0]), ((EditText) preview[0].findViewById(R.id.ocrQuery)).getText().toString());
            });
            awaitUi(() -> hit(preview[0]).contains("2026"));
            // 屏幕原文已经换成 2030，收起后必须舍弃 2026 的旧框，不能反复匹配缓存。
            ui(() -> tapButton(preview[0], R.id.collapseButton));
            awaitUi(() -> isButtonOnly(preview[0]) && visibleFrame() == null);
            ui(() -> ((TextView) FloatWindow.getView(tag)).setText("TOUCH 2026"));
            awaitUi(() -> visibleFrame() != null);
            ui(() -> tapButton(preview[0], R.id.restorePickerButton));
            awaitUi(() -> hit(preview[0]).contains("2026"));
            ui(() -> {
                ImageView thumbnail = preview[0].findViewById(R.id.ocrPreview);
                assertNotNull(visibleFrame());
                preview[0].findViewById(R.id.switchButton).performClick();
                assertTrue(FloatWindow.getViews(PickerHitFrame.class).isEmpty());
                assertFalse(thumbnail.isShown());
                assertNull(thumbnail.getDrawable());
                assertNull(thumbnail.getForeground());
            });
        } finally {
            ui(() -> {
                FloatWindow.dismiss(AreaPickerPreview.class.getName());
                FloatWindow.dismiss(tag);
            });
        }
    }

    // 保存时写入待查文本和参数，取消不写入，已有图片连线不变。
    @Test public void ocrImageInputsSaveOnlyThisCard() throws Exception {
        overlay();
        ui(() -> {
            for (Action action : new Action[]{new GetOcrTextAction(), new FindOcrTextAction(), new IsOcrTextExistAction()}) {
                boolean get = action instanceof GetOcrTextAction;
                boolean find = action instanceof FindOcrTextAction;
                Pin image = input(action, R.string.pin_image);
                Pin confidence = input(action, get ? R.string.get_ocr_text_action_similar
                        : find ? R.string.find_ocr_text_action_similar : R.string.is_ocr_text_exist_action_similar);
                Pin model = input(action, get ? R.string.get_ocr_text_action_type
                        : find ? R.string.find_ocr_text_action_type : R.string.is_ocr_text_exist_action_type);
                confidence.getValue(PinInteger.class).setValue(67);
                if (!get) input(action, R.string.pin_string).getValue(PinSingleLineString.class).setValue("查找原文");
                var f = new Fixture(action);
                var upstream = new GetImageAction();
                f.task.addAction(upstream);
                Pin output = upstream.getPins().stream().filter(p -> p.isOut() && p.getTitleId() == R.string.pin_image)
                        .findFirst().orElseThrow();
                output.mutualAddLink(f.task, image);
                for (boolean save : new boolean[]{false, true}) {
                    View preview = f.open(image, ImagePickerPreview.class, true);
                    assertEquals(View.GONE, preview.findViewById(R.id.ocrBox).getVisibility());
                    preview.findViewById(R.id.switchButton).performClick();
                    assertEquals(View.VISIBLE, preview.findViewById(R.id.ocrBox).getVisibility());
                    assertEquals(View.VISIBLE, preview.findViewById(R.id.ocrLink).getVisibility());
                    assertEquals(get ? View.GONE : View.VISIBLE, preview.findViewById(R.id.ocrQueryBox).getVisibility());
                    if (!get) {
                        EditText edit = preview.findViewById(R.id.ocrQuery);
                        assertEquals("查找原文", edit.getText().toString());
                        edit.setText(" 新文本 ");
                    }
                    assertEquals(View.GONE, preview.findViewById(R.id.testBox).getVisibility());
                    assertEquals(View.GONE, preview.findViewById(R.id.parametersButton).getVisibility());
                    assertFalse(preview.findViewById(R.id.testButton).isEnabled());
                    Slider slider = preview.findViewById(R.id.timeSlider);
                    assertEquals(67, (int) slider.getValue());
                    slider.setValue(82);
                    TextView selector = preview.findViewById(R.id.ocrModel);
                    String name = selector.getText().toString();
                    preview.findViewById(R.id.switchButton).performClick();
                    assertEquals(67, confidence.getValue(PinInteger.class).intValue());
                    if (!get) assertEquals("查找原文", input(action, R.string.pin_string).getValue().toString());
                    preview.findViewById(save ? R.id.saveButton : R.id.backButton).performClick();
                    assertEquals(save ? 82 : 67, confidence.getValue(PinInteger.class).intValue());
                    if (save && selector.isEnabled()) assertEquals(name, model.getValue(PinSingleSelect.class).getValue());
                    if (!get) assertEquals(save ? " 新文本 " : "查找原文", input(action, R.string.pin_string).getValue().toString());
                    assertTrue(image.isLinked());
                    assertEquals(save, f.history.canUndo());
                }
                assertTrue(f.layout.undo());
                assertFalse(f.history.canUndo());
                assertEquals(67, confidence.getValue(PinInteger.class).intValue());
                if (!get) assertEquals("查找原文", input(action, R.string.pin_string).getValue().toString());
                assertTrue(image.isLinked());
                assertTrue(f.layout.redo());
                assertEquals(82, confidence.getValue(PinInteger.class).intValue());
                if (!get) assertEquals(" 新文本 ", input(action, R.string.pin_string).getValue().toString());
            }
        });
    }

    // 从空图片进入测试后实际框选固定文字。换掉屏幕内容后再次试读，验证始终以本地图片为准。
    @Test public void pickOcrImageAndSaveTogether() throws Exception {
        checkPickedImage(false);
    }

    // 真实框选局部图，保存后再打开，文字框仍要落在原选区内。
    @Test public void pickedOcrHitKeepsScreenOrigin() throws Exception {
        checkPickedImage(true);
    }

    private static void checkPickedImage(boolean search) throws Exception {
        overlay();
        System.loadLibrary("native");
        var app = MainApplication.getInstance();
        String tag = "ocr-image-source";
        Action action = search ? new FindOcrTextAction() : new GetOcrTextAction();
        if (search) input(action, R.string.pin_string).getValue(PinSingleLineString.class).setValue("2026");
        int threshold = search ? R.string.find_ocr_text_action_similar : R.string.get_ocr_text_action_similar;
        int type = search ? R.string.find_ocr_text_action_type : R.string.get_ocr_text_action_type;
        RectF selected = new RectF();
        Rect mark = new Rect();
        Pin image = input(action, R.string.pin_image);
        Pin confidence = input(action, threshold);
        Pin model = input(action, type);
        Fixture[] fixture = new Fixture[1];
        try {
            ui(() -> {
                Context ctx = ThemeUtil.wrap(app.getService());
                TextView layer = new TextView(ctx);
                layer.setText("TOUCH 2026");
                layer.setTextColor(Color.BLACK);
                layer.setBackgroundColor(Color.WHITE);
                layer.setGravity(Gravity.CENTER);
                layer.setTextSize(28);
                assertTrue(FloatWindow.with(app.getService()).setLayout(layer).setTag(tag).setSpecial(true)
                        .setDragAble(false).setSize(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).show());
                fixture[0] = new Fixture(action, dayContext(app));
                fixture[0].open(image, ImagePickerPreview.class, true);
            });
            var window = (ImagePickerPreview) FloatWindow.getView(ImagePickerPreview.class.getName());
            awaitUi(window::isShown);
            org.junit.Assume.assumeTrue(window.findViewById(R.id.ocrModel).isEnabled());
            ui(() -> {
                window.findViewById(R.id.switchButton).performClick();
                assertFalse(window.findViewById(R.id.testButton).isEnabled());
                ((Slider) window.findViewById(R.id.timeSlider)).setValue(55);
                window.findViewById(R.id.pickerButton).performClick();
            });
            var picker = (ImagePicker) FloatWindow.getView(ImagePicker.class.getName());
            awaitUi(() -> picker.isShown() && picker.screenInfo != null && picker.screenInfo.getScreenShot() != null);
            ui(() -> {
                TextView layer = (TextView) FloatWindow.getView(tag);
                int[] pos = new int[2], origin = new int[2];
                layer.getLocationOnScreen(pos);
                picker.getLocationOnScreen(origin);
                int x = pos[0] - origin[0] + layer.getWidth() / 2, y = pos[1] - origin[1] + layer.getHeight() / 2;
                int half = Math.min(layer.getWidth() / 2 - 8, 580);
                for (int event : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP}) {
                    long now = android.os.SystemClock.uptimeMillis();
                    int sign = event == MotionEvent.ACTION_DOWN ? -1 : 1;
                    MotionEvent touch = MotionEvent.obtain(now, now, event, x + sign * half, y + sign * 160, 0);
                    picker.onTouchEvent(touch);
                    touch.recycle();
                }
                var size = DisplayUtil.getScreenSize(app);
                selected.set(PickerHitFrame.region(new Rect(origin[0] + x - half, origin[1] + y - 160,
                        origin[0] + x + half, origin[1] + y + 160), size.getWidth(), size.getHeight()));
                layer.setText("OTHER");
                picker.findViewById(R.id.saveButton).performClick();
                assertNull(image.getValue(PinImage.class).getImage());
            });
            awaitUi(() -> window.isShown() && window.findViewById(R.id.testButton).isEnabled());
            ui(() -> {
                TextView status = window.findViewById(R.id.status);
                assertTrue(status.getText().toString(), (search ? hit(window) : status.getText().toString()).contains("2026"));
                ((Slider) window.findViewById(R.id.timeSlider)).setValue(72);
                assertEquals(app.getString(R.string.picker_match_ready), status.getText().toString());
                window.findViewById(R.id.testButton).performClick();
            });
            awaitUi(() -> window.findViewById(R.id.testButton).isEnabled() && (!search || visibleFrame() != null));
            ui(() -> {
                String text = ((TextView) window.findViewById(R.id.status)).getText().toString();
                assertTrue(text, (search ? hit(window) : text).contains("2026"));
                if (search) {
                    mark.set(screenFrame());
                    assertTrue(mark.toString(), mark.height() > 20 && mark.height() < 320);
                } else {
                    assertNull(visibleFrame());
                    saveView(window, "picker-image-ocr");
                }
                String name = ((TextView) window.findViewById(R.id.ocrModel)).getText().toString();
                assertEquals(60, confidence.getValue(PinInteger.class).intValue());
                window.findViewById(R.id.saveButton).performClick();
                Fixture f = fixture[0];
                assertEquals(72, confidence.getValue(PinInteger.class).intValue());
                assertEquals(name, model.getValue(PinSingleSelect.class).getValue());
                assertEquals(320, image.getValue(PinImage.class).getImage().getHeight());
                Task loaded = GsonUtil.gson.fromJson(f.task.saved, Task.class);
                Action restored = loaded.getAction(action.getId());
                assertEquals(320, input(restored, R.string.pin_image).getValue(PinImage.class).getImage().getHeight());
                assertEquals(search ? selected : null, input(restored, R.string.pin_image).getValue(PinImage.class).getCaptureRegion());
                assertTrue(FloatWindow.getViews(PickerHitFrame.class).isEmpty());
                assertEquals(name, input(restored, type).getValue(PinSingleSelect.class).getValue());
                assertEquals(72, input(restored, threshold).getValue(PinInteger.class).intValue());
                assertTrue(f.layout.undo());
                assertFalse(f.history.canUndo());
                assertNull(image.getValue(PinImage.class).getImage());
                assertNull(image.getValue(PinImage.class).getCaptureRegion());
                assertEquals(60, confidence.getValue(PinInteger.class).intValue());
                assertTrue(f.layout.redo());
                assertEquals(320, image.getValue(PinImage.class).getImage().getHeight());
                assertEquals(72, confidence.getValue(PinInteger.class).intValue());
                assertEquals(search ? selected : null, image.getValue(PinImage.class).getCaptureRegion());
            });
            if (search) {
                awaitUi(() -> !window.isAttachedToWindow());
                ui(() -> fixture[0].open(image, ImagePickerPreview.class, true));
                View reopened = FloatWindow.getView(ImagePickerPreview.class.getName());
                awaitUi(reopened::isShown);
                ui(() -> reopened.findViewById(R.id.switchButton).performClick());
                awaitUi(() -> visibleFrame() != null);
                ui(() -> {
                    assertEquals(mark, screenFrame());
                    reopened.findViewById(R.id.backButton).performClick();
                    assertTrue(FloatWindow.getViews(PickerHitFrame.class).isEmpty());
                });
            }
        } finally {
            ui(() -> {
                FloatWindow.dismiss(ImagePicker.class.getName());
                FloatWindow.dismiss(ImagePickerPreview.class.getName());
                FloatWindow.dismiss(tag);
            });
        }
    }

    // 使用确定的识别结果，覆盖置信度边界、正则、跨条误命中和空目标。
    @Test public void ocrQueryUsesFirstEligibleItem() {
        var rows = List.of(new ModelResult("TOUCH 2024", 0.49f),
                new ModelResult("TOUCH 2026", 0.75f), new ModelResult("TOUCH 2027", 0.98f));
        var result = OcrTestPanel.Recognized.filter(rows, 75);
        assertEquals("TOUCH 2026\nTOUCH 2027", result.text());
        assertEquals(2, result.rows().size());
        assertSame(rows.get(1), result.findAll("touch 20\\d{2}").get(0));
        assertTrue(result.findAll("2026\\s+TOUCH").isEmpty());
        assertTrue(result.findAll("2024").isEmpty());
        assertTrue(result.findAll("").isEmpty());
        assertTrue(result.findAll(null).isEmpty());
        assertTrue(OcrTestPanel.Recognized.filter(rows, 100).rows().isEmpty());
    }

    // 上游未执行时保留本地文本，连线输入为空不能视为未匹配。
    @Test public void linkedOcrQueryDoesNotExecuteOrReplaceUpstream() throws Exception {
        overlay();
        ui(() -> {
            var action = new IsOcrTextExistAction();
            var f = new Fixture(action);
            var other = new GetOcrTextAction();
            f.task.addAction(other);
            Pin target = input(action, R.string.pin_string);
            Pin output = other.getPins().stream().filter(p -> p.isOut()
                    && p.getTitleId() == R.string.get_ocr_text_action_text).findFirst().orElseThrow();
            output.mutualAddLink(f.task, target);
            for (String value : new String[]{"", "2026"}) {
                target.getValue(PinSingleLineString.class).setValue(value);
                View view = f.open(input(action, R.string.pin_image), ImagePickerPreview.class, true);
                view.findViewById(R.id.switchButton).performClick();
                EditText edit = view.findViewById(R.id.ocrQuery);
                TextInputLayout box = view.findViewById(R.id.ocrQueryBox);
                assertEquals(value, edit.getText().toString());
                assertEquals(view.getContext().getString(R.string.ocr_query_local), box.getHelperText());
                edit.setText("仅本地");
                view.findViewById(R.id.saveButton).performClick();
                assertEquals("仅本地", target.getValue().toString());
                assertTrue(output.isLinked());
                assertTrue(target.isLinked());
            }
        });
    }

    // 真机点击悬浮窗输入框，通过输入连接提交文本，完成输入不等于保存卡片。
    @Test public void ocrQueryKeyboardEditsOnlyDraft() throws Exception {
        overlay();
        var action = new FindOcrTextAction();
        Pin text = input(action, R.string.pin_string);
        try {
            ui(() -> new Fixture(action).open(input(action, R.string.pin_image), ImagePickerPreview.class, true));
            View preview = FloatWindow.getView(ImagePickerPreview.class.getName());
            awaitUi(preview::isShown);
            ui(() -> preview.findViewById(R.id.switchButton).performClick());
            EditText edit = preview.findViewById(R.id.ocrQuery);
            awaitUi(() -> edit.isShown() && edit.getWidth() > 0);
            ui(() -> {
                long now = android.os.SystemClock.uptimeMillis();
                for (int event : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                    MotionEvent tap = MotionEvent.obtain(now, now, event, edit.getWidth() / 2f, edit.getHeight() / 2f, 0);
                    edit.dispatchTouchEvent(tap);
                    tap.recycle();
                }
            });
            awaitUi(() -> edit.hasWindowFocus() && edit.isFocused()
                    && edit.getContext().getSystemService(InputMethodManager.class).isActive(edit));
            ui(() -> {
                var info = new EditorInfo();
                var connection = edit.onCreateInputConnection(info);
                assertNotNull(connection);
                assertEquals(EditorInfo.IME_ACTION_DONE, info.imeOptions & EditorInfo.IME_MASK_ACTION);
                assertTrue(connection.commitText("查找2026", 1));
                assertTrue(connection.performEditorAction(EditorInfo.IME_ACTION_DONE));
            });
            awaitUi(() -> !edit.hasWindowFocus());
            ui(() -> {
                assertEquals("查找2026", edit.getText().toString());
                assertEquals("", text.getValue().toString());
                preview.findViewById(R.id.saveButton).performClick();
                assertEquals("查找2026", text.getValue().toString());
            });
        } finally {
            ui(() -> FloatWindow.dismiss(ImagePickerPreview.class.getName()));
        }
    }

    // 从实际预览读取匹配结果。
    private static String status(View preview) {
        return ((TextView) preview.findViewById(R.id.status)).getText().toString();
    }

    // 只读取当前可见的命中，避免隐藏的上轮结果干扰判断。
    private static String hit(View preview) {
        TextView hit = preview.findViewById(R.id.ocrHit);
        return hit.isShown() ? hit.getText().toString() : "";
    }

    private static String raw(View preview) {
        return ((TextView) preview.findViewById(R.id.ocrRaw)).getText().toString();
    }

    // 只读取已挂载的屏幕标记，不使用预览图来推断实际位置。
    static View visibleFrame() {
        return FloatWindow.getViews(PickerHitFrame.class).stream()
                .filter(v -> v.isShown() && v.getWidth() > 0 && v.getHeight() > 0).findFirst().orElse(null);
    }

    // 把预览放到屏幕左上角，露出测试层的中心目标。
    static void moveAside(BasePicker<?> preview) throws Exception {
        ui(() -> FloatWindow.setLocation(preview.tag, EAnchor.TOP_LEFT, EAnchor.TOP_LEFT, new Point(60, 90)));
        awaitUi(() -> {
            int[] pos = new int[2];
            preview.getLocationOnScreen(pos);
            return pos[1] < 400;
        });
    }

    // 文档只画测试底图和两个真实窗口，按屏幕坐标合成，避免截入用户界面。
    static void saveScreenHit(View layer, View picker, String name) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("visionDocs"))) return;
        var size = DisplayUtil.getScreenSize(layer.getContext());
        int bottom = Math.min(size.getHeight(), screenFrame().bottom + 160);
        Bitmap image = Bitmap.createBitmap(size.getWidth() / 2, bottom / 2, Bitmap.Config.ARGB_8888);
        image.setDensity(picker.getResources().getDisplayMetrics().densityDpi);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(Color.WHITE);
        canvas.scale(.5f, .5f);
        for (View view : new View[]{layer, picker, visibleFrame()}) {
            canvas.setDensity(view.getResources().getDisplayMetrics().densityDpi);
            int[] pos = new int[2];
            view.getLocationOnScreen(pos);
            canvas.save();
            canvas.translate(pos[0], pos[1]);
            view.draw(canvas);
            canvas.restore();
        }
        image.setDensity(picker.getResources().getDisplayMetrics().densityDpi);
        ImageView screen = new ImageView(picker.getContext());
        screen.setImageBitmap(image);
        saveView(screen, name);
        image.recycle();
    }

    // 核对实际红色像素包围盒，按半分辨率取样减少测试内存。
    static Rect screenFrame() {
        return screenFrame(false);
    }

    private static Rect screenFrame(boolean blue) {
        View frame = visibleFrame();
        assertNotNull(frame);
        var params = (android.view.WindowManager.LayoutParams) frame.getRootView().getLayoutParams();
        assertTrue((params.flags & android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0);
        assertTrue((params.flags & android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
        int[] pos = new int[2];
        frame.getLocationOnScreen(pos);
        int w = frame.getWidth() / 2, h = frame.getHeight() / 2;
        Bitmap rendered = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(rendered);
        canvas.scale(.5f, .5f);
        frame.draw(canvas);
        int[] pixels = new int[w * h];
        rendered.getPixels(pixels, 0, w, 0, 0, w, h);
        rendered.recycle();
        Rect bounds = new Rect();
        for (int i = 0; i < pixels.length; i++) {
            int color = pixels[i];
            if (Color.alpha(color) < 150) continue;
            if (blue ? Color.blue(color) < 210 || Color.red(color) > 80
                    : Color.red(color) < 210 || Color.green(color) > 80 || Color.blue(color) > 80) continue;
            int x = pos[0] + i % w * 2, y = pos[1] + i / w * 2;
            bounds.union(x, y, x + 2, y + 2);
        }
        return bounds;
    }

    // 局部截图、整屏旧图、横屏缩放和越界结果都按实际屏幕坐标计算。
    @Test public void ocrFrameMapsSourceToScreen() {
        RectF region = PickerHitFrame.region(new Rect(100, 50, 500, 250), 800, 400);
        RectF hit = new RectF(20, 10, 100, 60);
        assertEquals(new RectF(240, 120, 400, 220), PickerHitFrame.map(hit, 400, 200, region, 1600, 800));
        assertEquals(new RectF(40, 40, 200, 240), PickerHitFrame.map(hit, 400, 200, null, 800, 800));
        hit.set(-10, -5, 100, 60);
        assertEquals(new RectF(100, 50, 200, 110), PickerHitFrame.map(hit, 400, 200, region, 800, 400));
        assertEquals(-10, hit.left, 0);
        assertNull(PickerHitFrame.map(new RectF(450, 0, 500, 10), 400, 200, region, 800, 400));
        assertNull(PickerHitFrame.map(null, 400, 200, region, 800, 400));
        assertNull(PickerHitFrame.map(hit, 0, 200, region, 800, 400));
    }

    // 测试图只含固定文字。真机从两张卡的图片输入分别验证命中、未命中和改参数后清空旧结果。
    @Test public void ocrQueryOnSelectedImage() throws Exception {
        overlay();
        System.loadLibrary("native");
        var app = MainApplication.getInstance();
        Bitmap image = Bitmap.createBitmap(800, 210, Bitmap.Config.ARGB_8888);
        image.eraseColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(92);
        paint.setTextAlign(Paint.Align.CENTER);
        new Canvas(image).drawText("TOUCH 2026", 400, 138, paint);
        // 原生识别会锁定再释放像素，直接比对图像内容及序列化数据。
        Bitmap unchanged = image.copy(Bitmap.Config.ARGB_8888, false);
        PinImage expected = new PinImage();
        expected.setImage(unchanged);
        String encoded = expected.getValue();
        for (Action action : new Action[]{new FindOcrTextAction(), new IsOcrTextExistAction()}) {
            boolean find = action instanceof FindOcrTextAction;
            String query = find ? "2026" : "2030";
            Pin target = input(action, R.string.pin_string);
            target.getValue(PinSingleLineString.class).setValue(query);
            Pin source = input(action, R.string.pin_image);
            RectF region = new RectF(.1f, .05f, .7f, .35f);
            source.getValue(PinImage.class).setImage(image, region);
            try {
                Fixture[] fixture = new Fixture[1];
                ui(() -> {
                    fixture[0] = new Fixture(action, dayContext(app));
                    fixture[0].open(source, ImagePickerPreview.class, true);
                });
                View preview = FloatWindow.getView(ImagePickerPreview.class.getName());
                awaitUi(preview::isShown);
                org.junit.Assume.assumeTrue(preview.findViewById(R.id.ocrModel).isEnabled());
                ui(() -> preview.findViewById(R.id.switchButton).performClick());
                awaitUi(() -> preview.findViewById(R.id.testButton).isEnabled() && (!find || visibleFrame() != null));
                ui(() -> {
                    assertEquals(status(preview), find, hit(preview).contains("2026"));
                    assertTrue(raw(preview).contains("2026"));
                    if (!find) assertEquals(app.getString(R.string.ocr_query_miss), status(preview));
                    saveView(preview, find ? "ocr-query-hit" : "ocr-query-miss");
                    assertNull(preview.findViewById(R.id.current).getForeground());
                    assertEquals(find, visibleFrame() != null);
                    if (find) {
                        var size = DisplayUtil.getScreenSize(preview.getContext());
                        Rect frame = screenFrame();
                        assertTrue(frame.toString(), frame.contains((int) (.4f * size.getWidth()), (int) (.2f * size.getHeight())));
                    }
                });
                EditText edit = preview.findViewById(R.id.ocrQuery);
                ui(() -> {
                    assertTrue(((ImagePickerPreview) preview).editable);
                    edit.setText("不匹配");
                    edit.setText("20\\d{2}");
                });
                awaitUi(() -> hit(preview).contains("2026") && visibleFrame() != null);
                ui(() -> {
                    assertFalse(screenFrame().isEmpty());
                    FloatWindow.hide(ImagePickerPreview.class.getName());
                    assertNull(visibleFrame());
                    FloatWindow.show(ImagePickerPreview.class.getName());
                    assertNotNull(visibleFrame());
                    edit.setText("2031");
                    assertNull(visibleFrame());
                });
                awaitUi(() -> status(preview).startsWith(app.getString(R.string.ocr_query_miss)));
                ui(() -> edit.setText(""));
                awaitUi(() -> status(preview).startsWith(app.getString(R.string.ocr_query_skipped)));
                ui(() -> {
                    assertTrue(raw(preview).contains("2026"));
                    assertNull(visibleFrame());
                    edit.setText("2026");
                    ((Slider) preview.findViewById(R.id.timeSlider)).setValue(73);
                    edit.setText("2031");
                    assertEquals(app.getString(R.string.picker_match_ready), status(preview));
                    preview.findViewById(R.id.testButton).performClick();
                    // 识别尚未返回时改条件，以最后一次输入为准。
                    edit.setText("20\\d{2}");
                });
                awaitUi(() -> hit(preview).contains("2026"));
                ui(() -> {
                    assertEquals(query, target.getValue().toString());
                    String saved = find ? "20\\d{2}" : "";
                    edit.setText(saved);
                    preview.findViewById(R.id.saveButton).performClick();
                    assertEquals(saved, target.getValue().toString());
                    assertSame(image, source.getValue(PinImage.class).getImage());
                    assertTrue(FloatWindow.getViews(PickerHitFrame.class).isEmpty());
                    assertTrue("屏幕标记不能改动原图像素", unchanged.sameAs(image));
                    Fixture f = fixture[0];
                    Task loaded = GsonUtil.gson.fromJson(f.task.saved, Task.class);
                    assertEquals(saved, input(loaded.getAction(action.getId()), R.string.pin_string).getValue().toString());
                    Pin restored = input(loaded.getAction(action.getId()), R.string.pin_image);
                    assertEquals(region, restored.getValue(PinImage.class).getCaptureRegion());
                    assertTrue("任务保存的图片不应带框", encoded.equals(restored.getValue(PinImage.class).getValue()));
                    assertTrue(f.layout.undo());
                    assertFalse(f.history.canUndo());
                    assertEquals(query, target.getValue().toString());
                    assertTrue(f.layout.redo());
                    assertEquals(saved, target.getValue().toString());
                });
            } finally {
                ui(() -> FloatWindow.dismiss(ImagePickerPreview.class.getName()));
            }
        }
    }

    // 从悬浮窗根部派发点击，按实际换行、内边距和滚动位置找可见文字。
    private static void tapOriginal(TextView text, int line) {
        int[] location = new int[2], origin = new int[2];
        View root = text.getRootView();
        root.getLocationOnScreen(origin);
        text.getLocationOnScreen(location);
        var layout = text.getLayout();
        float x = location[0] - origin[0] + text.getTotalPaddingLeft()
                + (layout.getLineLeft(line) + layout.getLineRight(line)) / 2;
        float y = location[1] - origin[1] + text.getTotalPaddingTop() - text.getScrollY()
                + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f;
        long start = android.os.SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(start, start + action * 40L, action, x, y, 0);
            root.dispatchTouchEvent(event);
            event.recycle();
        }
    }

    // 文字换行后点击续行也应取完整条目，保留空格和正则字符。
    @Test public void tapWrappedOcrTextSelectsWholeResult() throws Exception {
        ui(() -> {
            String value = "  测试很长的原文 20\\d{2}  ";
            TextView view = new TextView(dayContext(MainApplication.getInstance()));
            String[] picked = new String[1];
            view.setMovementMethod(new OcrRowMovement());
            view.setText(OcrRowMovement.links(List.of(new ModelResult(value, 1f),
                    new ModelResult("第三条", 1f)), item -> picked[0] = item));
            view.measure(View.MeasureSpec.makeMeasureSpec(180, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
            assertTrue(view.getLayout().getLineEnd(0) < value.length());
            tapOriginal(view, 1);
            assertEquals(value, picked[0]);
            Spannable buffer = (Spannable) view.getText();
            var spans = buffer.getSpans(0, buffer.length(), ClickableSpan.class);
            assertEquals(2, spans.length);
            spans[1].onClick(view);
            assertEquals("第三条", picked[0]);
        });
    }

    // 用纵向长图在真实悬浮窗中命中末行，核对原文折叠、独立滚动、改词和重新试读。
    @Test public void ocrLongResultsKeepFirstHitInView() throws Exception {
        overlay();
        System.loadLibrary("native");
        var app = MainApplication.getInstance();
        Bitmap image = Bitmap.createBitmap(680, 1600, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(66);
        paint.setTextAlign(Paint.Align.CENTER);
        String[] labels = {"首页", "通知", "日历", "设置", "文件管理", "备忘录", "相册", "音乐", "时钟",
                "计算器", "应用商店", "天气", "地图", "联系人", "王者荣耀"};
        for (int i = 0; i < labels.length; i++) canvas.drawText(labels[i], 340, 88 + 103 * i, paint);
        var action = new FindOcrTextAction();
        Pin target = input(action, R.string.pin_string);
        Fixture[] fixture = new Fixture[1];
        try {
            ui(() -> {
                target.getValue(PinSingleLineString.class).setValue("王者");
                input(action, R.string.find_ocr_text_action_similar).getValue(PinInteger.class).setValue(77);
                Pin source = input(action, R.string.pin_image);
                source.getValue(PinImage.class).setImage(image);
                fixture[0] = new Fixture(action, dayContext(app));
                fixture[0].open(source, ImagePickerPreview.class, true);
            });
            View preview = FloatWindow.getView(ImagePickerPreview.class.getName());
            awaitUi(preview::isShown);
            org.junit.Assume.assumeTrue(preview.findViewById(R.id.ocrModel).isEnabled());
            ui(() -> preview.findViewById(R.id.switchButton).performClick());
            EditText edit = preview.findViewById(R.id.ocrQuery);
            TextView original = preview.findViewById(R.id.ocrRaw);
            View details = preview.findViewById(R.id.ocrDetails);
            awaitUi(() -> preview.findViewById(R.id.testButton).isEnabled() && details.getHeight() > 0 && visibleFrame() != null);
            ui(() -> {
                assertTrue(raw(preview), raw(preview).split("\n").length > 8);
                assertTrue(raw(preview), hit(preview).contains("王者荣耀"));
                assertFalse(status(preview).contains("首页"));
                assertTrue(details.isShown());
                assertFalse(original.isShown());
                saveView(preview, "ocr-query-compact");
                var size = DisplayUtil.getScreenSize(preview.getContext());
                Rect last = screenFrame();
                assertEquals(size.getWidth() / 2f, last.exactCenterX(), size.getWidth() * .04f);
                assertTrue(last.toString(), last.top > size.getHeight() * .85);
                details.performClick();
            });
            awaitUi(() -> original.isShown() && original.canScrollVertically(1));
            ui(() -> {
                assertTrue(original.getHeight() <= original.getLineHeight() * 7 + original.getPaddingTop()
                        + original.getPaddingBottom());
                saveView(preview, "ocr-query-expanded");
                tapOriginal(original, 2);
                assertEquals("日历", edit.getText().toString());
                assertEquals("王者", target.getValue().toString());
            });
            awaitUi(() -> hit(preview).contains("日历"));
            int[] scroll = new int[1];
            String[] picked = new String[1];
            ui(() -> {
                assertTrue(original.isShown());
                saveView(preview, "ocr-query-picked");
                Rect third = screenFrame();
                assertFalse(third.isEmpty());
                assertTrue(third.toString(), third.bottom < DisplayUtil.getScreenSize(app).getHeight() * .25);
                // 触摸从窗口父容器分发，确保滑动原文不会被悬浮窗拖动拦截。
                int[] point = new int[2];
                int[] rootPoint = new int[2];
                View root = preview.getRootView();
                root.getLocationOnScreen(rootPoint);
                original.getLocationOnScreen(point);
                float x = point[0] - rootPoint[0] + original.getWidth() / 2f;
                long start = android.os.SystemClock.uptimeMillis();
                for (int i = 0; i <= 5; i++) {
                    int gesture = i == 0 ? MotionEvent.ACTION_DOWN : i == 5 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
                    float y = point[1] - rootPoint[1] + original.getHeight() * (0.9f - i * 0.16f);
                    MotionEvent event = MotionEvent.obtain(start, start + 30L * i, gesture, x, y, 0);
                    root.dispatchTouchEvent(event);
                    event.recycle();
                }
                assertTrue("原文区未滚动", original.getScrollY() > 0);
                assertEquals("日历", edit.getText().toString());
                scroll[0] = original.getScrollY();
                int line = original.getLayout().getLineForVertical(scroll[0]) + 2;
                picked[0] = raw(preview).split("\n")[line];
                tapOriginal(original, line);
                assertEquals(picked[0], edit.getText().toString());
            });
            awaitUi(() -> hit(preview).contains(picked[0]));
            ui(() -> {
                assertEquals(scroll[0], original.getScrollY());
                edit.setText("未出现的文字");
            });
            awaitUi(() -> status(preview).equals(app.getString(R.string.ocr_query_miss)));
            ui(() -> {
                assertTrue(hit(preview).isEmpty());
                assertTrue(original.isShown() && original.getScrollY() > 0);
                tapOriginal(original, original.getLayout().getLineForVertical(original.getScrollY()) + 2);
                assertEquals(picked[0], edit.getText().toString());
                details.performClick();
                assertFalse(original.isShown());
                ((Slider) preview.findViewById(R.id.timeSlider)).setValue(80);
                assertFalse(details.isShown());
                assertNull(visibleFrame());
                assertEquals("", raw(preview));
                assertEquals("王者", target.getValue().toString());
                preview.findViewById(R.id.saveButton).performClick();
                assertEquals(picked[0], target.getValue().toString());
                assertTrue(fixture[0].layout.undo());
                assertEquals("王者", target.getValue().toString());
            });
        } finally {
            ui(() -> FloatWindow.dismiss(ImagePickerPreview.class.getName()));
        }
    }

    // 数字输入框在挂窗后才完成光标及提示动画，待布局稳定再采集这两张图。
    @Test public void attachedInputFields() throws Exception {
        overlay();
        var app = MainApplication.getInstance();
        BasePicker<?>[] preview = new BasePicker<?>[1];
        for (boolean color : new boolean[]{true, false}) {
            try {
                ui(() -> {
                    Context ctx = dayContext(app);
                    preview[0] = color ? new ColorPickerPreview(ctx, null, new PinColor.ColorInfo(Color.rgb(255, 130, 172), 0, 30000))
                            : new PointPickerPreview(ctx, null, new android.graphics.Point(120, 360), false);
                    preview[0].setFloatCallback(null);
                    preview[0].show();
                });
                awaitUi(() -> preview[0].isShown() && preview[0].getWidth() > 0);
                android.os.SystemClock.sleep(300);
                ui(() -> {
                    EditText input = preview[0].findViewById(color ? R.id.redEdit : R.id.xEdit);
                    assertEquals(color ? "255" : "120", input.getText().toString());
                    assertTrue(input.getLayout().getLineWidth(0) > 0);
                    saveView(preview[0], color ? "color-picker-preview" : "picker-point-plain");
                });
            } finally {
                ui(() -> preview[0].dismiss());
            }
        }
    }

    // 复现全图返回与切到 OCR 后内容增宽增高的场景，用真实窗口检查四边和触摸坐标。
    @Test public void fullImageAndRestoreStayOnScreen() throws Exception {
        overlay();
        System.loadLibrary("native");
        var app = MainApplication.getInstance();
        String tag = "picker-full-fixture";
        ImagePickerPreview[] window = new ImagePickerPreview[1];
        try {
            ui(() -> {
                Context ctx = ThemeUtil.wrap(app.getService());
                TextView layer = new TextView(ctx);
                layer.setBackgroundColor(Color.WHITE);
                layer.setTextColor(Color.BLACK);
                layer.setTextSize(24);
                layer.setGravity(Gravity.CENTER);
                layer.setText("TOUCH 2026");
                assertTrue(FloatWindow.with(app.getService()).setLayout(layer).setTag(tag).setSpecial(true)
                        .setDragAble(false).setSize(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).show());
                window[0] = ImagePickerPreview.forOcr(ctx, null, null, new OcrTestOptions(50, "", "2026", false),
                        false, result -> fail());
                window[0].show();
            });
            var preview = window[0];
            awaitUi(preview::isShown);
            Rect safe = DisplayUtil.getSafeArea(app);
            String orientation = InstrumentationRegistry.getArguments().getString("testOrientation");
            if (orientation != null) assertEquals(safe.toString(), "land".equals(orientation), safe.width() > safe.height());
            ui(() -> FloatWindow.setLocation(preview.tag, EAnchor.TOP_LEFT, EAnchor.TOP_LEFT, new Point(safe.right, safe.bottom)));
            awaitUi(() -> screenBounds(preview).right >= safe.right - 4);
            ui(() -> preview.findViewById(R.id.pickerButton).performClick());
            var picker = (ImagePicker) FloatWindow.getView(ImagePicker.class.getName());
            awaitUi(() -> picker.isShown() && picker.screenInfo != null && picker.screenInfo.getScreenShot() != null);
            ui(() -> {
                picker.findViewById(R.id.fullButton).performClick();
                picker.findViewById(R.id.saveButton).performClick();
            });
            awaitUi(() -> !picker.isAttachedToWindow() && preview.isShown() && !preview.getRootView().isLayoutRequested()
                    && safe.contains(screenBounds(preview)));
            ui(() -> {
                ImageView image = preview.findViewById(R.id.current);
                assertTrue(image.getDrawable().getIntrinsicWidth() > 0);
                assertTrue(preview.getWidth() <= DisplayUtil.dp2px(preview.getContext(), 265));
                checkWindow(preview, safe);
                tapButton(preview, R.id.switchButton);
            });
            awaitUi(() -> preview.findViewById(R.id.ocrBox).isShown());
            awaitUi(() -> !preview.findViewById(R.id.ocrModel).isEnabled() || preview.findViewById(R.id.testButton).isEnabled());
            awaitUi(() -> safe.contains(screenBounds(preview)));
            int initial = preview.getWidth();
            String text = hit(preview);
            if (!text.isEmpty()) awaitUi(() -> visibleFrame() != null);
            ui(() -> {
                checkWindow(preview, safe);
                tapButton(preview, R.id.collapseButton);
            });
            awaitUi(() -> isButtonOnly(preview));
            ui(() -> {
                assertFalse(preview.findViewById(R.id.ocrBox).isShown());
                if (!text.isEmpty()) assertNotNull(visibleFrame());
                // 拖动小按钮，松手不能展开。随后贴到右下角验证展开时的自动回收。
                Rect before = screenBounds(preview);
                View root = preview.getRootView();
                float x = preview.getWidth() / 2f, y = preview.getHeight() / 2f;
                long now = android.os.SystemClock.uptimeMillis();
                sendTouch(root, now, MotionEvent.ACTION_DOWN, x, y);
                sendTouch(root, now + 24, MotionEvent.ACTION_MOVE, x - 35, y);
                sendTouch(root, now + 48, MotionEvent.ACTION_MOVE, x - 95, y);
                sendTouch(root, now + 64, MotionEvent.ACTION_UP, x - 95, y);
                assertTrue(((android.view.WindowManager.LayoutParams) root.getLayoutParams()).x < before.left);
            });
            if (!text.isEmpty()) {
                TextView layer = (TextView) FloatWindow.getView(tag);
                ui(() -> layer.setPadding(0, 480, 0, 0));
                awaitUi(() -> visibleFrame() != null && ((PickerHitFrame) visibleFrame()).outline().centerY()
                        > screenBounds(layer).centerY() + 150);
                ui(() -> layer.setText(""));
                awaitUi(() -> visibleFrame() == null);
                ui(() -> layer.setText("TOUCH 2026"));
                awaitUi(() -> visibleFrame() != null);
            }
            ui(() -> FloatWindow.setLocation(preview.tag, EAnchor.TOP_LEFT, EAnchor.TOP_LEFT, new Point(safe.right, safe.bottom)));
            awaitUi(() -> isButtonOnly(preview) && screenBounds(preview).bottom >= safe.bottom - 4);
            ui(() -> tapButton(preview, R.id.restorePickerButton));
            awaitUi(() -> preview.getWidth() == initial && preview.findViewById(R.id.ocrBox).isShown()
                    && safe.contains(screenBounds(preview)));
            ui(() -> {
                checkWindow(preview, safe);
                assertEquals(text, hit(preview));
                assertEquals("2026", ((EditText) preview.findViewById(R.id.ocrQuery)).getText().toString());
                tapButton(preview, R.id.backButton);
            });
            awaitUi(() -> !preview.isAttachedToWindow() && visibleFrame() == null);
        } finally {
            ui(() -> {
                FloatWindow.dismiss(ImagePicker.class.getName());
                FloatWindow.dismiss(ImagePickerPreview.class.getName());
                FloatWindow.dismiss(tag);
            });
        }
    }

    private static Rect screenBounds(View view) {
        int[] pos = new int[2];
        view.getLocationOnScreen(pos);
        return new Rect(pos[0], pos[1], pos[0] + view.getWidth(), pos[1] + view.getHeight());
    }

    // 验证系统窗口同步缩小，原来的操作区域不能留下透明触摸层。
    static boolean isButtonOnly(View picker) {
        int side = Math.round(DisplayUtil.dp2px(picker.getContext(), 48));
        return picker.findViewById(R.id.restorePickerButton).isShown()
                && !picker.findViewById(R.id.footer).isShown()
                && picker.getRootView().getWidth() == side && picker.getRootView().getHeight() == side;
    }

    // 标题、切换、收起及保存按钮均在窗口内，长内容允许在中间滚动。
    private static void checkWindow(View view, Rect safe) {
        Rect bounds = screenBounds(view);
        var params = (android.view.WindowManager.LayoutParams) view.getRootView().getLayoutParams();
        assertTrue(safe + " " + bounds + " wm " + params.x + "," + params.y, safe.contains(bounds));
        for (int id : new int[]{R.id.title, R.id.switchButton, R.id.collapseButton, R.id.saveButton}) {
            View child = view.findViewById(id);
            Rect visible = new Rect();
            assertTrue(child.getGlobalVisibleRect(visible));
            assertTrue(visible.toString(), visible.width() > 0 && visible.height() > 0);
        }
        assertEquals(1, ((TextView) view.findViewById(R.id.title)).getLineCount());
    }

    // 从窗口根节点分发真实触摸坐标，检查收起前后的点击范围。
    static void tapButton(View picker, int id) {
        Rect bounds = new Rect();
        assertTrue(picker.findViewById(id).getGlobalVisibleRect(bounds));
        long down = android.os.SystemClock.uptimeMillis();
        sendTouch(picker.getRootView(), down, MotionEvent.ACTION_DOWN, bounds.centerX(), bounds.centerY());
        sendTouch(picker.getRootView(), down + 25, MotionEvent.ACTION_UP, bounds.centerX(), bounds.centerY());
    }

    private static void sendTouch(View root, long time, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(time, time, action, x, y, 0);
        root.dispatchTouchEvent(event);
        event.recycle();
    }

    // 深浅主题、横竖屏都检查限高和底栏，纯识别直接显示原文。
    private static void checkOcrResultsLayout(Context context, boolean landscape) {
        List<ModelResult> rows = new java.util.ArrayList<>();
        for (int i = 1; i <= 36; i++) rows.add(new ModelResult("识别文字 " + i, 0.85f));
        rows.get(35).getArea().set(110, 260, 540, 308);
        var result = OcrTestPanel.Recognized.filter(rows, 77);
        Bitmap image = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888);
        image.eraseColor(Color.WHITE);
        for (String query : new String[]{"文字 36", null}) {
            ImagePickerPreview preview = new ImagePickerPreview(context, null, image);
            ViewGroup box = preview.findViewById(R.id.ocrBox);
            box.setVisibility(View.VISIBLE);
            var panel = new OcrTestPanel((PickerPanel) preview.getChildAt(0), box,
                    new OcrTestOptions(77, "", query, false), () -> fail());
            var b = panel.binding;
            panel.accept(new OcrTestPanel.Readout(result, query, result.findAll(query), 640, 320), null);
            if (query != null) {
                assertEquals(View.GONE, b.ocrRaw.getVisibility());
                assertEquals(View.VISIBLE, b.ocrDetails.getVisibility());
                assertEquals(context.getString(R.string.ocr_show_text, 36), b.ocrDetails.getText().toString());
                assertTrue(b.ocrHit.getText().toString().contains(query));
                b.ocrDetails.performClick();
            } else {
                assertEquals(View.GONE, b.ocrDetails.getVisibility());
                assertEquals(View.GONE, b.ocrQueryBox.getVisibility());
            }
            int maxHeight = landscape ? 640 : 1600;
            preview.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
            preview.layout(0, 0, preview.getMeasuredWidth(), preview.getMeasuredHeight());
            assertEquals(View.VISIBLE, b.ocrRaw.getVisibility());
            assertNull(preview.findViewById(R.id.current).getForeground());
            assertTrue(b.ocrRaw.canScrollVertically(1));
            Spanned text = (Spanned) b.ocrRaw.getText();
            assertEquals(query == null ? 0 : 36, text.getSpans(0, text.length(), ClickableSpan.class).length);
            assertEquals(query == null ? View.GONE : View.VISIBLE, b.ocrPickHint.getVisibility());
            assertTrue(box.getHeight() > 0);
            assertTrue(preview.findViewById(R.id.footer).getBottom() <= maxHeight);
            if (landscape) assertTrue(box.canScrollVertically(1));
            if (query != null) {
                assertTrue(b.ocrDetails.getWidth() <= box.getWidth());
                assertTrue(b.ocrHit.getLineCount() > 0);
                assertEquals(0, b.ocrHit.getLayout().getEllipsisCount(0));
            }
        }
    }

    // 使用真实布局生成不含私人数据的图例，同时检查横竖屏和深浅主题。
    @Test public void ordinaryAndTestLayouts() throws Exception {
        ui(() -> {
            var app = MainApplication.getInstance();
            for (int night : new int[]{Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES}) {
                for (int orientation : new int[]{Configuration.ORIENTATION_PORTRAIT, Configuration.ORIENTATION_LANDSCAPE}) {
                    Configuration config = new Configuration(app.getResources().getConfiguration());
                    config.densityDpi = 320;
                    config.orientation = orientation;
                    config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
                    Context ctx = new ContextThemeWrapper(app.createConfigurationContext(config), R.style.Theme_TouchTool_DayNight);
                    checkOcrResultsLayout(ctx, orientation == Configuration.ORIENTATION_LANDSCAPE);
                    var color = new PinColor.ColorInfo(Color.rgb(255, 130, 172), 0, 30000);
                    var plain = new ColorPickerPreview(ctx, null, color);
                    var gesture = new PinTouchPath(java.util.List.of(new PinTouchPath.PathPart(0, 50, 320),
                            new PinTouchPath.PathPart(80, 140, 265), new PinTouchPath.PathPart(80, 180, 170),
                            new PinTouchPath.PathPart(80, 240, 100), new PinTouchPath.PathPart(80, 340, 70)));
                    View[] views = {plain, new NodePickerPreview(ctx, null, null), new AreaPickerPreview(ctx, null, new Rect()),
                            new TouchPickerPreview(ctx, null, gesture, false),
                            new PointPickerPreview(ctx, null, new android.graphics.Point(120, 360), false),
                            ColorPickerPreview.forTarget(ctx, color, 92, true, new PinArea(new Rect(10, 20, 300, 400)), r -> fail()),
                            NodePickerPreview.forTarget(ctx, "", false, true, (path, exact) -> fail()),
                            AreaPickerPreview.forOcr(ctx, new Rect(50, 50, 300, 300), new OcrTestOptions(75, ""), r -> fail()),
                            ImagePickerPreview.forOcr(ctx, null, null, new OcrTestOptions(60, "", "待查文字", true), true, r -> fail())};
                    String[] names = {null, null, null, "picker-gesture-plain", null,
                            "picker-color-test", "picker-node-test", "picker-ocr-test", null};
                    for (int i = 0; i < views.length; i++) {
                        View v = views[i];
                        View entry = v.findViewById(R.id.switchButton);
                        if (entry == null) entry = v.findViewById(R.id.playButton);
                        assertEquals(i < 5 ? View.GONE : View.VISIBLE, entry.getVisibility());
                        assertEquals(i >= 5, entry.hasOnClickListeners());
                        View collapse = v.findViewById(R.id.collapseButton);
                        if (collapse != null) assertEquals(i >= 5 ? View.VISIBLE : View.GONE, collapse.getVisibility());
                        // 拖动会以窗口当前尺寸重新测量，短面板的内容不应随之缩小。
                        if (i >= 5) {
                            int limit = View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.AT_MOST);
                            v.measure(limit, limit);
                            int width = v.getMeasuredWidth(), height = v.getMeasuredHeight();
                            v.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST));
                            assertEquals(width, v.getMeasuredWidth());
                            assertEquals(height, v.getMeasuredHeight());
                            assertEquals(1f, ((PickerPanel) ((BasePicker<?>) v).getChildAt(0)).getChildAt(0).getScaleX(), 0f);
                            entry.performClick();
                        }
                        int spec = View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.AT_MOST);
                        if (v instanceof ImagePickerPreview) {
                            ((TextView) v.findViewById(R.id.status)).setText("第一行\n第二行\n第三行\n第四行\n第五行\n第六行\n第七行\n第八行");
                            v.measure(spec, spec);
                        } else {
                            v.measure(spec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                        }
                        v.layout(0, 0, v.getMeasuredWidth(), v.getMeasuredHeight());
                        assertTrue(v.findViewById(R.id.saveButton).getWidth() > 0);
                        assertTrue(v.getHeight() <= 720);
                        if (v instanceof ImagePickerPreview) {
                            assertEquals(8, ((TextView) v.findViewById(R.id.status)).getLineCount());
                            assertTrue(v.findViewById(R.id.ocrBox).canScrollVertically(1));
                            assertTrue(v.findViewById(R.id.footer).getBottom() <= v.getHeight());
                        }
                        if (names[i] != null && night == Configuration.UI_MODE_NIGHT_NO && orientation == Configuration.ORIENTATION_PORTRAIT) {
                            saveView(v, names[i]);
                        }
                        if (i >= 5) {
                            v.measure(spec, spec);
                            int base = v.getMeasuredWidth();
                            collapse.performClick();
                            v.measure(spec, spec);
                            v.layout(0, 0, v.getMeasuredWidth(), v.getMeasuredHeight());
                            assertEquals(96, v.getWidth());
                            assertEquals(96, v.getHeight());
                            v.findViewById(R.id.restorePickerButton).performClick();
                            v.measure(spec, spec);
                            assertEquals(base, v.getMeasuredWidth(), 1);
                        }
                    }
                }
            }
        });
    }
}
