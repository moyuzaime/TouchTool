package top.bogey.touch_tool.service;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.image.FindColorsAction;
import top.bogey.touch_tool.bean.action.image.GetColorAction;
import top.bogey.touch_tool.bean.action.image.IsColorExistAction;
import top.bogey.touch_tool.bean.action.image.TouchColorAction;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.variable.GetVariableAction;
import top.bogey.touch_tool.bean.pin.Pin;
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean;
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinInteger;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint;
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.bean.task.Variable;
import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.utils.DisplayUtil;

import static org.junit.Assert.*;

/** 只读合成图片。每次取帧都提供独立副本，模拟副屏手势在运行替身内截获。 */
public final class ColorFrameDeviceTest {
    private static final int WIDTH = 192, HEIGHT = 144, DISPLAY = 0x70001234;
    private static final int HALF_RED = 0x80ff0000;
    private Bitmap source;
    private List<Rect> expected;

    // 大小不同的两个绿块用于验证面积排序。第三个太小，必须被原生轮廓过滤。
    @Before public void prepare() {
        Bench.require("r20");
        System.loadLibrary("native");
        assertNull(MainApplication.getInstance().getService());
        Bitmap work = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        try {
            work.eraseColor(Color.BLACK);
            Canvas canvas = new Canvas(work);
            Paint green = new Paint();
            green.setColor(Color.GREEN);
            canvas.drawRect(20, 18, 84, 70, green);
            canvas.drawRect(116, 76, 158, 108, green);
            canvas.drawRect(175, 132, 181, 138, green);
            work.setPixel(1, 1, HALF_RED);
            work.setPixel(2, 1, Color.TRANSPARENT);
            source = work.copy(Bitmap.Config.ARGB_8888, false);
        } finally {
            work.recycle();
        }
        expected = DisplayUtil.matchColor(source, Color.GREEN, null, 100);
        assertNotNull(expected);
        assertEquals(2, expected.size());
        assertEquals(52, expected.get(0).centerX());
        assertEquals(44, expected.get(0).centerY());
        assertEquals(137, expected.get(1).centerX());
        assertEquals(92, expected.get(1).centerY());
        assertTrue(area(expected.get(0)) > area(expected.get(1)));
    }

    @After public void cleanup() {
        if (source == null) return;
        try {
            assertFalse(source.isRecycled());
            assertEquals(HALF_RED, source.getPixel(1, 1));
            assertEquals(Color.GREEN, source.getPixel(52, 44));
            assertEquals(expected, DisplayUtil.matchColor(source, Color.GREEN, null, 100));
        } finally {
            source.recycle();
        }
    }

    private static int area(Rect r) { return r.width() * r.height(); }

    private static PinColor template(int color, int min, int max) {
        return new PinColor(new PinColor.ColorInfo(color, min, max));
    }

    private record Press(int x, int y, int duration) {}

    private static final class Probe extends TaskRunnable {
        final Bitmap original;
        final List<Press> gestures = new ArrayList<>();
        int display = DISPLAY, captures, totalPresses, releasedCount;
        boolean moveOnCapture, moveAfterPress, missing;
        Bitmap last;

        Probe(Bitmap image) {
            super(new Task(), new ManualStartAction());
            original = image;
            getTask().addAction(getStartAction());
            pushStack(getTask(), getStartAction());
        }

        @Override public int getDisplayId() { return display; }
        @Override public int requireDisplay() { return display; }
        @Override public Bitmap tryGetScreenShot() { throw new AssertionError("意外请求旧截图"); }

        @Override public ScreenFrame acquireVisionFrame() {
            released();
            captures++;
            last = missing ? null : original.copy(Bitmap.Config.ARGB_8888, false);
            if (moveOnCapture) display++;
            return ScreenFrame.owned(last);
        }

        // 所有点击只检查参数并入内存，绝不调用系统手势服务或真实显示通道。
        @Override public boolean playDisplayGesture(int target, List<PinTouchPath.PathPart> parts, float speed) {
            released();
            assertEquals(DISPLAY, target);
            assertEquals(display, target);
            assertEquals(1, parts.size());
            assertEquals(1f, speed, 0f);
            var part = parts.get(0);
            var point = part.getPoint(0);
            totalPresses++;
            gestures.add(new Press(point.x, point.y, part.getTime()));
            if (moveAfterPress) display++;
            return true;
        }

        void released() {
            if (last != null) {
                assertTrue("上次截图未归还", last.isRecycled());
                releasedCount++;
                last = null;
            }
            assertFalse(original.isRecycled());
        }

        // 通过变量读取让动作真正走图片输入连线。原图只由测试夹具回收。
        void link(Action action, int input) {
            PinImage image = new PinImage();
            image.setImage(original);
            Variable variable = new Variable(image);
            GetVariableAction read = new GetVariableAction(variable);
            getTask().addVariable(variable);
            getTask().addAction(read);
            getTask().addAction(action);
            read.getPins().get(0).mutualAddLink(getTask(), action.getPins().get(input));
        }
    }

