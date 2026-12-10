package top.bogey.touch_tool.service.display;

// 悬浮窗坐标 → 虚拟屏坐标的反算（纯计算，便于单测）：
// 窗口里看到的是整块屏等比缩放后的画面，触摸要按比例还原成屏坐标再注入。
public final class DisplayTouchMap {
    private DisplayTouchMap() {
    }

    public static int[] map(float viewX, float viewY, int viewWidth, int viewHeight,
                            int displayWidth, int displayHeight) {
        if (viewWidth <= 0 || viewHeight <= 0 || displayWidth <= 0 || displayHeight <= 0) {
            return new int[]{0, 0};
        }
        float scaleX = (float) displayWidth / viewWidth;
        float scaleY = (float) displayHeight / viewHeight;
        int x = Math.round(Math.max(0, Math.min(viewWidth, viewX)) * scaleX);
        int y = Math.round(Math.max(0, Math.min(viewHeight, viewY)) * scaleY);
        return new int[]{Math.max(0, Math.min(displayWidth - 1, x)),
                Math.max(0, Math.min(displayHeight - 1, y))};
    }
}
