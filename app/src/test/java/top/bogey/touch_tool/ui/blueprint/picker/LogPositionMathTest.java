package top.bogey.touch_tool.ui.blueprint.picker;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import top.bogey.touch_tool.utils.EAnchor;

// 日志位置换算：九宫格锚点坐标、相对偏移与提示框左上角的互换
public class LogPositionMathTest {

    // 锚点把矩形按 3x3 切分：左/中/右、上/中/下
    @Test
    public void anchorPointsAreOnGrid() {
        assertEquals(0, LogPositionMath.anchorX(0, 300, EAnchor.TOP_LEFT));
        assertEquals(150, LogPositionMath.anchorX(0, 300, EAnchor.TOP_CENTER));
        assertEquals(300, LogPositionMath.anchorX(0, 300, EAnchor.TOP_RIGHT));
        assertEquals(0, LogPositionMath.anchorY(0, 90, EAnchor.TOP_RIGHT));
        assertEquals(45, LogPositionMath.anchorY(0, 90, EAnchor.CENTER_RIGHT));
        assertEquals(90, LogPositionMath.anchorY(0, 90, EAnchor.BOTTOM_RIGHT));
    }

    // 已知位置的提示框换成相对偏移再换回来，必须回到原位置
    @Test
    public void relativeOffsetRoundTrip() {
        int screenWidth = 1080;
        int screenHeight = 2400;
        int toastLeft = 137;
        int toastTop = 421;
        int width = 293;
        int height = 87;

        for (EAnchor anchor : EAnchor.values()) {
            for (EAnchor gravity : EAnchor.values()) {
                int relativeX = LogPositionMath.relativeX(toastLeft, width, anchor, gravity, screenWidth);
                int relativeY = LogPositionMath.relativeY(toastTop, height, anchor, gravity, screenHeight);
                assertEquals(toastLeft, LogPositionMath.toastLeft(relativeX, width, anchor, gravity, screenWidth));
                assertEquals(toastTop, LogPositionMath.toastTop(relativeY, height, anchor, gravity, screenHeight));
            }
        }
    }

    // 默认的底-底组合：提示框底边中心相对屏幕底边中心
    @Test
    public void bottomCenterOffsetIsMeasuredFromBottomCenter() {
        int screenWidth = 1080;
        int screenHeight = 2400;
        int toastLeft = 100;
        int toastTop = 200;
        int width = 300;
        int height = 80;

        int relativeX = LogPositionMath.relativeX(toastLeft, width, EAnchor.BOTTOM_CENTER, EAnchor.BOTTOM_CENTER, screenWidth);
        int relativeY = LogPositionMath.relativeY(toastTop, height, EAnchor.BOTTOM_CENTER, EAnchor.BOTTOM_CENTER, screenHeight);
        assertEquals(250 - 540, relativeX);
        assertEquals(280 - 2400, relativeY);
    }

    // 左上-左上组合：相对偏移就是提示框左上角的屏幕坐标
    @Test
    public void topLeftOffsetIsAbsoluteTopLeft() {
        assertEquals(137, LogPositionMath.relativeX(137, 300, EAnchor.TOP_LEFT, EAnchor.TOP_LEFT, 1080));
        assertEquals(421, LogPositionMath.relativeY(421, 80, EAnchor.TOP_LEFT, EAnchor.TOP_LEFT, 2400));
        assertEquals(137, LogPositionMath.toastLeft(137, 300, EAnchor.TOP_LEFT, EAnchor.TOP_LEFT, 1080));
        assertEquals(421, LogPositionMath.toastTop(421, 80, EAnchor.TOP_LEFT, EAnchor.TOP_LEFT, 2400));
    }
}
