package top.bogey.touch_tool.ui.blueprint.canvas;

import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.List;

import top.bogey.touch_tool.bean.action.Action;

/**
 * 一张卡的布局盒：尺寸、标题/描述条、针脚行、命中区全部是「卡片局部坐标」，
 * 世界坐标 = action.pos * grid + 局部坐标。拖动卡片只改 action.pos，不需要重建几何。
 */
final class CanvasCard {
    final Action action;
    final List<CanvasPinRow> rows = new ArrayList<>();
    final List<CanvasHit> hits = new ArrayList<>();

    final RectF title = new RectF();
    final RectF desc = new RectF();
    final RectF footer = new RectF();

    float width, height;
    boolean hasTopStrip;
    Drawable icon;
    String titleText;
    String descText;

    CanvasCard(Action action) {
        this.action = action;
    }
}
