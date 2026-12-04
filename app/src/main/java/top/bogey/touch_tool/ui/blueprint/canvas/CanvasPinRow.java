package top.bogey.touch_tool.ui.blueprint.canvas;

import android.graphics.RectF;

import java.util.HashMap;
import java.util.Map;

import top.bogey.touch_tool.bean.pin.Pin;

/**
 * 一个针脚行：行/槽/标题/值矩形都是「卡片局部坐标」，连线锚点相对卡片原点。
 * linkPaths 缓存该行每条连线的 {Path,x1,y1,x2,y2}，端点不变就复用（对齐 APK 的 row.linkPaths）。
 */
final class CanvasPinRow {
    final Pin pin;
    final RectF row = new RectF();
    final RectF slot = new RectF();
    final RectF title = new RectF();
    final RectF value = new RectF();
    final Map<String, Object[]> linkPaths = new HashMap<>();

    float dotX, dotY;
    boolean vertical;
    int color;

    CanvasPinRow(Pin pin) {
        this.pin = pin;
    }
}
