package top.bogey.touch_tool.ui.blueprint.compose.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import kotlin.math.floor

/**
 * 网格层：屏幕坐标绘制，线宽不随缩放变化（与经典页一致）。
 * 相机只在 draw 阶段读取，平移/缩放不会触发重组（方案 §8）。
 */
@Composable
fun GridLayer(
    state: BlueprintUiState,
    gridPx: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.fillMaxSize().clearAndSetSemantics {}) {
        val camera = state.camera
        val grid = gridPx * camera.scale
        if (grid < 2f || size.width <= 0f || size.height <= 0f) return@Canvas

        val originX = camera.offset.x % grid
        val originY = camera.offset.y % grid
        val firstCol = floor((0f - originX) / grid).toInt()
        val lastCol = floor((size.width - originX) / grid).toInt() + 1
        val firstRow = floor((0f - originY) / grid).toInt()
        val lastRow = floor((size.height - originY) / grid).toInt() + 1

        for (i in firstCol..lastCol) {
            val x = originX + i * grid
            val (alpha, width) = gridStyle(i)
            drawLine(
                color = color.copy(alpha = alpha),
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = width,
            )
        }
        for (j in firstRow..lastRow) {
            val y = originY + j * grid
            val (alpha, width) = gridStyle(j)
            drawLine(
                color = color.copy(alpha = alpha),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = width,
            )
        }
    }
}

private fun gridStyle(index: Int): Pair<Float, Float> {
    if (index == 0) return 0.35f to 3f
    return if (Math.floorMod(index, 10) == 0) 0.18f to 1.5f else 0.07f to 0.5f
}
