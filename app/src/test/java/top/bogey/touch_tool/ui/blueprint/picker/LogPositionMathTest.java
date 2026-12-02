package top.bogey.touch_tool.ui.blueprint.picker;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import top.bogey.touch_tool.utils.EAnchor;

// 日志位置换算：提示框左上角与对齐点屏幕绝对坐标的互换
public class LogPositionMathTest {

    // 对齐点把矩形按 3x3 切分：左/中/右、上/中/下
    @Test
    public void anchorPointsAreOnGrid() {
        assertEquals(0, LogPositionMath.anchorX(0, 300, EAnchor.TOP_LEFT));
        assertEquals(150, LogPositionMath.anchorX(0, 300, EAnchor.TOP_CENTER));
        assertEquals(300, LogPositionMath.anchorX(0, 300, EAnchor.TOP_RIGHT));
        assertEquals(0, LogPositionMath.anchorY(0, 90, EAnchor.TOP_RIGHT));
        assertEquals(45, LogPositionMath.anchorY(0, 90, EAnchor.CENTER_RIGHT));
        assertEquals(90, LogPositionMath.anchorY(0, 90, EAnchor.BOTTOM_RIGHT));
    }

    // 已知位置换成对齐点绝对坐标再换回来，必须回到原位置
    @Test
    public void anchorPointRoundTrip() {
        int toastLeft = 137;
        int toastTop = 421;
        int width = 293;
        int height = 87;

        for (EAnchor anchor : EAnchor.values()) {
            int anchorX = LogPositionMath.anchorX(toastLeft, width, anchor);
            int anchorY = LogPositionMath.anchorY(toastTop, height, anchor);
            assertEquals(toastLeft, LogPositionMath.toastLeft(anchorX, width, anchor));
            assertEquals(toastTop, LogPositionMath.toastTop(anchorY, height, anchor));
        }
    }

    // 默认的底-底：对齐点就是提示框底边中心
    @Test
    public void bottomCenterAnchorIsBottomCenter() {
        assertEquals(250, LogPositionMath.anchorX(100, 300, EAnchor.BOTTOM_CENTER));
        assertEquals(280, LogPositionMath.anchorY(200, 80, EAnchor.BOTTOM_CENTER));
    }

    // 左上对齐：对齐点就是提示框左上角，位置即左上角屏幕坐标
    @Test
    public void topLeftAnchorIsToastTopLeft() {
        assertEquals(137, LogPositionMath.anchorX(137, 300, EAnchor.TOP_LEFT));
        assertEquals(421, LogPositionMath.anchorY(421, 80, EAnchor.TOP_LEFT));
        assertEquals(137, LogPositionMath.toastLeft(137, 300, EAnchor.TOP_LEFT));
        assertEquals(421, LogPositionMath.toastTop(421, 80, EAnchor.TOP_LEFT));
    }
}
