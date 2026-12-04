package top.bogey.touch_tool.ui.blueprint.compose.util

import androidx.compose.ui.geometry.Offset

/**
 * 边缘自动滚动的方向系数：中心为 0，靠近边缘为 ±1。
 * 右/下边为负（相机偏移减小，内容左/上移），左/上边为正。
 */
fun edgeScrollFactor(pointer: Offset, width: Float, height: Float, edge: Float): Offset {
    if (width <= 0f || height <= 0f || edge <= 0f) return Offset.Zero
    var nx = 0f
    var ny = 0f
    if (pointer.x < edge) {
        nx = (edge - pointer.x) / edge
    } else if (pointer.x > width - edge) {
        nx = -(pointer.x - (width - edge)) / edge
    }
    if (pointer.y < edge) {
        ny = (edge - pointer.y) / edge
    } else if (pointer.y > height - edge) {
        ny = -(pointer.y - (height - edge)) / edge
    }
    return Offset(nx.coerceIn(-1f, 1f), ny.coerceIn(-1f, 1f))
}
