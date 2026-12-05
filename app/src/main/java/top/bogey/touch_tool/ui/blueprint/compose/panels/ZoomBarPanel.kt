package top.bogey.touch_tool.ui.blueprint.compose.panels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState

/**
 * 缩放条（方案阶段 2.1）：竖向滑块，0~1 对应相机 0.2x~2.0x，与双指缩放双向同步。
 * 用自绘竖条而不是旋转的 Material Slider，避免 graphicsLayer 旋转后指针坐标偏移。
 */
@Composable
fun ZoomBarPanel(
    state: BlueprintUiState,
    controller: BlueprintController,
    modifier: Modifier = Modifier,
) {
    val percent = ((state.camera.scale - 0.2f) / 1.8f).coerceIn(0f, 1f)
    val container = MaterialTheme.colorScheme.surfaceVariant
    val primary = MaterialTheme.colorScheme.primary

    fun setFromY(y: Float, height: Float) {
        if (height <= 0f) return
        controller.setScalePercent(1f - (y / height).coerceIn(0f, 1f))
    }

    Box(
        modifier = modifier
            .size(width = 40.dp, height = 203.dp)
            .semantics { contentDescription = "缩放条，当前 ${(percent * 100).toInt()}%" }
            .pointerInput(Unit) {
                detectTapGestures { offset -> setFromY(offset.y, size.height.toFloat()) }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    setFromY(change.position.y, size.height.toFloat())
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val inset = 3.dp.toPx()
            val radius = (size.width - inset * 2) / 2f
            val track = androidx.compose.ui.geometry.Rect(
                inset,
                inset,
                size.width - inset,
                size.height - inset,
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.35f),
                topLeft = track.topLeft,
                size = track.size,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
            )
            // 从底部往上填到当前比例
            val top = track.bottom - track.height * percent
            clipRect(track.left, top, track.right, track.bottom) {
                drawRoundRect(
                    color = primary,
                    topLeft = track.topLeft,
                    size = track.size,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
                )
            }
            drawRoundRect(
                color = primary.copy(alpha = 0.35f),
                topLeft = track.topLeft,
                size = track.size,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
                style = Stroke(width = 1.dp.toPx()),
            )
            // 顶部小圆点作为把手提示（与经典 ZoomBarView 一致）
            drawCircle(
                color = container.copy(alpha = 0.9f),
                radius = 2.dp.toPx(),
                center = androidx.compose.ui.geometry.Offset(size.width / 2f, 23.dp.toPx()),
            )
        }
    }
}