    // 由真实输出针脚执行重置与计算。有效黑色像素与越界后的默认黑色通过面积上限区分。
    private static void pixel(Probe run, GetColorAction action, int x, int y, Integer expected) {
        action.getPins().get(1).setValue(new PinPoint(x, y));
        PinColor result = action.getPinValue(run, action.getPins().get(2));
        assertEquals(expected == null ? Color.BLACK : expected.intValue(), result.getValue().getColor());
        assertEquals(0, result.getValue().getMinArea());
        assertEquals(expected == null ? 0 : Integer.MAX_VALUE, result.getValue().getMaxArea());
        run.released();
    }

    @Test public void pixelAlphaAndBounds() throws Exception {
        for (boolean linked : new boolean[]{false, true}) {
            Probe run = new Probe(source);
            GetColorAction action = new GetColorAction();
            if (linked) run.link(action, 0);
            pixel(run, action, 52, 44, Color.GREEN);
            pixel(run, action, -1, 0, null);
            pixel(run, action, 1, 1, HALF_RED);
            pixel(run, action, WIDTH, HEIGHT - 1, null);
            pixel(run, action, 2, 1, Color.TRANSPARENT);
            pixel(run, action, WIDTH - 1, HEIGHT, null);
            pixel(run, action, WIDTH - 1, HEIGHT - 1, Color.BLACK);
            pixel(run, action, 0, -1, null);
            if (!linked) {
                run.missing = true;
                pixel(run, action, 52, 44, null);
            }
            assertEquals(linked ? 0 : 9, run.captures);
            emit("pixel", linked, run);
        }
    }

    private static void exists(Probe run, IsColorExistAction action, int color, boolean hit) {
        action.getPins().get(1).setValue(template(color, 0, Integer.MAX_VALUE));
        action.getPins().get(2).setValue(new PinInteger(100));
        PinBoolean result = action.getPinValue(run, action.getPins().get(3));
        assertEquals(hit, result.getValue());
        run.released();
    }

    // 连续复用同一张卡，约束旧列表和首个区域都不能残留。
    private static void find(Probe run, FindColorsAction action, int color, int min, int max, List<Rect> expected) {
        List<Pin> pins = action.getPins();
        pins.get(6).setValue(template(color, min, max));
        pins.get(7).setValue(new PinInteger(100));
        assertEquals(!expected.isEmpty(), action.find(run));
        PinList hits = pins.get(8).getValue();
        assertEquals(expected.size(), hits.size());
        for (int i = 0; i < hits.size(); i++) assertEquals(expected.get(i), ((PinArea) hits.get(i)).getValue());
        assertEquals(expected.isEmpty() ? null : expected.get(0), pins.get(9).getValue(PinArea.class).getRegionOrNull());
        run.released();
    }

    @Test public void matchAndRetry() throws Exception {
        for (boolean linked : new boolean[]{false, true}) {
            Probe run = new Probe(source);
            IsColorExistAction check = new IsColorExistAction();
            FindColorsAction find = new FindColorsAction();
            if (linked) {
                run.link(check, 0);
                run.link(find, 5);
            }
            exists(run, check, Color.GREEN, true);
            exists(run, check, Color.BLUE, false);
            // 找色以 RGB 为目标，目标色透明度不参与 HSV 距离。
            exists(run, check, 0x0000ff00, true);
            find(run, find, Color.GREEN, 0, Integer.MAX_VALUE, expected);
            int small = area(expected.get(1));
            find(run, find, Color.GREEN, small, small, List.of(expected.get(1)));
            find(run, find, Color.GREEN, 0, small - 1, List.of());
            find(run, find, Color.BLUE, 0, Integer.MAX_VALUE, List.of());
            if (!linked) {
                run.missing = true;
                exists(run, check, Color.GREEN, false);
                find(run, find, Color.GREEN, 0, Integer.MAX_VALUE, List.of());
            }
            assertEquals(linked ? 0 : 9, run.captures);
            emit("match", linked, run);
        }
    }

