package top.bogey.touch_tool.ui.blueprint.picker;

import top.bogey.touch_tool.utils.EAnchor;

// 浮窗锚点换算：九宫格锚点在矩形上的坐标、提示框左上角与相对屏幕锚点偏移的互换。
// EAnchor 的枚举顺序是 3x3：ordinal % 3 为列（左/中/右），ordinal / 3 为行（上/中/下）。
// 这里刻意只做整数运算，便于单测；与 EAnchor.getAnchorPoint/getAnchorOffset 的取整方式保持一致。
public final class LogPositionMath {
    private LogPositionMath() {
    }

    // 锚点在 [left, left + width] x [top, top + height] 上的绝对坐标
    public static int anchorX(int left, int width, EAnchor anchor) {
        return left + width * (anchor.ordinal() % 3) / 2;
    }

    public static int anchorY(int top, int height, EAnchor anchor) {
        return top + height * (anchor.ordinal() / 3) / 2;
    }

    // 提示框左上角 -> 相对「屏幕锚点」的偏移
    public static int relativeX(int toastLeft, int width, EAnchor anchor, EAnchor gravity, int screenWidth) {
        return anchorX(toastLeft, width, anchor) - anchorX(0, screenWidth, gravity);
    }

    public static int relativeY(int toastTop, int height, EAnchor anchor, EAnchor gravity, int screenHeight) {
        return anchorY(toastTop, height, anchor) - anchorY(0, screenHeight, gravity);
    }

    // 相对「屏幕锚点」的偏移 -> 提示框左上角
    public static int toastLeft(int relativeX, int width, EAnchor anchor, EAnchor gravity, int screenWidth) {
        return anchorX(0, screenWidth, gravity) + relativeX - width * (anchor.ordinal() % 3) / 2;
    }

    public static int toastTop(int relativeY, int height, EAnchor anchor, EAnchor gravity, int screenHeight) {
        return anchorY(0, screenHeight, gravity) + relativeY - height * (anchor.ordinal() / 3) / 2;
    }
}
