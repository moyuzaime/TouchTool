package top.bogey.touch_tool.ui.blueprint.compose.util

import android.graphics.Point
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.roundToInt

// 内容坐标（px）与 Compose 几何类型之间的小工具，保持 card/pin 几何只在内容坐标里算。

fun RectF.toRect(): Rect = Rect(left, top, right, bottom)

fun Rect.toRectF(): RectF = RectF(left, top, right, bottom)

fun Offset.toGridPoint(gridPx: Float): Point =
    Point((x / gridPx).roundToInt(), (y / gridPx).roundToInt())

fun Point.toContentTopLeft(gridPx: Float): Offset = Offset(x * gridPx, y * gridPx)

// 判断两个矩形是否相交；零面积矩形按点包含处理，避免空卡永远进不了视口
fun Rect.intersectsOrContains(other: Rect): Boolean {
    if (width <= 0f || height <= 0f) return contains(other.topLeft)
    if (other.width <= 0f || other.height <= 0f) return contains(other.topLeft)
    return overlaps(other)
}
