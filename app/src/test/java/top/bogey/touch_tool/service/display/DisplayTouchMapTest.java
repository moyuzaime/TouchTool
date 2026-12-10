package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 悬浮窗坐标 → 虚拟屏坐标反算：按比例映射并夹紧边界（窗口化预览与悬停点击共用）
public class DisplayTouchMapTest {
    @Test
    public void mapsProportionally() {
        assertArrayEquals(new int[]{0, 0},
                DisplayTouchMap.map(0, 0, 300, 400, 1200, 1600));
        assertArrayEquals(new int[]{600, 800},
                DisplayTouchMap.map(150, 200, 300, 400, 1200, 1600));
        assertArrayEquals(new int[]{1199, 1599},
                DisplayTouchMap.map(300, 400, 300, 400, 1200, 1600));
    }

    @Test
    public void clampsOutOfRangeAndInvalidSize() {
        int[] beyond = DisplayTouchMap.map(999, -5, 300, 400, 1200, 1600);
        assertEquals(1199, beyond[0]);
        assertEquals(0, beyond[1]);
        assertArrayEquals(new int[]{0, 0},
                DisplayTouchMap.map(10, 10, 0, 0, 1200, 1600));
    }
}
