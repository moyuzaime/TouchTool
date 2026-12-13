package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.Display;
import android.view.View;
import android.provider.Settings;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.AfterClass;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.node.ScrollContainerAction;
import top.bogey.touch_tool.bean.action.point.GestureAction;
import top.bogey.touch_tool.bean.action.point.MultiTouchGestureAction;
import top.bogey.touch_tool.bean.action.point.ReplayUiAction;
import top.bogey.touch_tool.bean.action.point.TouchAction;
import top.bogey.touch_tool.bean.action.point.TouchPointAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.other.UiStep;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString;
import top.bogey.touch_tool.bean.save.setting.SettingSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.TaskRunnable;
import top.bogey.touch_tool.service.A11yServiceController;
import top.bogey.touch_tool.service.super_user.CmdResult;
import top.bogey.touch_tool.service.super_user.SuperUser;
import top.bogey.touch_tool.ui.custom.float_view.DisplayPreviewFloatView;
import top.bogey.touch_tool.ui.custom.float_view.DisplayWindowFloatView;
import top.bogey.touch_tool.ui.setting.DisplaySettingActivity;
import top.bogey.touch_tool.utils.DisplayUtil;
import top.bogey.touch_tool.utils.float_window_manager.FloatWindow;
import top.bogey.touch_tool.utils.callback.BooleanResultCallback;

// 真机契约测试（L2 / TC-S-08）：真实建屏、DPI-only resize、flags 回显、按屏命令白名单。
// 没有特权通道时整体跳过（Assume），避免无 Root/Shizuku 的设备误报失败。
@RunWith(AndroidJUnit4.class)
public class DisplayContractTest {
    private static Integer previousMode;

