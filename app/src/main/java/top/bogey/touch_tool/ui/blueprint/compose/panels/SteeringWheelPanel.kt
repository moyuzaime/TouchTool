package top.bogey.touch_tool.ui.blueprint.compose.panels

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import kotlin.math.atan2

/**
 * 方向盘（方案阶段 2.2）：四向跳边界 / 平移画布，点中心切换模式。
 * 方向与经典 SteeringWheelView 一致：0=左（内容右移）、1=上、2=右、3=下。
 */
@Composable
fun SteeringWheelPanel(
    state: BlueprintUiState,
    controller: BlueprintController,
    gridPx: Float,
    density: Float,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val jumpEnabled = state.steeringJumpEnabled

    Box(
        modifier = modifier
            .size(80.dp)
            .semantics {
                contentDescription = if (jumpEnabled) "方向盘：跳到边界" else "方向盘：平移画布"
            }
            .pointerInput(jumpEnabled) {
                detectTapGestures { offset ->
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val dx = offset.x - center.x
                    val dy = offset.y - center.y
                    val centerLimit = minOf(size.width, size.height) / 2f * 0.4f
                    if (dx * dx + dy * dy <= centerLimit * centerLimit) {
                        state.steeringJumpEnabled = !jumpEnabled
                        return@detectTapGestures
                    }
                    val angle = atan2(dy, dx)
                    val direction = when {
                        angle >= -0.7853981633974483 && angle < 0.7853981633974483 -> 2      // 右
                        angle >= 0.7853981633974483 && angle < 2.356194490192345 -> 3         // 下
                        angle >= -2.356194490192345 && angle < -0.7853981633974483 -> 1       // 上
                        else -> 0                                                             // 左
                    }
                    if (state.steeringJumpEnabled) {
                        controller.jumpToEdge(direction, forceSelect = true, gridPx = gridPx, density = density)
                    } else {
                        controller.panToEdge(direction)
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val radius = minOf(size.width, size.height) / 2f
            val stroke = maxOf(2f, 0.07f * radius)

            // 四个方向的箭头（描边）
            val distance = radius * 0.59f
            val arrowSize = radius * 0.15f
            fun chevron(x: Float, y: Float, rotation: Float) {
                val path = Path().apply {
                    moveTo(x - arrowSize, y + arrowSize * 0.55f)
                    lineTo(x, y - arrowSize * 0.55f)
                    lineTo(x + arrowSize, y + arrowSize * 0.55f)
                }
                rotate(rotation, Offset(x, y)) {
                    drawPath(path, primary, style = Stroke(width = stroke))
                }
            }
            chevron(cx, cy - distance, 0f)
            chevron(cx + distance, cy, 90f)
            chevron(cx, cy + distance, 180f)
            chevron(cx - distance, cy, 270f)

            // 中心圆盘：跳边界模式实心，平移模式空心（与经典一致）
            val centerRadius = radius * 0.3f
            if (jumpEnabled) {
                drawCircle(primary, centerRadius, Offset(cx, cy))
                drawCircle(
                    Color.White, centerRadius * 0.58f, Offset(cx, cy),
                    style = Stroke(width = maxOf(2f, radius * 0.05f)),
                )
                drawCircle(primary, centerRadius * 0.16f, Offset(cx, cy))
            } else {
                drawCircle(Color.White, centerRadius, Offset(cx, cy))
                drawCircle(
                    primary, centerRadius - radius * 0.02f, Offset(cx, cy),
                    style = Stroke(width = maxOf(2f, radius * 0.06f)),
                )
                drawCircle(primary, centerRadius * 0.28f, Offset(cx, cy))
            }
        }
    }
}
