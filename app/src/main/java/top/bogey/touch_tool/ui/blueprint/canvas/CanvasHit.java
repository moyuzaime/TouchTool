package top.bogey.touch_tool.ui.blueprint.canvas;

import android.graphics.RectF;

import top.bogey.touch_tool.bean.pin.Pin;

/**
 * 画布上的一块命中区：卡片级（展开/加针脚/删除等）或针脚级。
 * 几何全部是「卡片局部坐标」，命中时再加卡片世界原点。
 */
final class CanvasHit {
    static final int KIND_NONE = 0;
    static final int KIND_PIN = 1;
    static final int KIND_VALUE = 2;
    static final int KIND_EXPAND = 3;
    static final int KIND_LOCK = 4;
    static final int KIND_COPY = 5;
    static final int KIND_DELETE = 6;

    final int kind;
    final RectF rect = new RectF();
    final Pin pin;

    CanvasHit(int kind, Pin pin) {
        this.kind = kind;
        this.pin = pin;
    }
}
