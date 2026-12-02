package top.bogey.touch_tool.ui.blueprint.picker;

import top.bogey.touch_tool.utils.EAnchor;

// 浮窗对齐点换算：提示框左上角与「对齐点屏幕绝对坐标」的互换。
// EAnchor 的枚举顺序是 3x3：ordinal % 3 为列（左/中/右），ordinal / 3 为行（上/中/下）。
// 屏幕基准固定为左上角，所以这里只有窗口锚点的偏移，不再有屏幕锚点参数。
public final class LogPositionMath {
    private LogPositionMath() {
    }

    // 对齐点相对提示框左上角的偏移
    public static int anchorOffsetX(int width, EAnchor anchor) {
        return width * (anchor.ordinal() % 3) / 2;
    }

    public static int anchorOffsetY(int height, EAnchor anchor) {
        return height * (anchor.ordinal() / 3) / 2;
    }

    // 提示框左上角 -> 对齐点绝对坐标
    public static int anchorX(int toastLeft, int width, EAnchor anchor) {
        return toastLeft + anchorOffsetX(width, anchor);
    }

    public static int anchorY(int toastTop, int height, EAnchor anchor) {
        return toastTop + anchorOffsetY(height, anchor);
    }

    // 对齐点绝对坐标 -> 提示框左上角
    public static int toastLeft(int anchorX, int width, EAnchor anchor) {
        return anchorX - anchorOffsetX(width, anchor);
    }

    public static int toastTop(int anchorY, int height, EAnchor anchor) {
        return anchorY - anchorOffsetY(height, anchor);
    }
}
