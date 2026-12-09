package top.bogey.touch_tool.service.display;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

// 窗口化虚拟屏（A6）的触摸坐标反算：视图坐标按比例映射回屏坐标并夹紧边界
public class WindowedInputMapperTest {
    @Test
    public void mapsProportionally() {
        assertArrayEquals(new int[]{0, 0},
                WindowedDisplaySession.mapTouch(0, 0, 300, 400, 1200, 1600));
        assertArrayEquals(new int[]{600, 800},
                WindowedDisplaySession.mapTouch(150, 200, 300, 400, 1200, 1600));
        assertArrayEquals(new int[]{1199, 1599},
                WindowedDisplaySession.mapTouch(300, 400, 300, 400, 1200, 1600));
    }

    @Test
    public void clampsOutOfRangeAndInvalidSize() {
        int[] beyond = WindowedDisplaySession.mapTouch(999, -5, 300, 400, 1200, 1600);
        assertEquals(1199, beyond[0]);
        assertEquals(0, beyond[1]);
        assertArrayEquals(new int[]{0, 0},
                WindowedDisplaySession.mapTouch(10, 10, 0, 0, 1200, 1600));
    }
}
