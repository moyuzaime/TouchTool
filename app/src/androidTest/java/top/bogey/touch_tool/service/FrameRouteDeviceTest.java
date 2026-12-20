package top.bogey.touch_tool.service;

import static org.junit.Assert.*;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.Display;

import org.json.JSONObject;
import org.junit.Test;

import top.bogey.touch_tool.perf.Bench;
import top.bogey.touch_tool.service.display.BusinessScreen;
import top.bogey.touch_tool.utils.DisplayUtil;

/** 两个先后创建的私有测试屏只接收本包的受控触点。分段报告采集、识别、换算与交互。 */
public final class FrameRouteDeviceTest {
    @Test public void privateDisplays() throws Exception {
        Bench.require("r20");
        Bench.foreground(false);
        System.loadLibrary("native");
        int previous = Display.DEFAULT_DISPLAY;
        for (int route = 0; route < 2; route++) {
            try (BusinessScreen screen = BusinessScreen.open()) {
                int id = screen.displayId();
                assertTrue(id > Display.DEFAULT_DISPLAY);
                assertNotEquals(previous, id);
                previous = id;
                Bitmap template = BusinessScreen.template();
                try {
                    for (int step = 0; step < 4; step++) sample(screen, template, route, step);
                } finally {
                    template.recycle();
                }
            }
        }
    }

    // 命中页要求模板和颜色均命中，未命中页二者均为空。切页后强制重新取帧。
    private void sample(BusinessScreen screen, Bitmap template, int route, int step) throws Exception {
        assertEquals(step, screen.sequence());
        long begin = System.nanoTime();
        Bitmap pixels = screen.capture();
        long captured = System.nanoTime(), matched, checked;
        boolean hit = screen.hit();
        try (ScreenFrame lease = ScreenFrame.owned(pixels); ScreenFrame reader = lease.retain()) {
            assertSame(pixels, reader.bitmap());
            assertEquals(lease.version(), reader.version());
            Rect found = DisplayUtil.matchTemplate(pixels, template, BusinessScreen.imageArea(), 90);
            var colors = DisplayUtil.matchColor(reader.bitmap(), BusinessScreen.COLOR, BusinessScreen.colorArea(), 100);
            matched = System.nanoTime();
            assertEquals(hit ? BusinessScreen.target() : null, found);
            assertEquals(hit, colors != null && !colors.isEmpty());
            if (hit) {
                assertEquals(1, colors.size());
                assertTrue(colors.get(0).contains(360, 700));
                assertEquals(360, found.centerX());
                assertEquals(440, found.centerY());
                assertEquals(BusinessScreen.COLOR, pixels.getPixel(360, 700));
            }
            assertFalse(template.isRecycled());
            assertEquals(BusinessScreen.WIDTH, pixels.getWidth());
            assertEquals(BusinessScreen.HEIGHT, pixels.getHeight());
            checked = System.nanoTime();
        }
        assertTrue(pixels.isRecycled());
        long input = System.nanoTime();
        top.bogey.touch_tool.service.display.DisplaySession.beforeGesture(screen.displayId());
        screen.advance(hit);
        long end = System.nanoTime();
        assertEquals(step + 1, screen.sequence());
        Bench.emit(new JSONObject().put("kind", "frameRoute").put("route", route)
                .put("display", screen.displayId()).put("sequence", step).put("hit", hit)
                .put("captureNs", captured - begin).put("recognizeNs", matched - captured)
                .put("coordinatesNs", checked - matched).put("releaseNs", input - checked)
                .put("gestureAndFrameNs", end - input));
    }
}