    // 共享主屏旧帧仍有读者时不得提前回收，正常匹配及模板异常都必须释放各自的租约。
    @Test public void cachedReaderSurvivesReplacement() throws Exception {
        ScreenFrame.Cache cache = new ScreenFrame.Cache(ScreenFrame.Channel.PROJECTION);
        Bitmap old = source.copy(Bitmap.Config.ARGB_8888, false);
        int[] acquisitions = {0};
        TaskRunnable reader = new TaskRunnable(new Task(), new ManualStartAction()) {
            @Override public int getDisplayId() { return DISPLAY; }
            @Override public int requireDisplay() { return DISPLAY; }
            @Override public Bitmap tryGetScreenShot() { throw new AssertionError("意外请求旧截图"); }

            @Override public ScreenFrame acquireVisionFrame() {
                acquisitions[0]++;
                return cache.acquire();
            }
        };
        try (ScreenFrame other = cache.publish(old)) {
            try {
                IsColorExistAction check = new IsColorExistAction();
                check.getPins().get(1).setValue(template(Color.GREEN, 0, Integer.MAX_VALUE));
                PinBoolean hit = check.getPinValue(reader, check.getPins().get(3));
                assertTrue(hit.getValue());
                assertEquals(1, acquisitions[0]);
                check.getPins().get(1).setValue(new PinColor() {
                    @Override public PinColor copy() { return this; }
                    @Override public ColorInfo getValue() { throw new IllegalStateException("R20 颜色读取失败"); }
                });
                try {
                    check.getPinValue(reader, check.getPins().get(3));
                    fail("测试针脚未触发异常");
                } catch (IllegalStateException failure) {
                    assertEquals("R20 颜色读取失败", failure.getMessage());
                }
            } finally {
                cache.clear();
            }
            assertSame(old, other.bitmap());
            assertEquals(Color.GREEN, old.getPixel(52, 44));
        }
        assertTrue(old.isRecycled());
        Bench.emit(new JSONObject().put("kind", "colorFrame").put("case", "cached")
                .put("captures", acquisitions[0]).put("recycled", true));
    }

    // 截取控制流出口，避免创建任何真实后续动作。
    private static final class Click extends TouchColorAction {
        Pin exit;

        @Override public void executeNext(TaskRunnable run, Pin pin) {
            assertNull(exit);
            exit = pin;
        }
    }

    private static void click(Probe run, Rect crop, boolean all, int min, int max, int duration, Press... expected) {
        Click action = new Click();
        List<Pin> pins = action.getPins();
        pins.get(2).setValue(template(Color.GREEN, min, max));
        pins.get(3).setValue(new PinInteger(100));
        if (crop != null) pins.get(4).setValue(new PinArea(crop));
        pins.get(7).setValue(new PinBoolean(all));
        pins.get(8).setValue(new PinInteger(0));
        pins.get(9).setValue(new PinValueArea(duration, duration));
        int before = run.captures;
        run.gestures.clear();
        action.execute(run, action.getInPin());
        run.released();
        assertEquals(before + 1, run.captures);
        assertEquals(List.of(expected), run.gestures);
        if (!run.moveOnCapture && !run.moveAfterPress)
            assertSame(expected.length == 0 ? pins.get(10) : action.getOutPin(), action.exit);
    }

    @Test public void cropAndMockedClicks() throws Exception {
        // 不可变图整图裁剪可能原样返回源对象，不能提前回收。
        Rect whole = new Rect(0, 0, WIDTH, HEIGHT);
        assertEquals(expected, DisplayUtil.matchColor(source, Color.GREEN, whole, 100));
        assertFalse(source.isRecycled());
        Probe run = new Probe(source);
        Press first = new Press(52, 44, 50), second = new Press(137, 92, 50);
        click(run, whole, false, 0, Integer.MAX_VALUE, 0, first);
        click(run, null, true, 0, Integer.MAX_VALUE, 0, first, second);
        click(run, null, true, area(expected.get(1)), area(expected.get(1)), 0, second);
        click(run, null, false, 0, 100, 0);
        click(run, new Rect(100, 65, 170, 120), false, 0, Integer.MAX_VALUE, 0, second);
        click(run, new Rect(40, 30, 70, 58), false, 0, Integer.MAX_VALUE, 210, new Press(55, 44, 210));
        click(run, new Rect(-15, -7, 92, 76), false, 0, Integer.MAX_VALUE, 0, first);
        click(run, new Rect(100, 65, 400, 300), false, 0, Integer.MAX_VALUE, 0, second);
        click(run, new Rect(200, 160, 280, 210), false, 0, Integer.MAX_VALUE, 0);
        run.missing = true;
        click(run, null, false, 0, Integer.MAX_VALUE, 0);
        emit("clip", false, run);
    }

    @Test public void screenChangesDiscardPendingPresses() throws Exception {
        Probe changed = new Probe(source);
        changed.moveOnCapture = true;
        click(changed, null, false, 0, Integer.MAX_VALUE, 0);
        emit("moveOnCapture", false, changed);
        Probe between = new Probe(source);
        between.moveAfterPress = true;
        click(between, null, true, 0, Integer.MAX_VALUE, 0, new Press(52, 44, 50));
        emit("moveAfterPress", false, between);
    }

    private static void emit(String name, boolean linked, Probe run) throws Exception {
        Bench.emit(new JSONObject().put("kind", "colorFrame").put("case", name)
                .put("linked", linked).put("captures", run.captures)
                .put("mockPresses", run.totalPresses).put("ownedReleased", run.releasedCount)
                .put("sourceReadable", !run.original.isRecycled()));
    }
}
