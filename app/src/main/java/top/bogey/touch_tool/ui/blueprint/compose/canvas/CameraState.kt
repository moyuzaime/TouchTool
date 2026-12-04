package top.bogey.touch_tool.ui.blueprint.compose.canvas

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import top.bogey.touch_tool.ui.blueprint.BlueprintCamera

/**
 * 画布相机：内容坐标 * scale + offset = 屏幕坐标。
 * 纯数值类型，缩放夹取与锚点偏移复用经典页的 [BlueprintCamera]，便于单测锁定不变量。
 */
@Immutable
data class CameraState(
    val offset: Offset = Offset.Zero,
    val scale: Float = 1f,
) {
    fun screenToContent(point: Offset): Offset {
        if (scale <= 0f) return Offset.Zero
        return Offset((point.x - offset.x) / scale, (point.y - offset.y) / scale)
    }

    fun contentToScreen(point: Offset): Offset =
        Offset(point.x * scale + offset.x, point.y * scale + offset.y)

    fun panBy(delta: Offset): CameraState = copy(offset = offset + delta)

    // 以屏幕点 focus 为锚点缩放：锚点下的内容保持不动（与经典页一致）
    fun zoomAt(focus: Offset, targetScale: Float): CameraState {
        val newScale = BlueprintCamera.clampScale(targetScale)
        if (newScale == scale) return this
        return copy(
            offset = Offset(
                BlueprintCamera.anchoredOffset(offset.x, focus.x, scale, newScale),
                BlueprintCamera.anchoredOffset(offset.y, focus.y, scale, newScale),
            ),
            scale = newScale,
        )
    }

    // 当前可见区域（内容坐标）
    fun viewportRect(size: IntSize): Rect {
        if (size.width <= 0 || size.height <= 0) return Rect.Zero
        val topLeft = screenToContent(Offset.Zero)
        val bottomRight = screenToContent(Offset(size.width.toFloat(), size.height.toFloat()))
        return Rect(topLeft, bottomRight)
    }
}
