package top.bogey.touch_tool.ui.blueprint.picker;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.ui.blueprint.card.CreateListActionCard;
import top.bogey.touch_tool.ui.blueprint.card.NormalActionCard;
import top.bogey.touch_tool.utils.ThemeUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.image.FindImageAction;
import top.bogey.touch_tool.bean.action.image.FindImageBatchAction;
import top.bogey.touch_tool.bean.action.image.FindImagesAction;
import top.bogey.touch_tool.bean.action.image.ImageMatchPins;
import top.bogey.touch_tool.bean.action.image.IsImageExistAction;
import top.bogey.touch_tool.bean.action.image.ResizeImageAction;
import top.bogey.touch_tool.bean.action.image.TouchImageAction;
import top.bogey.touch_tool.bean.action.list.MakeListAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.ui.blueprint.CardLayoutView;
import top.bogey.touch_tool.ui.blueprint.undo.BlueprintUndoManager;
import top.bogey.touch_tool.ui.blueprint.undo.PinValuesCommand;
import top.bogey.touch_tool.utils.GsonUtil;

public class ImagePreviewSaveDeviceTest {
    // 使用临时任务，只回读序列化结果，不污染设备任务库。
    private static final class Probe extends Task {
        transient String saved;
        @Override public void save() { saved = GsonUtil.gson.toJson(this, Task.class); }
    }

    private static ImageMatchPins options(Action action) {
        return ((ImageMatchPins.Owner) action).imageOptions();
    }

    private static Pin pin(Action action, int title) {
        return action.getPins().stream().filter(p -> p.getTitleId() == title).findFirst().orElseThrow();
    }

    private static Pin template(Action action) {
        return action.getPins().stream().filter(options(action)::isTemplate).findFirst().orElseThrow();
    }

    private static Pin field(ImageMatchPins.Preview draft, int title) {
        return draft.visibleOptions().stream().filter(p -> p.getTitleId() == title).findFirst().orElseThrow();
    }