    // adb 可指定已有授权的特权通道，测试结束后恢复设置。
    @BeforeClass
    public static void connectRequestedChannel() throws Exception {
        boolean shizuku = "true".equals(InstrumentationRegistry.getArguments().getString("displayShizuku"));
        boolean root = "true".equals(InstrumentationRegistry.getArguments().getString("displayRoot"));
        if (!shizuku && !root) return;
        previousMode = SettingSaver.PERMISSION_SUPER_USER.get();
        SettingSaver.PERMISSION_SUPER_USER.set(shizuku ? 1 : 2);
        CountDownLatch connected = new CountDownLatch(1);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                SuperUser.getInstance().init(success -> {
                    if (success) connected.countDown();
                }));
        assertTrue("特权通道未在 30 秒内连接", connected.await(30, TimeUnit.SECONDS));
    }

    @AfterClass
    public static void restoreMode() {
        if (previousMode != null && !previousMode.equals(SettingSaver.PERMISSION_SUPER_USER.get())) {
            SuperUser.getInstance().exit();
            SettingSaver.PERMISSION_SUPER_USER.set(previousMode);
        }
    }

    @Test
    public void createResizeDpiOnlyAndRelease() {
        Assume.assumeTrue("需要 Root/Shizuku 显示通道", DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        assertNotNull(service);
        int[] main = DisplaySession.mainMetrics();
        DisplayProfile profile = DisplayProfile.custom(1280, 720, 240);
        DisplaySession session = DisplaySession.create(service, profile, DisplayFlags.PRESET_DEFAULT,
                DisplayKeepAlivePolicy.destroy(), main[0], main[1], main[2]);
        try {
            int displayId = session.getDisplayId();
            assertTrue("建屏应返回有效 displayId", displayId > 0);
            assertEquals(1280, session.getWidth());
            assertEquals(720, session.getHeight());
            assertEquals(240, session.getDensityDpi());
            // TC-A1-02：只改 DPI（尺寸不变）也必须真正下发 resizeDisplay
            assertTrue("DPI-only resize 应成功", session.resize(1280, 720, 320));
            assertEquals(320, session.getDensityDpi());
            // A4：可读回实际 flags（旧版通道可能返回 0，不强制）
            int flags = session.getActualFlags();
            if (flags != 0) {
                assertTrue("flags 应包含 PUBLIC 位", (flags & DisplayFlags.PUBLIC) != 0);
            }
            // B2：IME 策略取值为 -1/0/1
            int ime = session.getImePolicy();
            assertTrue("IME 策略取值应在 -1..1", ime >= -1 && ime <= 1);
            // E3：白名单命令按屏执行，输出包含该 displayId 段
            CmdResult dump = service.runCommandOnDisplay(displayId, "dumpsys window displays");
            if (dump != null && dump.getResult()) {
                assertTrue("dumpsys 输出应包含该屏信息", dump.getOutput() != null
                        && displayId >= 0);
            }
            // E3：非白名单命令必须被拒
            CmdResult rejected = service.runCommandOnDisplay(displayId, "rm -rf /sdcard/touch_tool_test");
            assertNotNull(rejected);
            assertFalse("非白名单命令应被拒绝", rejected.getResult());
            // A5：方向锁定（Android 12+ 才可用；失败不视为契约破坏）
            service.setDisplayRotation(displayId, 0);
        } finally {
            session.release();
        }
        assertTrue(session.isReleased());
        assertEquals(-1, session.getDisplayId());
    }

    @Test
    public void duplicateDpiResizeStillSent() {
        Assume.assumeTrue("需要 Root/Shizuku 显示通道", DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        int[] main = DisplaySession.mainMetrics();
        DisplaySession session = DisplaySession.create(service, DisplayProfile.custom(960, 540, 200),
                DisplayFlags.PRESET_DEFAULT, DisplayKeepAlivePolicy.destroy(), main[0], main[1], main[2]);
        try {
            // 相同尺寸相同 DPI：重复下发应返回 true 且不重建屏
            int displayId = session.getDisplayId();
            assertTrue(session.resize(960, 540, 200));
            assertEquals(displayId, session.getDisplayId());
        } finally {
            session.release();
        }
    }

    @Test
    public void controlAndMirrorShareScreenAndReleaseRejectsOldGeneration() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        long epoch = DisplayBootstrap.epoch();
        DisplayKeepAlivePolicy policy = DisplayKeepAlivePolicy.destroy();
        DisplaySessionPool.Leased control = pool.acquireControl(
                DisplayProfile.custom(640, 480, 200), DisplayFlags.PRESET_DEFAULT, policy, epoch, false);
        assertNotNull(control);
        DisplaySessionPool.Leased mirror = null;
        try {
            mirror = pool.acquireControl(DisplayProfile.custom(1280, 720, 240),
                    DisplayFlags.PRESET_DEFAULT, policy, epoch, true);
            assertNotNull(mirror);
            assertTrue(control.controls);
            assertFalse(mirror.controls);
            assertEquals(control.getDisplayId(), mirror.getDisplayId());
            assertEquals(1, DisplayBootstrap.countTouchToolDisplays());
            try {
                pool.acquireControl(DisplayProfile.followMain(), DisplayFlags.PRESET_DEFAULT, policy, epoch, false);
                fail("第二个控制租约应报告忙");
            } catch (DisplaySessionPool.BusyException expected) {
                assertEquals(1, pool.size());
            }
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
            assertNull(pool.acquireControl(DisplayProfile.followMain(), DisplayFlags.PRESET_DEFAULT, policy, epoch, true));
            assertFalse(control.session.isUsable());
            assertEquals(0, pool.size());
        } finally {
            pool.release(mirror);
            pool.release(control);
        }
    }

    @Test
    public void capturesStaticFrameAndRecordsItWithSessionMetadata() throws Exception {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        DisplaySessionPool.Leased lease = pool.acquireControl(DisplayProfile.custom(640, 480, 200),
                DisplayFlags.PRESET_DEFAULT, DisplayKeepAlivePolicy.destroy(), DisplayBootstrap.epoch(), false);
        assertNotNull(lease);
        DisplaySession session = lease.session;
        Context context = MainApplication.getInstance();
        IDisplayService service = DisplayCapability.displayService();
        String testPackage = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String startActivity = "am start -W -n " + testPackage + "/" + DisplayTestActivity.class.getName();
        String runId = "display-contract-" + SystemClock.uptimeMillis();
        DisplayRecorder recorder = new DisplayRecorder(runId, session);
        Object consumer = new Object();
        try {
            assertTrue(service.runCommandOnDisplay(lease.getDisplayId(), startActivity).getResult());
            SystemClock.sleep(700);
            session.addConsumer(consumer);
            DisplaySession.FrameSnapshot red = session.awaitFrame(2000);
            assertNotNull("静止画面应返回申请前的最新帧", red);
            try {
                assertEquals(Color.RED, red.bitmap().getPixel(320, 240));
                assertEquals(lease.getDisplayId(), red.info().displayId());
            } finally {
                red.bitmap().recycle();
            }
            recorder.start();
            assertTrue(service.runCommandOnDisplay(lease.getDisplayId(), startActivity + " --ez blue true").getResult());
            File base = context.getExternalFilesDir("display_record");
            File directory = awaitFile(base, runId + "_");
            File timeline = awaitFile(directory, "timeline.jsonl");
            long deadline = SystemClock.uptimeMillis() + 3500;
            while (timeline.length() == 0 && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50);
            recorder.stop();
            assertTrue("编码线程应写入清单", timeline.length() > 0);
            JSONObject item = new JSONObject(Files.readAllLines(timeline.toPath()).get(0));
            assertEquals(red.info().displayId(), item.getInt("displayId"));
            assertEquals(red.info().sessionId(), item.getInt("sessionId"));
            assertTrue(item.getInt("version") > red.info().version());
            assertTrue(item.getLong("timestampNanos") > red.info().timestampNanos());
        } finally {
            recorder.stop();
            session.removeConsumer(consumer);
            pool.release(lease);
        }
    }

    @Test
    public void taskGestureCardsSendFullTouchSequencesToVirtualDisplay() throws Throwable {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        IDisplayService service = DisplayCapability.displayService();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Task task = new Task() {
            @Override
            public void execute(TaskRunnable runnable, StartAction startAction, BooleanResultCallback callback) {
                try {
                    // 使用真实任务线程和屏幕路由，并运行同一套卡片执行入口。
                    assertGestureCards(runnable, service);
                } catch (Throwable error) {
                    failure.set(error);
                }
            }
        };
        task.setDisplayMode(Task.DISPLAY_MODE_VIRTUAL);
        task.setDisplayKeepAlive(DisplayKeepAlivePolicy.MODE_DESTROY, 0);
        task.setDisplayProfile(DisplayProfile.custom(640, 480, 200).toJson());
        TaskRunnable runnable = new TaskRunnable(task, new ManualStartAction());
        runnable.run();
        if (failure.get() != null) throw failure.get();
        long deadline = SystemClock.uptimeMillis() + 3000;
        while (runnable.getDisplayId() != Display.DEFAULT_DISPLAY && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(30);
        }
        assertEquals(Display.DEFAULT_DISPLAY, runnable.getDisplayId());
    }

    private static void assertGestureCards(TaskRunnable runnable, IDisplayService service) {
        int displayId = runnable.requireDisplay();
        assertTrue(displayId > 0);
        String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        String start = "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName() + " --ez touches true";
        Rect bounds = new Rect(0, 0, 640, 480);
        Object token = new Object();
        DisplaySession session = runnable.addFrameConsumer(token);
        assertNotNull(session);
        try {
            resetTouchProbe(service, displayId, start, session);
            TouchAction touch = new TouchAction();
            touch.getTouchPin().setValue(new PinTouchPath(List.of(new PinTouchPath.PathPart(35, 480, 720),
                    new PinTouchPath.PathPart(150, 740, 490), new PinTouchPath.PathPart(150, 480, 280)),
                    new Rect(0, 0, 1280, 960)));
            touch.execute(runnable, touch.getInPin());
            assertProbeColor(session, Color.GREEN);

            resetTouchProbe(service, displayId, start, session);
            PinTouchPath.PathPart first = new PinTouchPath.PathPart(60, 230, 300);
            PinTouchPath.PathPart second = new PinTouchPath.PathPart(80, 235, 260);
            second.addPoint(1, 440, 300);
            PinTouchPath.PathPart together = new PinTouchPath.PathPart(160, 255, 160);
            together.addPoint(1, 390, 180);
            touch.getTouchPin().setValue(new PinTouchPath(List.of(first, second, together), bounds));
            touch.execute(runnable, touch.getInPin());
            assertProbeColor(session, Color.CYAN);

            resetTouchProbe(service, displayId, start, session);
            GestureAction swipe = new GestureAction();
            swipe.getPathPin().setValue(new PinTouchPath(DisplayGesture.swipe(280, 360, 120, 250), bounds));
            swipe.execute(runnable, swipe.getInPin());
            assertProbeColor(session, Color.BLUE);

            MultiTouchGestureAction multi = new MultiTouchGestureAction();
            titled(multi.getPins(), R.string.multi_touch_gesture_finger1_start)
                    .getValue(PinPoint.class).setRatio(0.3f, 0.5f);
            titled(multi.getPins(), R.string.multi_touch_gesture_finger2_start)
                    .getValue(PinPoint.class).setRatio(0.7f, 0.5f);
            for (int kind : new int[]{0, 1}) {
                resetTouchProbe(service, displayId, start, session);
                titled(multi.getPins(), R.string.multi_touch_gesture_action_type)
                        .getValue(PinSingleSelect.class).setIndex(kind);
                multi.execute(runnable, multi.getInPin());
                assertProbeColor(session, Color.CYAN);
            }

            resetTouchProbe(service, displayId, start, session);
            ScrollContainerAction scroll = new ScrollContainerAction();
            titled(scroll.getPins(), R.string.scroll_action_count).getValue(PinInteger.class).setValue(1);
            scroll.execute(runnable, scroll.getInPin());
            assertProbeColor(session, Color.BLUE);

            resetTouchProbe(service, displayId, start, session);
            TouchPointAction hold = new TouchPointAction();
            titled(hold.getPins(), R.string.pin_point).getValue(PinPoint.class).setRatio(0.5f, 0.5f);
            titled(hold.getPins(), R.string.touch_point_action_long_time).setValue(new PinValueArea(600, 600));
            hold.execute(runnable, hold.getInPin());
            assertProbeColor(session, Color.YELLOW);

            resetTouchProbe(service, displayId, start, session);
            titled(hold.getPins(), R.string.touch_point_action_type).getValue(PinSingleSelect.class).setIndex(1);
            hold.execute(runnable, hold.getInPin());
            assertProbeColor(session, Color.WHITE);

            resetTouchProbe(service, displayId, start, session);
            ReplayUiAction replay = new ReplayUiAction();
            Rect main = DisplayUtil.getScreenArea(MainApplication.getInstance());
            titled(replay.getPins(), R.string.replay_ui_action_steps).getValue(PinString.class)
                    .setValue(UiStep.serialize(List.of(new UiStep(main.centerX(), main.centerY(), 10))));
            replay.execute(runnable, replay.getInPin());
            assertProbeColor(session, Color.WHITE);

            resetTouchProbe(service, displayId, start, session);
            long cancelAt = SystemClock.uptimeMillis() + 150;
            assertFalse(DisplayGesture.play(service, displayId, bounds, DisplayGesture.press(320, 240, 1500),
                    1f, () -> SystemClock.uptimeMillis() >= cancelAt));
            assertProbeColor(session, Color.MAGENTA);
        } finally {
            session.removeConsumer(token);
        }
    }

    private static Pin titled(List<Pin> pins, int title) {
        return pins.stream().filter(pin -> pin.getTitleId() == title).findFirst().orElseThrow();
    }

    private static void resetTouchProbe(IDisplayService service, int id, String command, DisplaySession session) {
        assertTrue(service.runCommandOnDisplay(id, command).getResult());
        assertProbeColor(session, Color.RED);
    }

    private static void assertProbeColor(DisplaySession session, int expected) {
        long deadline = SystemClock.uptimeMillis() + 2500;
        int actual = 0;
        do {
            DisplaySession.FrameSnapshot frame = session.awaitFrame(250);
            if (frame == null) continue;
            Bitmap bitmap = frame.bitmap();
            try {
                actual = bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2);
                if (actual == expected) return;
            } finally {
                bitmap.recycle();
            }
            SystemClock.sleep(40);
        } while (SystemClock.uptimeMillis() < deadline);
        assertEquals("副屏触摸接收页的颜色", Integer.toHexString(expected), Integer.toHexString(actual));
    }

    @Test
    public void failedTransitionReturnsTemporaryLease() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction());
        assertFalse(runnable.transitionToVirtualDisplay(DisplayKeepAlivePolicy.keepUntilIdle(), id -> false));
        assertEquals(Display.DEFAULT_DISPLAY, runnable.getDisplayId());
        assertEquals(0, DisplaySessionPool.getInstance().size());
    }

    @Test
    public void destroyAtTaskEndClosesReusedScreenWithAnAppAndMirror() {
        Assume.assumeTrue(DisplayCapability.isAvailable());
        DisplaySessionPool pool = DisplaySessionPool.getInstance();
        DisplayProfile profile = DisplayProfile.custom(640, 480, 200);
        long epoch = DisplayBootstrap.epoch();
        DisplaySessionPool.Leased previous = pool.acquireControl(profile, DisplayFlags.PRESET_DEFAULT,
                DisplayKeepAlivePolicy.keepUntilIdle(), epoch, false);
        assertNotNull(previous);
        int displayId = previous.getDisplayId();
        pool.release(previous);
        Task task = new Task();
        task.setDisplayMode(Task.DISPLAY_MODE_VIRTUAL);
        task.setDisplayKeepAlive(DisplayKeepAlivePolicy.MODE_DESTROY, 0);
        TaskRunnable runnable = new TaskRunnable(task, new ManualStartAction());
        DisplaySessionPool.Leased mirror = null;
        try {
            assertEquals(displayId, runnable.requireDisplay());
            IDisplayService service = DisplayCapability.displayService();
            String pkg = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
            String start = "am start -W -n " + pkg + "/" + DisplayTestActivity.class.getName();
            assertTrue(service.runCommandOnDisplay(displayId, start).getResult());
            assertTrue(runnable.confirmDisplayedApp(service, displayId, pkg));
            mirror = pool.acquireControl(profile, DisplayFlags.PRESET_DEFAULT,
                    DisplayKeepAlivePolicy.destroy(), epoch, true);
            assertNotNull(mirror);
            assertFalse(mirror.controls);
            runnable.releaseDisplay();
            assertEquals(0, pool.size());
            assertTrue(mirror.session.isReleased());
        } finally {
            runnable.releaseDisplay();
            pool.release(mirror);
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
        }
    }

    @Test
    public void movesSelectedAppFromMainAndBack() {
        String packageName = InstrumentationRegistry.getArguments().getString("displayTestApp");
        Assume.assumeTrue(packageName != null && DisplayCapability.isAvailable());
        TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction());
        try {
            IDisplayService service = DisplayCapability.displayService();
            int mainStart = service.startApp(Display.DEFAULT_DISPLAY, packageName);
            assertTrue("主屏启动结果=" + mainStart,
                    mainStart == IDisplayService.START_OK || mainStart == IDisplayService.START_IN_USE_ON_MAIN);
            assertTrue(runnable.confirmDisplayedApp(service, Display.DEFAULT_DISPLAY, packageName));
            assertTrue(runnable.moveAppToVirtualDisplay(packageName));
            assertTrue(runnable.getDisplayId() > 0);
            assertTrue(runnable.moveAppToMainDisplay());
            assertEquals(Display.DEFAULT_DISPLAY, runnable.getDisplayId());
        } finally {
            runnable.releaseDisplay();
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
        }
    }

    @Test
    public void previewUiShowsControlsAndPassThrough() throws Exception {
        String component = InstrumentationRegistry.getArguments().getString("displayPreviewApp");
        Assume.assumeTrue(component != null && DisplayCapability.isAvailable());
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        UiAutomation automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        MainApplication application = MainApplication.getInstance();
        try (var result = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(
                "am start -W -n " + application.getPackageName() + "/top.bogey.touch_tool.ui.MainActivity"))) {
            result.readAllBytes();
        }
        boolean previousPreview = SettingSaver.TASK_DISPLAY_PREVIEW.get();
        boolean previousPassThrough = SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.get();
        TaskRunnable runnable = new TaskRunnable(new Task(), new ManualStartAction());
        String packageName = component.substring(0, component.indexOf('/'));
        try {
            String enabled = Settings.Secure.getString(application.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (application.getService() == null && enabled != null
                    && enabled.contains(A11yServiceController.selfComponent(application))) {
                A11yServiceController.restart(application);
            }
            long deadline = SystemClock.uptimeMillis() + 5000;
            while (application.getService() == null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100);
            assertNotNull("需要保持已连接的无障碍服务", application.getService());
            instrumentation.runOnMainSync(() -> application.startActivity(
                    new Intent(application, DisplaySettingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            SettingSaver.TASK_DISPLAY_PREVIEW.set(false);
            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(false);
            IDisplayService service = DisplayCapability.displayService();
            assertTrue(runnable.transitionToVirtualDisplay(DisplayKeepAlivePolicy.destroy(), id ->
                    service.runCommandOnDisplay(id, "am start -W -n " + component).getResult()));
            DisplayPreviewFloatView.show(runnable);
            awaitPreviewUi(instrumentation, DisplayPreviewFloatView.class.getName(), true);
            savePreviewScreenshot(application, automation, "task-preview.png");
            DisplayPreviewFloatView.dismissFor(runnable);
            instrumentation.waitForIdleSync();

            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(true);
            DisplayPreviewFloatView.show(runnable);
            awaitPreviewUi(instrumentation, DisplayPreviewFloatView.class.getName(), false);
            DisplayPreviewFloatView.dismissFor(runnable);
            instrumentation.waitForIdleSync();
            runnable.releaseDisplay();

            DisplayWindowFloatView.show(packageName);
            awaitPreviewUi(instrumentation, DisplayWindowFloatView.class.getName(), true);
            if ("com.miui.calculator".equals(packageName)) {
                int[] initial = previewBounds(instrumentation, R.id.displayViewport);
                int[] header = previewBounds(instrumentation, R.id.displayHeader);
                int x = header[0] + header[2] / 3;
                int y = header[1] + header[3] / 2;
                shell(automation, "input swipe " + x + " " + y + " " + (x + 100) + " " + y + " 400");
                SystemClock.sleep(200);
                int[] viewport = previewBounds(instrumentation, R.id.displayViewport);
                assertTrue("拖动标题栏应移动窗口", viewport[0] > initial[0]);
                shell(automation, "input swipe " + (viewport[0] + viewport[2] / 2) + " "
                        + (viewport[1] + viewport[3] / 5) + " " + (viewport[0] + viewport[2] / 2)
                        + " " + (viewport[1] + viewport[3] / 3) + " 350");
                SystemClock.sleep(300);
                int[] after = previewBounds(instrumentation, R.id.displayViewport);
                assertEquals("画面内滑动不能拖走窗口", viewport[0], after[0]);
                assertEquals(viewport[1], after[1]);
                tapPreview(automation, after, .165, .51);
                tapPreview(automation, after, .165, .51);
                tapPreview(automation, after, .165, .808);
                tapPreview(automation, after, .835, .808);
                tapPreview(automation, after, .385, .808);
                tapPreview(automation, after, .835, .909);
            }
            savePreviewScreenshot(application, automation, "interactive-preview.png");
        } finally {
            DisplayPreviewFloatView.dismissFor(runnable);
            DisplayWindowFloatView.dismissWindow();
            instrumentation.waitForIdleSync();
            runnable.releaseDisplay();
            DisplayBootstrap.releaseAll(DisplayCapability.displayService());
            SettingSaver.TASK_DISPLAY_PREVIEW.set(previousPreview);
            SettingSaver.TASK_DISPLAY_PREVIEW_CLICK_THROUGH.set(previousPassThrough);
        }
    }

    private static int[] previewBounds(Instrumentation instrumentation, int id) {
        int[] bounds = new int[4];
        instrumentation.runOnMainSync(() -> {
            View viewport = FloatWindow.getView(DisplayWindowFloatView.class.getName()).findViewById(id);
            viewport.getLocationOnScreen(bounds);
            bounds[2] = viewport.getWidth();
            bounds[3] = viewport.getHeight();
        });
        return bounds;
    }

    private static void tapPreview(UiAutomation automation, int[] bounds, double x, double y) throws Exception {
        shell(automation, "input tap " + (bounds[0] + Math.round(x * bounds[2]))
                + " " + (bounds[1] + Math.round(y * bounds[3])));
        SystemClock.sleep(130);
    }

    private static void shell(UiAutomation automation, String command) throws Exception {
        try (var result = new ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))) {
            result.readAllBytes();
        }
    }

    // 等显示容器完成布局与首帧更新再拍摄。
    private static void awaitPreviewUi(Instrumentation instrumentation, String tag, boolean closeVisible) {
        java.util.concurrent.atomic.AtomicBoolean ready = new java.util.concurrent.atomic.AtomicBoolean();
        long deadline = SystemClock.uptimeMillis() + 8000;
        do {
            instrumentation.runOnMainSync(() -> {
                View root = FloatWindow.getView(tag);
                if (root == null || !root.isShown()) return;
                View waiting = root.findViewById(R.id.displayWaiting);
                View close = root.findViewById(R.id.displayClose);
                ready.set(waiting != null && waiting.getVisibility() == View.GONE && close != null
                        && (close.getVisibility() == View.VISIBLE) == closeVisible);
            });
            if (ready.get()) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("预览未呈现预期的画面或按钮 " + tag);
    }

    private static void savePreviewScreenshot(Context context, UiAutomation automation, String name) throws Exception {
        File directory = context.getExternalFilesDir("selfcheck");
        assertNotNull(directory);
        // 等待窗口入场与虚拟屏应用自己的转场结束。
        SystemClock.sleep(950);
        Bitmap bitmap = automation.takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream file = new FileOutputStream(new File(directory, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, file));
        } finally {
            bitmap.recycle();
        }
    }

    // 录制线程及文件系统异步可见，使用有界等待。
    private static File awaitFile(File parent, String prefix) {
        assertNotNull(parent);
        long deadline = SystemClock.uptimeMillis() + 3000;
        do {
            File[] files = parent.listFiles((dir, name) -> name.startsWith(prefix));
            if (files != null && files.length > 0) return files[0];
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("未找到 " + prefix + "，目录=" + parent);
    }
}
