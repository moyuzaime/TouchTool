package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.bool.BooleanNotAction;
import top.bogey.touch_tool.bean.action.normal.DelayAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.ui.MainActivity;
import top.bogey.touch_tool.ui.blueprint.card.ActionCard;
import top.bogey.touch_tool.ui.blueprint.pin.PinView;

@RunWith(AndroidJUnit4.class)
public class BlueprintZoomDeviceTest {
    // 同一张卡从短坐标移到负数长坐标，命中尺寸缓存后也要完整显示并避开结果针脚。
    @Test
    public void positionFitsBelowPinsAfterMovingAndZooming() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Task task = new Task();
        task.setTitle("卡片坐标");
        BooleanNotAction action = new BooleanNotAction();
        action.setExpandType(Action.ExpandType.FULL);
        action.setPos(7, 5);
        task.addAction(action);
        TaskSaver saver = TaskSaver.getInstance();
        saver.saveTask(task);
        try {
            openTask(instrumentation, task);
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout == null ? null : layout.getActionCard(action);
                return card != null && card.getWidth() > 0 && card.isNeedDraw();
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(action);
                checkPosition(card, "7,5");
                action.setPos(-1234, 5678);
                layout.fitBlueprint();
                layout.setScaleValue(1.25f);
            });
            instrumentation.waitForIdleSync();
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                checkPosition(layout.getActionCard(action), "-1234,5678");
            });
            if (InstrumentationRegistry.getArguments().containsKey("capturePosition")) {
                SystemClock.sleep(500);
                Bitmap screenshot = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                        .takeScreenshot();
                File target = new File(instrumentation.getTargetContext().getCacheDir(), "blueprint-position.png");
                try (FileOutputStream output = new FileOutputStream(target)) {
                    assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
                } finally {
                    screenshot.recycle();
                }
            }
        } finally {
            closeTask(instrumentation, saver, task);
        }
    }

    // 大字体下用最窄的收起卡和带底部执行针脚的展开卡覆盖双负数极值。
    @Test
    public void longPositionFitsWithLargeFont() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            ContextThemeWrapper context = new ContextThemeWrapper(instrumentation.getTargetContext(),
                    R.style.Theme_TouchTool_DayNight);
            Configuration configuration = new Configuration();
            configuration.fontScale = 2f;
            context.applyOverrideConfiguration(configuration);
            Task task = new Task();
            for (Action action : new Action[]{new BooleanNotAction(), new DelayAction()}) {
                action.setExpandType(action instanceof DelayAction ? Action.ExpandType.FULL : Action.ExpandType.NONE);
                task.addAction(action);
                ActionCard card = new CardFactory().create(context, task, action);
                TextView position = card.findViewById(R.id.position);
                measurePosition(card, 1);
                float initialSize = position.getTextSize();
                int width = card.getWidth();
                int bottomTop = card.findViewById(R.id.bottomBox).getTop();
                measurePosition(card, Integer.MIN_VALUE);
                assertEquals(bottomTop, card.findViewById(R.id.bottomBox).getTop());
                measurePosition(card, 9);
                assertEquals(initialSize, position.getTextSize(), 0.1f);
                if (action instanceof DelayAction) assertTrue(card.findViewById(R.id.bottomBox).getHeight() > 0);
                ActionCard.clearMeasureCache();
                ActionCard fresh = new CardFactory().create(context, task, action);
                measurePosition(fresh, Integer.MIN_VALUE);
                assertEquals(width, fresh.getWidth());
            }
        });
    }

    // 模拟初次排版和拖动后按新坐标重排。
    private static void measurePosition(ActionCard card, int value) {
        card.getAction().setPos(value, value);
        card.updateCardPos(0, 0);
        card.measure(0, 0);
        card.layout(0, 0, card.getMeasuredWidth(), card.getMeasuredHeight());
        checkPosition(card, value + "," + value);
    }

    // 以实际排版范围检查坐标，防止只更新字符串却仍按旧宽度裁切。
    private static void checkPosition(ActionCard card, String expected) {
        TextView position = card.findViewById(R.id.position);
        assertEquals(expected, position.getText().toString());
        assertTrue(position.getTop() >= card.findViewById(R.id.pinBox).getBottom());
        assertTrue(position.getBottom() <= card.findViewById(R.id.bottomBox).getTop());
        assertEquals(expected, 1, position.getLineCount());
        assertEquals(expected.length(), position.getLayout().getLineEnd(0));
        assertEquals(0, position.getLayout().getEllipsisCount(0));
        assertTrue(position.getLayout().getLineWidth(0) <= position.getWidth()
                - position.getPaddingLeft() - position.getPaddingRight());
    }

    @Test
    public void smallBlueprintKeepsOffscreenCardThroughTrimAndZoom() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        DisplayMetrics display = instrumentation.getTargetContext().getResources().getDisplayMetrics();
        float grid = display.density * CardLayoutView.GRID_DP_SIZE;
        Task task = new Task();
        task.setTitle("BlueprintTrimDeviceTest");
        DelayAction first = new DelayAction();
        first.setPos(5, 5);
        task.addAction(first);
        DelayAction far = new DelayAction();
        far.setPos((int) (display.widthPixels / (grid * 0.75f)) + 5, 12);
        task.addAction(far);
        DelayAction outside = new DelayAction();
        outside.setPos((int) (display.widthPixels / (grid * 0.16f)), 30);
        task.addAction(outside);
        first.getOutPin().mutualAddLink(task, far.getInPin());
        TaskSaver saver = TaskSaver.getInstance();
        saver.saveTask(task);
        try {
            openTask(instrumentation, task);
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout == null ? null : layout.getActionCard(far);
                return card != null && card.getWidth() > 0 && !card.isNeedDraw();
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(far);
                layout.releaseOffscreenCards();
                layout.setScaleValue(BlueprintCamera.MIN_SCALE);
                assertSame(card, layout.getActionCard(far));
                assertTrue(card.isNeedDraw());
                assertTrue(first.getOutPin().isLinked());
                verifyPinchAndHandoff(layout, layout.getActionCard(first));
                layout.fitBlueprint();
                assertTrue(layout.getScaleValue() < BlueprintCamera.MIN_SCALE);
                assertEquals(layout.getScaleValue(), card.getScaleX(), 0f);
                assertTrue(card.isNeedDraw() && card.isWidgetsEnsured());
                assertTrue(layout.getActionCard(outside).isNeedDraw());
            });
            if (Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("captureSmallBlueprint"))) {
                instrumentation.waitForIdleSync();
                Bitmap screenshot = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
                        .takeScreenshot();
                File target = new File(instrumentation.getTargetContext().getExternalFilesDir(null), "small-blueprint-zoom.png");
                try (FileOutputStream output = new FileOutputStream(target)) {
                    assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
                } finally {
                    screenshot.recycle();
                }
            }
        } finally {
            closeTask(instrumentation, saver, task);
        }
    }

    // 注入双指缩放、双指平移与抬起一根手指后的连续平移。
    private static void verifyPinchAndHandoff(CardLayoutView layout, ActionCard anchorCard) {
        long down = SystemClock.uptimeMillis();
        float center = layout.getWidth() * 0.52f;
        float y = layout.getHeight() * 0.73f;
        float spread = layout.getWidth() * 0.14f;
        float initialScale = layout.getScaleValue();
        sendTouch(layout, down, 0, MotionEvent.ACTION_DOWN, y, center - spread);
        sendTouch(layout, down, 12, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                y, center - spread, center + spread);
        for (int step = 1; step <= 12; step++) {
            float half = spread * (1f + step * 0.12f);
            sendTouch(layout, down, 12 + 15 * step, MotionEvent.ACTION_MOVE, y, center - half, center + half);
        }
        assertTrue(layout.getScaleValue() > initialScale);
        float anchorX = anchorCard.getX();
        float half = spread * 2.44f;
        float move = layout.getWidth() * 0.05f;
        float left = center + move - half;
        float right = center + move + half;
        sendTouch(layout, down, 207, MotionEvent.ACTION_MOVE, y, left, right);
        assertEquals(anchorX + move, anchorCard.getX(), 1f);

        sendTouch(layout, down, 222, MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                y, left, right);
        sendTouch(layout, down, 237, MotionEvent.ACTION_MOVE, y, left + move);
        sendTouch(layout, down, 252, MotionEvent.ACTION_UP, y, left + move);
        assertEquals(anchorX + 2f * move, anchorCard.getX(), 1f);
        assertTrue(layout.getSelectedActions().isEmpty());
    }

    private static void sendTouch(CardLayoutView layout, long down, long elapsed, int action, float y, float... xs) {
        MotionEvent.PointerProperties[] ids = new MotionEvent.PointerProperties[xs.length];
        MotionEvent.PointerCoords[] coordinates = new MotionEvent.PointerCoords[xs.length];
        for (int i = 0; i < xs.length; i++) {
            ids[i] = new MotionEvent.PointerProperties();
            ids[i].id = i;
            ids[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coordinates[i] = new MotionEvent.PointerCoords();
            coordinates[i].x = xs[i];
            coordinates[i].y = y;
            coordinates[i].pressure = 1f;
            coordinates[i].size = 1f;
        }
        MotionEvent event = MotionEvent.obtain(down, down + elapsed, action, xs.length, ids, coordinates,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            layout.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    @Test
    public void minimumZoomLoadsFullCardsAndZoomingBackRecyclesThem() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        DisplayMetrics display = instrumentation.getTargetContext().getResources().getDisplayMetrics();
        float grid = display.density * CardLayoutView.GRID_DP_SIZE;
        Task task = new Task();
        task.setTitle("BlueprintZoomDeviceTest");
        DelayAction first = new DelayAction();
        first.setPos(5, 5);
        task.addAction(first);
        DelayAction zoomOnly = new DelayAction();
        zoomOnly.setExpandType(Action.ExpandType.NONE);
        zoomOnly.setPos((int) (display.widthPixels / (grid * 0.75f)) + 5,
                (int) (display.heightPixels / (grid * 3f)));
        task.addAction(zoomOnly);
        first.getOutPin().mutualAddLink(task, zoomOnly.getInPin());
        for (int i = 0; i < BlueprintWindow.VIRTUALIZE_THRESHOLD; i++) {
            DelayAction offscreen = new DelayAction();
            offscreen.setPos(3000 + i * 30, 3000);
            task.addAction(offscreen);
        }
        TaskSaver saver = TaskSaver.getInstance();
        saver.saveTask(task);
        try {
            openTask(instrumentation, task);
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                return layout != null && layout.isLoaded() && layout.getTask() == task;
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                assertNull(layout.getActionCard(zoomOnly));
                layout.setScaleValue(0.55f);
                layout.setScaleValue(0.35f);
                layout.setScaleValue(BlueprintCamera.MIN_SCALE);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(zoomOnly);
                return card != null && card.isNeedDraw() && card.getWidth() > 0 && card.isWidgetsEnsured();
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(zoomOnly);
                assertEquals(BlueprintCamera.MIN_SCALE, card.getScaleX(), 0f);
                assertTrue(layout.getActionCard(first).isNeedDraw());
                PinView valuePin = card.getPinView(zoomOnly.getDelay().getId());
                assertEquals(0, valuePin.getWidgetBox().getChildCount());
                card.expand();
                assertTrue(valuePin.isWidgetReady() && valuePin.getWidgetBox().getChildCount() > 0);
                layout.setScaleValue(0.75f);
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                return layout.getActionCard(zoomOnly) == null && layout.getActionCard(first).isNeedDraw();
            });
            instrumentation.runOnMainSync(() -> {
                CardLayoutView layout = MainApplication.getInstance().getActivity().findViewById(R.id.cardLayout);
                layout.fitBlueprint();
                assertTrue(layout.getScaleValue() < BlueprintCamera.MIN_SCALE);
                assertNull(layout.getActionCard(first));
                layout.focusCardWhenReady(zoomOnly.getId());
            });
            await(instrumentation, activity -> {
                CardLayoutView layout = activity.findViewById(R.id.cardLayout);
                ActionCard card = layout.getActionCard(zoomOnly);
                return layout.getScaleValue() >= BlueprintCamera.MIN_SCALE && card != null
                        && card.isNeedDraw() && card.getWidth() > 0;
            });
        } finally {
            closeTask(instrumentation, saver, task);
        }
    }

    private static void openTask(Instrumentation instrumentation, Task task) throws Exception {
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        String pkg = instrumentation.getTargetContext().getPackageName();
        try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + pkg + "/" + MainActivity.class.getName()))) {
            output.readAllBytes();
        }
        await(instrumentation, activity -> activity != null && MainActivity.navController() != null);
        instrumentation.runOnMainSync(() -> MainActivity.openBlueprint(task.getId()));
    }

    private static void closeTask(Instrumentation instrumentation, TaskSaver saver, Task task) {
        instrumentation.runOnMainSync(() -> {
            MainActivity activity = MainApplication.getInstance().getActivity();
            if (activity != null && MainActivity.navController() != null
                    && activity.findViewById(R.id.cardLayout) instanceof CardLayoutView layout
                    && layout.getTask() == task) {
                MainActivity.navController().popBackStack();
            }
        });
        saver.removeTask(task.getId());
    }

    // 布局和可见卡片按帧更新，等待目标状态出现。
    private static void await(Instrumentation instrumentation, Predicate<MainActivity> predicate) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline) {
            AtomicReference<Boolean> ready = new AtomicReference<>(false);
            instrumentation.runOnMainSync(() -> ready.set(predicate.test(MainApplication.getInstance().getActivity())));
            if (ready.get()) return;
            SystemClock.sleep(40);
        }
        throw new AssertionError("蓝图缩放状态超时");
    }
}
