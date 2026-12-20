package top.bogey.touch_tool.service.display;

import android.graphics.Bitmap;
import android.graphics.Color;

import org.junit.Test;

import top.bogey.touch_tool.perf.Bench;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** 长测前独立确认私有屏能接收两类定向输入，截图与接收端同步。 */
public final class BusinessScreenDeviceTest {
    @Test public void tapAndSwipe() throws Exception {
        Bench.require("businessScreen");
        Bench.foreground(false);
        try (BusinessScreen screen = BusinessScreen.open()) {
            assertTrue(screen.displayId() > 0);
            for (int sequence = 0; sequence <= 2; sequence++) {
                assertEquals(sequence, screen.sequence());
                boolean hit = sequence != 1;
                assertEquals(hit, screen.hit());
                Bitmap frame = screen.capture();
                try {
                    assertEquals(hit ? BusinessScreen.COLOR : Color.WHITE, frame.getPixel(360, 700));
                    assertEquals(hit ? Color.BLUE : Color.WHITE, frame.getPixel(346, 426));
                } finally {
                    frame.recycle();
                }
                if (sequence < 2) screen.advance(hit);
            }
        }
    }
}
