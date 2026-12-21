package top.bogey.touch_tool.ui.play;

import static org.junit.Assert.*;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Assume;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.concurrent.FutureTask;

import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.perf.Bench;

/** 在隔离包的活动窗口里测量真实收放控件，不注册系统悬浮窗或运行任务。 */
public class PlayFloatDeviceTest {
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    @Test public void handleAndTransitionGuard() throws Exception {
        Assume.assumeTrue(Bench.app.getPackageName().endsWith(".r0") || Bench.app.getPackageName().endsWith(".rust"));
        Activity activity = Bench.foreground(false);
        FutureTask<Void> test = new FutureTask<>(() -> {
            boolean expanded = SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.get();
            int mode = SettingSaver.MANUAL_PANEL_SWIPE.get();
            FrameLayout host = new FrameLayout(activity);
            activity.addContentView(host, new ViewGroup.LayoutParams(WRAP, WRAP));
            try {
                SettingSaver.MANUAL_PANEL_SWIPE.set(0);
                PlayFloatView window = new PlayFloatView(activity);
                host.addView(window, WRAP, WRAP);
                ViewGroup items = window.findViewById(R.id.buttonBox);
                int[] downs = {0};
                View probe = new View(activity) {
                    @Override public boolean onTouchEvent(MotionEvent event) {
                        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) downs[0]++;
                        return true;
                    }
                };
                int size = Math.round(48 * activity.getResources().getDisplayMetrics().density);
                items.addView(probe, size, size);
                Field transition = PlayFloatView.class.getDeclaredField("transition");
                transition.setAccessible(true);
                measure(window);
                if (expanded) toggle(window, probe, downs, transition, false);
                checkHandle(window);
                toggle(window, probe, downs, transition, true);
                tap(window, probe);
                assertEquals("完全展开后必须恢复触摸", 1, downs[0]);
                toggle(window, probe, downs, transition, false);
                checkHandle(window);
            } finally {
                // 先分离控件，取消动画的结束回调也可能写入展开状态。
                ((ViewGroup) host.getParent()).removeView(host);
                SettingSaver.MANUAL_PANEL_SWIPE.set(mode);
                if (SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.get() != expanded)
                    SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.set(expanded);
            }
            return null;
        });
        InstrumentationRegistry.getInstrumentation().runOnMainSync(test);
        test.get();
    }

    // 在活动窗口内验证锁定、侧滑阈值、按住暂停计时和执行收拢，不触发存档任务。
    @Test public void manualPanelGestures() throws Exception {
        Assume.assumeTrue(Bench.app.getPackageName().endsWith(".debug") || Bench.app.getPackageName().endsWith(".r0")
                || Bench.app.getPackageName().endsWith(".rust"));
        Activity activity = Bench.foreground(false);
        var inst = InstrumentationRegistry.getInstrumentation();
        var state = SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.get();
        var swipe = SettingSaver.MANUAL_PANEL_SWIPE.get();
        var lock = SettingSaver.MANUAL_PANEL_LOCK.get();
        var idle = SettingSaver.MANUAL_PANEL_IDLE.get();
        var seconds = SettingSaver.MANUAL_PANEL_SECONDS.get();
        var run = SettingSaver.MANUAL_PANEL_RUN.get();
        var distance = SettingSaver.MANUAL_PANEL_DISTANCE.get();
        var length = SettingSaver.MANUAL_PANEL_LENGTH.get();
        PlayFloatView[] panel = new PlayFloatView[1];
        try {
            inst.runOnMainSync(() -> {
                SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.set(false);
                SettingSaver.MANUAL_PANEL_SWIPE.set(1);
                SettingSaver.MANUAL_PANEL_LOCK.set(true);
                SettingSaver.MANUAL_PANEL_IDLE.set(true);
                SettingSaver.MANUAL_PANEL_SECONDS.set(1);
                SettingSaver.MANUAL_PANEL_RUN.set(true);
                SettingSaver.MANUAL_PANEL_DISTANCE.set(24);
                SettingSaver.MANUAL_PANEL_LENGTH.set(96);
                panel[0] = new PlayFloatView(activity);
                ViewGroup items = panel[0].findViewById(R.id.buttonBox);
                items.addView(new View(activity), 100, 100);
                activity.addContentView(panel[0], new FrameLayout.LayoutParams(WRAP, WRAP));
            });
            inst.waitForIdleSync();
            PlayFloatView view = panel[0];
            View handle = view.findViewById(R.id.dragSpaceButton);
            float dp = activity.getResources().getDisplayMetrics().density;
            assertTrue(handle.getHeight() >= 96 * dp);
            inst.runOnMainSync(() -> {
                gesture(view, 0, 0);
                gesture(view, 16 * dp, 0);
                gesture(view, 0, 60 * dp);
            });
            SystemClock.sleep(400);
            assertTrue(handle.isShown());
            inst.runOnMainSync(() -> gesture(view, 60 * dp, 0));
            SystemClock.sleep(450);
            assertFalse(handle.isShown());
            inst.runOnMainSync(() -> send(view, MotionEvent.ACTION_DOWN, 4, view.getHeight() - 8));
            SystemClock.sleep(1250);
            assertFalse(handle.isShown());
            inst.runOnMainSync(() -> send(view, MotionEvent.ACTION_CANCEL, 4, view.getHeight() - 8));
            SystemClock.sleep(1550);
            assertTrue(handle.isShown());
            inst.runOnMainSync(() -> gesture(view, 60 * dp, 0));
            SystemClock.sleep(420);
            assertFalse(handle.isShown());
            inst.runOnMainSync(() -> view.onManualRun(false));
            SystemClock.sleep(400);
            assertTrue(handle.isShown());
        } finally {
            inst.runOnMainSync(() -> {
                if (panel[0] != null && panel[0].getParent() instanceof ViewGroup host) host.removeView(panel[0]);
                SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.set(state);
                SettingSaver.MANUAL_PANEL_SWIPE.set(swipe);
                SettingSaver.MANUAL_PANEL_LOCK.set(lock);
                SettingSaver.MANUAL_PANEL_IDLE.set(idle);
                SettingSaver.MANUAL_PANEL_SECONDS.set(seconds);
                SettingSaver.MANUAL_PANEL_RUN.set(run);
                SettingSaver.MANUAL_PANEL_DISTANCE.set(distance);
                SettingSaver.MANUAL_PANEL_LENGTH.set(length);
            });
        }
    }

    // 从左侧细条起手，滑出触摸范围后仍交给原窗口。
    private static void gesture(View view, float dx, float dy) {
        send(view, MotionEvent.ACTION_DOWN, 5, 12);
        send(view, MotionEvent.ACTION_MOVE, 5 + dx, 12 + dy);
        send(view, MotionEvent.ACTION_UP, 5 + dx, 12 + dy);
    }

    // 直接向测试窗口分发触摸，避免操作其他应用。
    private static void send(View view, int action, float x, float y) {
        long time = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(time, time, action, x, y, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    // 直接测量内容自然尺寸，避免依赖设备的窗口动画倍率和下一次布局时机。
    private static void measure(View view) {
        int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        view.measure(spec, spec);
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }

    // 检查细条着色范围、边距和独立触摸空间。
    private static void checkHandle(PlayFloatView window) {
        View handle = window.findViewById(R.id.dragSpaceButton);
        assertTrue(handle.isShown() && handle.isClickable());
        assertEquals(handle.getWidth(), window.getWidth());
        assertEquals(handle.getHeight(), window.getHeight());
        float density = handle.getResources().getDisplayMetrics().density;
        Bitmap image = Bitmap.createBitmap(handle.getWidth(), handle.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            handle.draw(new Canvas(image));
            Rect bounds = new Rect();
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    if (Color.alpha(image.getPixel(x, y)) > 0) bounds.union(x, y, x + 1, y + 1);
                }
            }
            assertEquals(SettingSaver.MANUAL_PANEL_THICKNESS.get() * density, bounds.width(), 1f);
            assertEquals(SettingSaver.MANUAL_PANEL_LENGTH.get() * density, bounds.height(), 1f);
            assertEquals(4 * density, handle.getWidth() - bounds.right, 1f);
            assertEquals(bounds.top, handle.getHeight() - bounds.bottom, 1f);
            assertTrue(handle.getHeight() >= Math.round(48 * density));
        } finally {
            image.recycle();
        }
    }

    // 使用实际任务按钮在真机渲染收放两端，截图不包含用户任务。
    @Test public void manualPanelAppearance() throws Exception {
        Activity activity = Bench.foreground(false);
        FutureTask<Void> test = new FutureTask<>(() -> {
            int mode = SettingSaver.MANUAL_PANEL_SWIPE.get();
            boolean expanded = SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.get();
            try {
                SettingSaver.MANUAL_PANEL_SWIPE.set(0);
                for (boolean open : new boolean[]{false, true}) {
                    SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.set(open);
                    PlayFloatView view = new PlayFloatView(activity);
                    FrameLayout host = new FrameLayout(activity);
                    activity.addContentView(host, new ViewGroup.LayoutParams(WRAP, WRAP));
                    try {
                        host.addView(view, WRAP, WRAP);
                        ViewGroup box = view.findViewById(R.id.buttonBox);
                        for (String title : new String[]{"快", "记", "查"}) {
                            Task task = new Task();
                            task.setTitle(title);
                            box.addView(new PlayFloatItemView(activity, task, new ManualStartAction()));
                        }
                        measure(view);
                        View handle = view.findViewById(R.id.dragSpaceButton);
                        view.applyDockShape(true, false);
                        assertEquals(-1f, handle.getScaleX(), 0f);
                        view.applyDockShape(false, false);
                        assertEquals(1f, handle.getScaleX(), 0f);
                        view.jumpDrawablesToCurrentState();
                        if (open) assertEquals(24 * view.getResources().getDisplayMetrics().density,
                                view.findViewById(R.id.closeButton).getHeight(), 1f);
                        if (!InstrumentationRegistry.getArguments().containsKey("capturePanel")) continue;
                        Bitmap image = Bitmap.createBitmap(380, Math.max(600, view.getHeight() + 140), Bitmap.Config.ARGB_8888);
                        try {
                            Canvas canvas = new Canvas(image);
                            canvas.drawColor(top.bogey.touch_tool.utils.DisplayUtil.getAttrColor(activity,
                                    com.google.android.material.R.attr.colorSurface));
                            canvas.translate(image.getWidth() - view.getWidth(), 80);
                            view.draw(canvas);
                            String file = open ? "manual-panel.png" : "manual-handle.png";
                            try (var output = new java.io.FileOutputStream(new java.io.File(activity.getExternalFilesDir(null), file))) {
                                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
                            }
                        } finally {
                            image.recycle();
                        }
                    } finally {
                        ((ViewGroup) host.getParent()).removeView(host);
                    }
                }
            } finally {
                SettingSaver.MANUAL_PANEL_SWIPE.set(mode);
                SettingSaver.MANUAL_PLAY_VIEW_EXPAND_STATE.set(expanded);
            }
            return null;
        });
        InstrumentationRegistry.getInstrumentation().runOnMainSync(test);
        test.get();
    }

    // 同一个主线程回合内推进真实动画，同时核对裁剪阶段的按钮比例和触摸分发。
    private static void toggle(PlayFloatView window, View probe, int[] downs, Field field,
                               boolean expand) throws Exception {
        View panel = window.findViewById(R.id.playButtonBox);
        View handle = window.findViewById(R.id.dragSpaceButton);
        View control = expand ? handle : window.findViewById(R.id.closeButton);
        assertEquals(View.VISIBLE, control.getVisibility());
        assertTrue(control.performClick());
        ValueAnimator animator = (ValueAnimator) field.get(window);
        assertNotNull(animator);
        measure(window);
        int before = downs[0];
        boolean fading = false;
        for (int i = 1; i < 10; i++) {
            animator.setCurrentFraction(i / 10f);
            assertEquals(View.VISIBLE, panel.getVisibility());
            assertEquals(View.GONE, handle.getVisibility());
            assertEquals(1f, panel.getScaleX(), 0f);
            assertEquals(1f, panel.getScaleY(), 0f);
            fading |= panel.getAlpha() > 0 && panel.getAlpha() < 1;
            tap(window, probe);
            assertEquals("收放期间任务按钮收到触摸", before, downs[0]);
        }
        assertTrue("未观察到渐显或渐隐", fading);
        animator.end();
        assertNull(field.get(window));
        measure(window);
        assertEquals(expand ? View.VISIBLE : View.GONE, panel.getVisibility());
        assertEquals(expand ? View.GONE : View.VISIBLE, handle.getVisibility());
        assertEquals(1f, panel.getAlpha(), 0f);
    }

    // 输入只发送给测试视图，不向系统注入事件。
    private static void tap(PlayFloatView window, View probe) {
        Rect area = new Rect(0, 0, probe.getWidth(), probe.getHeight());
        window.offsetDescendantRectToMyCoords(probe, area);
        assertTrue(!area.isEmpty() && area.intersects(0, 0, window.getWidth(), window.getHeight()));
        long time = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(time, time, action, area.centerX(), area.centerY(), 0);
            try {
                window.dispatchTouchEvent(event);
            } finally {
                event.recycle();
            }
        }
    }
}
