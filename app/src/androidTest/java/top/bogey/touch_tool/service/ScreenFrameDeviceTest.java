package top.bogey.touch_tool.service;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Rect;
import android.view.Display;
import android.view.MotionEvent;
import android.view.Surface;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.image.GetImageAction;
import top.bogey.touch_tool.bean.action.image.ParseBarcodeAction;
import top.bogey.touch_tool.bean.action.image.YoloDetectAction;
import top.bogey.touch_tool.bean.action.logic.WaitScreenChangeAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.other.ScreenInfo;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinObject;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.display.DisplayGesture;
import top.bogey.touch_tool.service.display.DisplaySession;
import top.bogey.touch_tool.service.display.IDisplayService;

import static org.junit.Assert.*;

/** 合成帧通过真实缓存和运行路由，不发起系统截图或实际建屏。 */
public final class ScreenFrameDeviceTest {
    @Before public void setup() {
        Bench.require("r20");
        assertNull(MainApplication.getInstance().getService());
    }

    private static Bitmap solid(int color) {
        Bitmap image = Bitmap.createBitmap(48, 72, Bitmap.Config.ARGB_8888);
        image.eraseColor(color);
        return image;
    }

    private static Task mainTask() {
        Task task = new Task();
        task.setDisplayMode(Task.DISPLAY_MODE_MAIN);
        return task;
    }

    // 仅测试包可构造指定帧元数据，供 OCR 的命中和失效测试共用。
    public static ScreenFrame virtual(Bitmap bitmap, int session, int version, int rotation) {
        return ScreenFrame.owned(bitmap, new DisplaySession.FrameInfo(session, 37, version,
                7000000, 23456, 7, rotation));
    }

    @Test public void virtualSnapshotTransfersOnlyToSoleOwner() {
        Bitmap original = solid(Color.GREEN);
        try (ScreenFrame lease = virtual(original, 19, 55, 2)) {
            assertEquals(37, lease.displayId());
            assertEquals(2, lease.rotation());
            assertEquals(55, lease.version());
            assertEquals(7, lease.startedAt());
            assertEquals(Bitmap.Config.ARGB_8888, lease.format());
            assertEquals(ScreenFrame.Channel.VIRTUAL, lease.channel());
            try (ScreenFrame other = lease.retain()) {
                Bitmap copy = lease.takeBitmap();
                assertNotSame(original, copy);
                copy.recycle();
                assertFalse(original.isRecycled());
                assertTrue(lease.sameSource(other));
            }
            assertSame(original, lease.takeBitmap(new Rect(-4, -8, 54, 96)));
            assertThrows(IllegalStateException.class, lease::retain);
            assertThrows(IllegalStateException.class, lease::takeBitmap);
        }
        assertFalse(original.isRecycled());
        original.recycle();
    }

    @Test public void readerSurvivesReplacementAndLateCompletion() throws Exception {
        var cache = new ScreenFrame.Cache(ScreenFrame.Channel.ACCESSIBILITY);
        Bitmap original = solid(Color.BLUE);
        Bitmap replacement = solid(Color.RED);
        Bitmap late = solid(Color.BLACK);
        var release = new CountDownLatch(1);
        try (ScreenFrame initial = cache.publish(original, 100, 1)) {
            ScreenFrame reader = initial.retain();
            var worker = new FutureTask<>(() -> {
                try (reader) {
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                    return reader.bitmap().getPixel(0, 0);
                }
            });
            new Thread(worker, "R20-cache-reader").start();
            initial.close();
            try (ScreenFrame current = cache.publish(replacement, 300, 1);
                 ScreenFrame fallback = cache.publish(late, 200, 1)) {
                assertTrue(late.isRecycled());
                assertSame(replacement, fallback.bitmap());
                assertEquals(current.version(), fallback.version());
                assertEquals(300, fallback.startedAt());
                assertEquals(1, fallback.rotation());
                assertFalse(original.isRecycled());
                cache.clear();
            }
            assertTrue(replacement.isRecycled());
            release.countDown();
            assertEquals(Color.BLUE, (int) worker.get(5, TimeUnit.SECONDS));
            assertTrue(original.isRecycled());
        } finally {
            release.countDown();
            cache.clear();
        }
    }

    // 替身只提供缓存和方向，不登录无障碍通道。
    private static final class Host extends MainAccessibilityService {
        final ScreenFrame.Cache cache = new ScreenFrame.Cache(ScreenFrame.Channel.PROJECTION);
        int rotation;
        boolean invalidateOnCapture;
        @Override int screenRotation() { return rotation; }
        @Override public boolean isCaptureEnabled() { return false; }
        @Override public ScreenFrame acquireScreenFrame() {
            ScreenFrame frame = cache.acquire();
            if (invalidateOnCapture) {
                invalidateFrames();
                cache.clear();
            }
            return frame;
        }
    }

