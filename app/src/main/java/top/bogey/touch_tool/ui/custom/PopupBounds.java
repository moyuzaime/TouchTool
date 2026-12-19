package top.bogey.touch_tool.ui.custom;

import android.graphics.Rect;
import android.view.View;

import top.bogey.touch_tool.utils.DisplayUtil;

// 悬浮窗可以超出屏幕，系统返回的可见范围有时比屏幕大。统一用屏幕坐标计算下拉偏移。
public final class PopupBounds {
    private final Rect frame;
    private final int left, bottom, above, below;

    public PopupBounds(View anchor) {
        frame = DisplayUtil.getSafeArea(anchor.getContext());
        Rect visible = new Rect();
        anchor.getWindowVisibleDisplayFrame(visible);
        frame.intersect(visible);
        int inset = (int) DisplayUtil.dp2px(anchor.getContext(), 8);
        if (frame.width() > 2 * inset && frame.height() > 2 * inset) frame.inset(inset, inset);
        int[] pos = new int[2];
        anchor.getLocationOnScreen(pos);
        left = pos[0];
        bottom = pos[1] + anchor.getHeight();
        above = Math.max(0, pos[1] - frame.top);
        below = Math.max(0, frame.bottom - bottom);
    }

    public int width() {
        return Math.max(1, frame.width());
    }

    public int height() {
        return Math.max(1, Math.min(frame.height(), Math.max(above, below)));
    }

    // 调用者使用物理左侧对齐，避免系统在 RTL 下重复平移。
    public int x(int width, int desiredOffset) {
        return Math.clamp(left + desiredOffset, frame.left, Math.max(frame.left, frame.right - width)) - left;
    }

    public int y(int height, int gap) {
        int top = height <= below || below >= above ? bottom + gap : frame.top + above - height - gap;
        return Math.clamp(top, frame.top, Math.max(frame.top, frame.bottom - height)) - bottom;
    }
}