    private static Context context(int night, int orientation) {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Configuration c = new Configuration(app.getResources().getConfiguration());
        c.uiMode = (c.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
        c.orientation = orientation;
        return new ContextThemeWrapper(app.createConfigurationContext(c), R.style.Theme_TouchTool_DayNight);
    }

    private static void choose(View panel, int title, int index) {
        ViewGroup row = panel.findViewWithTag(title);
        row.getChildAt(index + 1).performClick();
    }

    // 真实参数面板、保存回调和画布撤销管理器联合验证。
    @Test public void saveUndoReload() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = context(Configuration.UI_MODE_NIGHT_NO, Configuration.ORIENTATION_PORTRAIT);
            for (Action action : new Action[]{new FindImageAction(), new FindImagesAction(),
                    new TouchImageAction(), new IsImageExistAction()}) {
                Probe task = new Probe();
                task.addAction(action);
                CardLayoutView layout = new CardLayoutView(context, null);
                BlueprintUndoManager history = new BlueprintUndoManager();
                layout.setTask(task);
                layout.setUndoManager(history);
                Bitmap image = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
                image.eraseColor(Color.RED);
                ImageMatchPins source = options(action);
                Rect area = new Rect(16, 40, 160, 300);
                ImagePickerPreview picker = ImagePickerPreview.forTemplate(context, image, source,
                        layout::applyPinValues);
                assertEquals(View.VISIBLE, picker.findViewById(R.id.switchButton).getVisibility());
                picker.findViewById(R.id.switchButton).performClick();
                picker.selectMode(ImageMatchPins.Mode.CUSTOM, "高级组合");
                picker.updateArea(area);
                picker.findViewById(R.id.parametersButton).performClick();
                ((EditText) picker.findViewById(R.id.thresholdInput)).setText("93");
                choose(picker, R.string.vision_strategy, 1);
                choose(picker, R.string.vision_speed, 2);
                choose(picker, R.string.vision_algorithm, 2);
                choose(picker, R.string.vision_sensitivity, 2);
                picker.findViewById(R.id.applyButton).performClick();
                picker.findViewById(R.id.parametersButton).performClick();
                ((EditText) picker.findViewById(R.id.thresholdInput)).setText("55");
                picker.findViewById(R.id.cancelButton).performClick();
                assertEquals(ImageMatchPins.Mode.SMART, source.selected());
                assertFalse(history.canUndo());
                picker.findViewById(R.id.saveButton).performClick();
                assertEquals(ImageMatchPins.Mode.CUSTOM, source.selected());
                assertSame(image, template(action).getValue(PinImage.class).getImage());
                Task reopened = GsonUtil.gson.fromJson(task.saved, Task.class);
                Action restored = reopened.getAction(action.getId());
                var loaded = options(restored);
                var actual = loaded.resolve(new TaskRunnable(reopened, null), loaded.selected());
                assertEquals(93, actual.similarity());
                assertEquals(4, actual.downsample());
                assertEquals(2, actual.algorithm());
                assertEquals(2, actual.sensitivity());
                assertEquals(area, actual.area());
                assertNotNull(template(restored).getValue(PinImage.class).getImage());
                assertTrue(layout.undo());
                assertFalse(history.canUndo());
                assertNull(template(action).getValue(PinImage.class).getImage());
                assertEquals(ImageMatchPins.Mode.SMART, source.selected());
                assertNull(source.resolve(null, source.selected()).area());
                assertTrue(layout.redo());
                assertEquals(area, source.resolve(null, source.selected()).area());
                assertEquals(93, source.resolve(null, source.selected()).similarity());
                ImagePickerPreview full = ImagePickerPreview.forTemplate(context, image, source,
                        layout::applyPinValues);
                full.findViewById(R.id.switchButton).performClick();
                full.findViewById(R.id.scopeFullButton).performClick();
                full.findViewById(R.id.saveButton).performClick();
                assertNull(source.resolve(null, source.selected()).area());
                assertTrue(layout.undo());
                assertEquals(area, source.resolve(null, source.selected()).area());
            }
        });
    }

    // 逐方式保存并实际重载，核对隐藏的层数、复核和多选候选项。
    @Test public void optionsAndLinks() {
        for (ImageMatchPins.Mode mode : ImageMatchPins.Mode.values()) {
            if (mode == ImageMatchPins.Mode.LEGACY) continue;
            Probe task = new Probe();
            FindImageAction action = new FindImageAction();
            task.addAction(action);
            ImageMatchPins source = options(action);
            pin(action, R.string.vision_levels).getValue(PinInteger.class).setValue(3);
            var draft = new ImageMatchPins.Preview(source);
            draft.select(mode);
            draft.setThreshold(91);
            switch (mode) {
                case SMART -> field(draft, R.string.vision_preference).getValue(PinSingleSelect.class).setIndex(1);
                case FAST -> field(draft, R.string.vision_review).getValue(PinBoolean.class).setValue(false);
                case PYRAMID -> field(draft, R.string.vision_levels).getValue(PinInteger.class).setValue(2);
                case EDGE -> field(draft, R.string.vision_color_check).getValue(PinBoolean.class).setValue(true);
                case MULTI, CUSTOM -> field(draft, R.string.vision_scales).getValue(PinMultiSelect.class).add(new PinInteger(120));
            }
            Pin region = pin(action, R.string.vision_area);
            region.getLinks().put("source", "output");
            var command = new PinValuesCommand(task, source.previewValues(draft, null, new Rect(2,3,40,50)));
            command.redo();
            assertEquals("output", region.getLinks().get("source"));
            assertEquals(new Rect(2,3,40,50), region.getValue(PinArea.class).getRegionOrNull());
            assertEquals(mode == ImageMatchPins.Mode.PYRAMID ? 2 : 3, pin(action, R.string.vision_levels).getValue(PinInteger.class).intValue());
            Action restored = GsonUtil.gson.fromJson(GsonUtil.gson.toJsonTree(action), Action.class);
            ImageMatchPins copy = options(restored);
            assertEquals(mode, copy.selected());
            var actual = copy.resolve(null, copy.selected());
            var expected = draft.resolve();
            assertEquals(91, actual.similarity());
            assertEquals(expected.review(), actual.review());
            assertEquals(expected.smart(), actual.smart());
            assertEquals(expected.levels(), actual.levels());
            assertArrayEquals(expected.scales(), actual.scales(), 0);
            assertFalse(pin(restored, R.string.vision_scales).getValue(PinMultiSelect.class).getSelectObjects().isEmpty());
            command.undo();
            assertEquals("output", region.getLinks().get("source"));
            assertNull(region.getValue(PinArea.class).getRegionOrNull());
        }
    }

    // 通过真实连线确定列表类型，按添加针脚模板增加第二张图片。
    private static MakeListAction imageList(Task task, FindImageBatchAction batch) {
        MakeListAction list = new MakeListAction();
        task.addAction(list);
        task.addAction(batch);
        list.getListPin().mutualAddLink(task, template(batch));
        Pin add = pin(list, R.string.pin_add_pin);
        Pin second = add.getValue(PinAdd.class).getPin().newCopy();
        second.setDynamic(true);
        list.addPin(add, second);
        list.setExpandType(Action.ExpandType.FULL);
        return list;
    }

    // 同一列表的两张图片各自保存，批量参数和当前图片只占一条历史。
    @Test public void batchImageAndSettingsUndoTogether() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context ctx = context(Configuration.UI_MODE_NIGHT_NO, Configuration.ORIENTATION_PORTRAIT);
            Probe task = new Probe();
            var batch = new FindImageBatchAction();
            var list = imageList(task, batch);
            var secondBatch = new FindImageBatchAction();
            task.addAction(secondBatch);
            list.getListPin().mutualAddLink(task, template(secondBatch));
            Pin first = list.getDynamicPins().get(0), second = list.getDynamicPins().get(1);
            Bitmap firstImage = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
            first.getValue(PinImage.class).setImage(firstImage);
            Bitmap next = Bitmap.createBitmap(18, 16, Bitmap.Config.ARGB_8888);
            next.eraseColor(Color.BLUE);
            var layout = new CardLayoutView(ctx, null);
            var history = new BlueprintUndoManager();
            layout.setTask(task);
            layout.setUndoManager(history);
            var source = batch.imageOptions();
            var draft = new ImageMatchPins.Preview(source);
            draft.select(ImageMatchPins.Mode.MULTI);
            draft.setThreshold(94);
            field(draft, R.string.vision_scales).getValue(PinMultiSelect.class).add(new PinInteger(120));
            Rect area = new Rect(11, 22, 300, 400);
            layout.applyPinValues(source.previewValues(draft, next, area, second));
            assertSame(firstImage, first.getValue(PinImage.class).getImage());
            assertSame(next, second.getValue(PinImage.class).getImage());
            assertEquals(80, options(secondBatch).resolve(null, options(secondBatch).selected()).similarity());
            Task reopened = GsonUtil.gson.fromJson(task.saved, Task.class);
            var restoredList = (MakeListAction) reopened.getAction(list.getId());
            var restoredBatch = (FindImageBatchAction) reopened.getAction(batch.getId());
            assertTrue(restoredBatch.usesTargetsFrom(restoredList.getListPin()));
            assertEquals(8, restoredList.getDynamicPins().get(0).getValue(PinImage.class).getImage().getWidth());
            assertEquals(18, restoredList.getDynamicPins().get(1).getValue(PinImage.class).getImage().getWidth());
            var loaded = restoredBatch.imageOptions();
            assertEquals(ImageMatchPins.Mode.MULTI, loaded.selected());
            var params = loaded.resolve(null, loaded.selected());
            assertEquals(94, params.similarity());
            assertEquals(area, params.area());
            assertArrayEquals(new double[]{1.2}, params.scales(), 0.001);
            assertTrue(layout.undo());
            assertFalse(history.canUndo());
            assertNull(second.getValue(PinImage.class).getImage());
            assertEquals(ImageMatchPins.Mode.SMART, source.selected());
            assertNull(source.resolve(null, source.selected()).area());
            assertTrue(layout.redo());
            assertSame(next, second.getValue(PinImage.class).getImage());
            assertEquals(94, source.resolve(null, source.selected()).similarity());
            assertTrue(batch.usesTargetsFrom(list.getListPin()));
            assertTrue(secondBatch.usesTargetsFrom(list.getListPin()));
        });
    }

    // 从同一个列表控件反复打开，检查断线、锁定和重连能立即改变入口。
    @Test public void batchPickerChecksLiveLinks() throws Exception {
        awaitService();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context ctx = ThemeUtil.wrap(MainApplication.getInstance().getService());
            Probe task = new Probe();
            var batch = new FindImageBatchAction();
            var list = imageList(task, batch);
            var layout = new CardLayoutView(ctx, null);
            layout.setTask(task);
            layout.setUndoManager(new BlueprintUndoManager());
            var card = new CreateListActionCard(ctx, task, list);
            layout.addView(card);
            card.setNeedDraw(true);
            card.ensureWidgets();
            Pin output = list.getListPin();
            try {
                ImagePickerPreview picker = openItem(card, list.getDynamicPins().get(1), true);
                picker.findViewById(R.id.switchButton).performClick();
                picker.selectMode(ImageMatchPins.Mode.EDGE, "边缘识别");
                picker.findViewById(R.id.parametersButton).performClick();
                ((EditText) picker.findViewById(R.id.thresholdInput)).setText("91");
                picker.findViewById(R.id.applyButton).performClick();
                picker.findViewById(R.id.saveButton).performClick();
                assertEquals(ImageMatchPins.Mode.EDGE, batch.imageOptions().selected());
                Pin first = list.getDynamicPins().get(0);
                picker = openItem(card, first, true);
                assertEquals("阈值 91%", ((TextView) picker.findViewById(R.id.threshold)).getText().toString());
                picker.findViewById(R.id.switchButton).performClick();
                picker.selectMode(ImageMatchPins.Mode.FAST, "快速识别");
                output.mutualRemoveLink(task, template(batch));
                picker.findViewById(R.id.saveButton).performClick();
                assertEquals(ImageMatchPins.Mode.EDGE, batch.imageOptions().selected());
                openItem(card, first, false).dismiss();
                output.mutualAddLink(task, template(batch));
                batch.setLocked(true);
                openItem(card, first, false).dismiss();
                batch.setLocked(false);
                picker = openItem(card, first, true);
                picker.selectMode(ImageMatchPins.Mode.FAST, "快速识别");
                picker.findViewById(R.id.backButton).performClick();
                assertEquals(ImageMatchPins.Mode.EDGE, batch.imageOptions().selected());
                assertTrue(layout.undo());
                assertEquals(ImageMatchPins.Mode.SMART, batch.imageOptions().selected());
            } finally {
                FloatWindow.dismiss(ImagePickerPreview.class.getName());
            }
        });
    }

    // 从图片行打开实际悬浮窗，确认测试按钮及回调一致。
    private static ImagePickerPreview openItem(CreateListActionCard card, Pin item, boolean test) {
        assertTrue(card.getPinView(item.getId()).findViewById(R.id.pickButton).performClick());
        var window = (ImagePickerPreview) FloatWindow.getView(ImagePickerPreview.class.getName());
        assertNotNull(window);
        View entry = window.findViewById(R.id.switchButton);
        assertEquals(test ? View.VISIBLE : View.GONE, entry.getVisibility());
        assertEquals(test, entry.hasOnClickListeners());
        return window;
    }

    // 只在显式启用悬浮窗测试时等待真机无障碍服务。
    private static void awaitService() throws InterruptedException {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("visionOverlay")));
        var app = MainApplication.getInstance();
        long end = android.os.SystemClock.uptimeMillis() + 15000;
        while (app.getService() == null && android.os.SystemClock.uptimeMillis() < end) Thread.sleep(100);
        assertNotNull(app.getService());
    }

    // 缩放图片和识图卡的源图都走普通选图，同卡的目标图片才显示测试入口。
    @Test public void pickerEntryFollowsPin() throws Exception {
        awaitService();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context ctx = ThemeUtil.wrap(MainApplication.getInstance().getService());
            String tag = ImagePickerPreview.class.getName();
            for (Action action : new Action[]{new ResizeImageAction(), new IsImageExistAction()}) {
                Probe task = new Probe();
                task.addAction(action);
                action.setExpandType(Action.ExpandType.FULL);
                var card = new NormalActionCard(ctx, task, action);
                card.setNeedDraw(true);
                card.ensureWidgets();
                int[] inputs = action instanceof ResizeImageAction ? new int[]{R.string.pin_image}
                        : new int[]{R.string.pin_image_full, R.string.is_image_exist_action_template};
                for (int title : inputs) {
                    Pin pin = pin(action, title);
                    try {
                        card.getPinView(pin.getId()).findViewById(R.id.pickButton).performClick();
                        View picker = FloatWindow.getView(tag);
                        assertNotNull(picker);
                        boolean target = title == R.string.is_image_exist_action_template;
                        View entry = picker.findViewById(R.id.switchButton);
                        assertEquals(target ? View.VISIBLE : View.GONE, entry.getVisibility());
                        assertEquals(target, entry.hasOnClickListeners());
                        picker.findViewById(R.id.backButton).performClick();
                    } finally {
                        FloatWindow.dismiss(tag);
                    }
                }
            }
        });
    }

    // 从真实针脚唤起悬浮窗。保存阈值时同时切换方式，验证来源和一次撤销。
    @Test public void saveFromTemplateWidget() throws Exception {
        awaitService();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context ctx = ThemeUtil.wrap(MainApplication.getInstance().getService());
            Probe task = new Probe();
            FindImageAction action = new FindImageAction();
            task.addAction(action);
            action.setExpandType(Action.ExpandType.FULL);
            var layout = new CardLayoutView(ctx, null);
            var history = new BlueprintUndoManager();
            layout.setTask(task);
            layout.setUndoManager(history);
            var card = new NormalActionCard(ctx, task, action);
            layout.addView(card);
            card.setNeedDraw(true);
            card.ensureWidgets();
            View button = card.getPinView(template(action).getId()).findViewById(R.id.pickButton);
            assertNotNull(button);
            String tag = ImagePickerPreview.class.getName();
            try {
                button.performClick();
                ImagePickerPreview window = (ImagePickerPreview) FloatWindow.getView(tag);
                assertNotNull(window);
                window.findViewById(R.id.switchButton).performClick();
                window.selectMode(ImageMatchPins.Mode.EDGE, "边缘识别");
                window.findViewById(R.id.parametersButton).performClick();
                ((EditText) window.findViewById(R.id.thresholdInput)).setText("96");
                window.findViewById(R.id.applyButton).performClick();
                assertEquals(ImageMatchPins.Mode.SMART, options(action).selected());
                window.findViewById(R.id.saveButton).performClick();
                assertEquals(ImageMatchPins.Mode.EDGE, options(action).selected());
                assertEquals(96, options(action).resolve(null, options(action).selected()).similarity());
                assertEquals(View.VISIBLE, card.getPinView(pin(action, R.string.vision_sensitivity).getId()).getVisibility());
                assertTrue(layout.undo());
                assertEquals(ImageMatchPins.Mode.SMART, options(action).selected());
                assertFalse(history.canUndo());
            } finally {
                FloatWindow.dismiss(tag);
            }
        });
    }

    // 横竖屏与浅深色下取消不提交，普通图片入口仅回传位图。
    @Test public void cancelAndPlainPicker() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (int night : new int[]{Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES}) {
                for (int orientation : new int[]{Configuration.ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_PORTRAIT}) {
                    Context ctx = context(night, orientation);
                    var image = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
                    var action = new FindImageAction();
                    var picker = ImagePickerPreview.forTemplate(ctx, image, options(action), values -> fail());
                    picker.findViewById(R.id.switchButton).performClick();
                    picker.selectMode(ImageMatchPins.Mode.FAST, "快速识别");
                    View save = picker.findViewById(R.id.saveButton);
                    assertEquals(ctx.getString(R.string.vision_preview_save_card), save.getContentDescription());
                    picker.measure(View.MeasureSpec.makeMeasureSpec(840, View.MeasureSpec.AT_MOST),
                            View.MeasureSpec.makeMeasureSpec(orientation == Configuration.ORIENTATION_LANDSCAPE ? 640 : 1600, View.MeasureSpec.AT_MOST));
                    picker.layout(0, 0, picker.getMeasuredWidth(), picker.getMeasuredHeight());
                    assertTrue(save.getWidth() > 0 && save.getHeight() > 0);
                    picker.findViewById(R.id.backButton).performClick();
                    assertEquals(ImageMatchPins.Mode.SMART, options(action).selected());

                    var batch = new FindImageBatchAction();
                    var item = imageList(new Probe(), batch).getDynamicPins().get(0);
                    var shared = ImagePickerPreview.forListItem(ctx, item, batch, values -> fail());
                    shared.findViewById(R.id.switchButton).performClick();
                    shared.measure(View.MeasureSpec.makeMeasureSpec(840, View.MeasureSpec.AT_MOST),
                            View.MeasureSpec.makeMeasureSpec(orientation == Configuration.ORIENTATION_LANDSCAPE ? 640 : 1600, View.MeasureSpec.AT_MOST));
                    shared.layout(0, 0, shared.getMeasuredWidth(), shared.getMeasuredHeight());
                    assertTrue(shared.findViewById(R.id.testBox).getHeight() > 0);
                    assertTrue(shared.findViewById(R.id.linkedHint).getHeight() > 0);
                    View batchSave = shared.findViewById(R.id.saveButton);
                    assertEquals(ctx.getString(R.string.vision_batch_preview_save), batchSave.getContentDescription());
                    assertTrue(batchSave.getHeight() > 0 && batchSave.getWidth() > 0);
                    shared.findViewById(R.id.backButton).performClick();

                    AtomicReference<Bitmap> result = new AtomicReference<>();
                    var plain = new ImagePickerPreview(ctx, result::set, image);
                    View entry = plain.findViewById(R.id.switchButton);
                    assertEquals(View.GONE, entry.getVisibility());
                    assertFalse(entry.performClick());
                    assertEquals(View.GONE, plain.findViewById(R.id.testBox).getVisibility());
                    assertEquals(View.GONE, plain.findViewById(R.id.parametersButton).getVisibility());
                    plain.measure(View.MeasureSpec.makeMeasureSpec(840, View.MeasureSpec.AT_MOST),
                            View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.AT_MOST));
                    plain.layout(0, 0, plain.getMeasuredWidth(), plain.getMeasuredHeight());
                    for (int id : new int[]{R.id.current, R.id.backButton, R.id.saveButton, R.id.pickerButton}) {
                        View view = plain.findViewById(id);
                        assertEquals(View.VISIBLE, view.getVisibility());
                        assertTrue(view.getWidth() > 0 && view.getHeight() > 0);
                    }
                    plain.findViewById(R.id.saveButton).performClick();
                    assertSame(image, result.get());
                }
            }
        });
    }
}