    private static Host host() {
        Host[] slot = new Host[1];
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> slot[0] = new Host());
        return slot[0];
    }

    @Test public void releasedMetadataRejectsRotationSourceChangeAndReusedDisplayId() {
        MainApplication app = MainApplication.getInstance();
        Host host = host();
        TaskRunnable root = new TaskRunnable(mainTask(), null);
        TaskRunnable branch = new TaskRunnable(mainTask(), null);
        branch.setRoot(root);
        Bitmap source = solid(Color.BLUE);
        host.cache.publish(source, 100, 0).close();
        app.setService(host);
        try {
            ScreenFrame first = branch.acquireVisionFrame();
            first.close();
            assertTrue(first.isCurrent(branch));
            assertTrue(first.isCurrent(root));
            assertFalse(first.isCurrent(new TaskRunnable(mainTask(), null)));
            host.rotation = 1;
            assertFalse(first.isCurrent(branch));
            try (ScreenFrame stale = root.acquireVisionFrame()) {
                assertNull(stale.bitmap());
            }
            host.rotation = 0;
            host.invalidateFrames();
            assertFalse(first.isCurrent(root));
            try (ScreenFrame second = root.acquireVisionFrame()) {
                assertFalse(first.sameSource(second));
                assertEquals(Display.DEFAULT_DISPLAY, second.displayId());
                assertTrue(second.isCurrent(branch));
                root.releaseDisplay();
                assertFalse(second.isCurrent(branch));
            }
            host.invalidateOnCapture = true;
            try (ScreenFrame late = root.acquireVisionFrame()) {
                assertNull(late.bitmap());
            }
            assertTrue(source.isRecycled());
        } finally {
            app.setService(null);
            host.cache.clear();
        }
    }

    @Test public void mainRefreshRejectsLateSuccessWithoutRevokingInUsePixelsOrRoute() {
        Host host = host();
        Object route = host.screenSource();
        long earlier = host.captureGeneration();
        Bitmap original = solid(Color.GREEN);
        Bitmap late = solid(Color.BLUE);
        Bitmap current = solid(Color.RED);
        try (ScreenFrame old = host.publishScreenshot(original, earlier, 100, 0)) {
            try (ScreenFrame fallback = host.getScreenShotFallback()) {
                assertSame(original, fallback.bitmap());
                assertEquals(old.version(), fallback.version());
            }
            host.refreshFrames();
            assertSame(route, host.screenSource());
            assertNotEquals(earlier, host.captureGeneration());
            assertEquals(Color.GREEN, old.bitmap().getPixel(0, 0));
            try (ScreenFrame reject = host.publishScreenshot(late, earlier, 101, 0);
                 ScreenFrame empty = host.getScreenShotFallback()) {
                assertTrue(late.isRecycled());
                assertNull(reject.bitmap());
                assertNull(empty.bitmap());
            }
            try (ScreenFrame fresh = host.publishScreenshot(current, host.captureGeneration(), 102, 0);
                 ScreenFrame fallback = host.getScreenShotFallback()) {
                assertSame(current, fallback.bitmap());
                assertTrue(fresh.version() > old.version());
                assertEquals(fresh.version(), fallback.version());
                assertEquals(102, fallback.startedAt());
            }
        } finally {
            host.invalidateFrames();
        }
        assertTrue(current.isRecycled());
        assertTrue(original.isRecycled());
    }

    private static void draw(Surface surface, int color) {
        Canvas canvas = surface.lockCanvas(null);
        try { canvas.drawColor(color); }
        finally { surface.unlockCanvasAndPost(canvas); }
    }

    // 真实 ImageReader 收帧，显示服务与触摸接收端全部在测试进程内，不创建系统副屏。
    @Test public void virtualTouchExcludesPendingImageAndReusesFirstNewStaticFrame() {
        int display = 0x70001903;
        Surface[] surface = new Surface[1];
        int[] taps = {0};
        IDisplayService fake = (IDisplayService) java.lang.reflect.Proxy.newProxyInstance(
                IDisplayService.class.getClassLoader(), new Class<?>[]{IDisplayService.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "createDisplayEx", "createDisplay" -> {
                        surface[0] = (Surface) args[0];
                        yield display;
                    }
                    case "injectTouchEvent" -> {
                        assertEquals(display, args[0]);
                        if (((MotionEvent) args[1]).getAction() == MotionEvent.ACTION_DOWN) taps[0]++;
                        yield true;
                    }
                    case "getDisplayFlags", "getDisplayImePolicy", "releaseAllDisplays" -> 0;
                    case "releaseDisplay" -> null;
                    default -> throw new AssertionError(method.getName());
                });
        DisplaySession session = DisplaySession.create(fake, 320, 240, 160);
        try {
            session.addConsumer(this);
            draw(surface[0], Color.RED);
            DisplaySession.FrameSnapshot old = session.awaitTaskFrame(1000);
            assertNotNull(old);
            old.bitmap().recycle();
            Rect bounds = new Rect(0, 0, 320, 240);
            var press = DisplayGesture.press(30, 20, 1);
            assertFalse(DisplayGesture.play(fake, display, bounds, press, 1, () -> true));
            DisplaySession.beforeGesture(display + 1);
            assertTrue(session.acceptsTaskFrame(old.info()));
            // 点击前排队的蓝色画面无论是否已解码，均不得作为点击后的新帧返回。
            draw(surface[0], Color.BLUE);
            assertTrue(DisplayGesture.play(fake, display, bounds, press, 1, () -> false));
            assertEquals(1, taps[0]);
            assertFalse(session.acceptsTaskFrame(old.info()));
            assertNull(session.awaitTaskFrame(0));
            assertNull(session.awaitTaskFrame(5));
            var preview = session.awaitFrame(100);
            assertNotNull(preview);
            assertEquals(Color.BLUE, preview.bitmap().getPixel(10, 10));
            preview.bitmap().recycle();
            draw(surface[0], Color.GREEN);
            var fresh = session.awaitTaskFrame(1000);
            assertNotNull(fresh);
            assertTrue(session.acceptsTaskFrame(fresh.info()));
            assertTrue(fresh.info().version() > preview.info().version());
            assertEquals(Color.GREEN, fresh.bitmap().getPixel(10, 10));
            fresh.bitmap().recycle();
            var same = session.awaitTaskFrame(0);
            assertNotNull(same);
            assertEquals(fresh.info(), same.info());
            assertEquals(Color.GREEN, same.bitmap().getPixel(10, 10));
            same.bitmap().recycle();
        } finally {
            session.removeConsumer(this);
            session.release();
        }
    }

    @Test public void pickerLegacyAndImageOutputsKeepOnlyRequestedPixels() {
        MainApplication app = MainApplication.getInstance();
        Host host = host();
        Bitmap source = solid(Color.GREEN);
        source.setPixel(0, 3, Color.BLUE);
        host.cache.publish(source, 100, 0).close();
        Bitmap full = new ScreenInfo(host).getScreenShot();
        Bitmap crop = new ScreenInfo(host, new Rect(-5, 3, 12, 28)).getScreenShot();
        assertNotSame(source, full);
        assertTrue(full.sameAs(source));
        assertNull(host.tryGetScreenShot(new Rect(4, 2, 4, 11)));
        assertNull(host.tryGetScreenShot(new Rect(-10, -5, -2, 0)));
        app.setService(host);
        try {
            TaskRunnable run = new TaskRunnable(mainTask(), new ManualStartAction());
            run.setDebug(false);
            run.getTask().addAction(run.getStartAction());
            run.pushStack(run.getTask(), run.getStartAction());
            Bitmap legacy = run.tryGetScreenShot();
            assertNotSame(source, legacy);
            assertTrue(legacy.sameAs(source));
            legacy.recycle();
            assertFalse(source.isRecycled());
            GetImageAction action = new GetImageAction();
            run.getTask().addAction(action);
            action.getPins().stream().filter(p -> p.getTitleId() == R.string.pin_area).findFirst().orElseThrow()
                    .setValue(new PinArea(new Rect(-5, 3, 12, 28)));
            action.execute(run, action.getInPin());
            Bitmap output = action.getPins().stream().filter(p -> p.getTitleId() == R.string.pin_image)
                    .findFirst().orElseThrow().getValue(PinImage.class).getImage();
            Point offset = action.getPins().stream().filter(p -> p.getTitleId() == R.string.pin_point)
                    .findFirst().orElseThrow().getValue(PinPoint.class).getValue();
            host.cache.clear();
            assertTrue(source.isRecycled());
            assertEquals(Color.BLUE, full.getPixel(0, 3));
            assertEquals(new Point(0, 3), offset);
            assertEquals(12, output.getWidth());
            assertEquals(25, output.getHeight());
            assertEquals(Color.BLUE, output.getPixel(0, 0));
            assertTrue(crop.sameAs(output));
            output.recycle();
            assertNull(run.tryGetScreenShot());
            assertNull(host.tryGetScreenShot());
        } finally {
            app.setService(null);
            host.cache.clear();
            full.recycle();
            crop.recycle();
        }
    }

    @Test public void detectorClosesWhenPinEvaluationFailsAndBarcodeRejectsEmptyImage() {
        Bitmap image = solid(Color.RED);
        int[] captures = {0}, exits = {0};
        TaskRunnable run = new TaskRunnable(mainTask(), null) {
            @Override public ScreenFrame acquireVisionFrame() {
                return ScreenFrame.owned(++captures[0] == 1 ? image : null);
            }
            @Override public void addLog(String text) { assertTrue(text, text.contains("图片为空")); }
            @Override public Bitmap tryGetScreenShot() { throw new AssertionError("不应复制整屏"); }
        };
        YoloDetectAction detect = new YoloDetectAction() {
            @Override public <T extends PinObject> T getPinValue(TaskRunnable task, Pin pin) {
                if (pin.getTitleId() == R.string.yolo_detect_action_model) {
                    assertFalse(image.isRecycled());
                    throw new IllegalStateException("模型输入异常");
                }
                return super.getPinValue(task, pin);
            }
        };
        assertEquals("模型输入异常", assertThrows(IllegalStateException.class,
                () -> detect.execute(run, detect.getInPin())).getMessage());
        assertTrue(image.isRecycled());
        ParseBarcodeAction barcode = new ParseBarcodeAction() {
            @Override public void executeNext(TaskRunnable task, Pin pin) {
                exits[0]++;
                assertSame(getOutPin(), pin);
            }
        };
        barcode.execute(run, barcode.getInPin());
        assertFalse(barcode.getPins().stream().filter(p -> p.getTitleId() == R.string.parse_barcode_action_success)
                .findFirst().orElseThrow().getValue(PinBoolean.class).getValue());
        assertEquals(2, captures[0]);
        assertEquals(1, exits[0]);
    }

    // 同一屏号、同样尺寸，先换会话再换方向。前两次颜色变化只是基准变动。
    @Test public void waitResetsBaselineAndClosesBothFramesBeforeNext() {
        Bitmap[] samples = {solid(Color.BLACK), solid(Color.WHITE), solid(Color.BLACK), solid(Color.WHITE)};
        int[] reads = {0};
        TaskRunnable run = new TaskRunnable(mainTask(), null) {
            @Override public ScreenFrame acquireVisionFrame() {
                int i = reads[0]++;
                if (i > 0) assertFalse(samples[i - 1].isRecycled());
                if (i > 1) assertTrue(samples[i - 2].isRecycled());
                return virtual(samples[i], i == 0 ? 1 : 2, i + 1, i < 2 ? 0 : 2);
            }
            @Override public void sleep(long millis) { assertEquals(200, millis); }
            @Override public void addLog(String text) { assertTrue(text, text.contains("已达成")); }
        };
        int[] exits = {0};
        WaitScreenChangeAction wait = new WaitScreenChangeAction() {
            @Override public void executeNext(TaskRunnable task, Pin output) {
                exits[0]++;
                assertSame(getOutPin(), output);
                for (Bitmap sample : samples) assertTrue(sample.isRecycled());
            }
        };
        wait.execute(run, wait.getInPin());
        assertEquals(4, reads[0]);
        assertEquals(1, exits[0]);
    }

    @Test public void waitReleasesBaselineOnCaptureFailureAndStop() {
        for (boolean stop : new boolean[]{false, true}) {
            Bitmap image = solid(Color.RED);
            TaskRunnable run = new TaskRunnable(mainTask(), null) {
                boolean read;
                @Override public ScreenFrame acquireVisionFrame() {
                    if (read) throw new IllegalStateException("取帧异常");
                    read = true;
                    return ScreenFrame.owned(image);
                }
                @Override public void sleep(long millis) { if (stop) stop(); }
                @Override public void addLog(String text) { assertTrue(text, text.contains("超时")); }
            };
            WaitScreenChangeAction wait = new WaitScreenChangeAction();
            if (stop) wait.execute(run, wait.getInPin());
            else assertEquals("取帧异常", assertThrows(IllegalStateException.class,
                    () -> wait.execute(run, wait.getInPin())).getMessage());
            assertTrue(image.isRecycled());
        }
    }
}
