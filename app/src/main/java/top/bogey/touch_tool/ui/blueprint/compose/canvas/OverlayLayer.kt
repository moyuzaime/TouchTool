package top.bogey.touch_tool.ui.blueprint.compose.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.clearAndSetSemantics
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import kotlin.math.max

/**
 * 覆盖层：选中虚线框、框选虚框、连线目标吸附高亮。
 * 全部按内容坐标计算、绘制时套相机变换，避免和卡片/连线出现两套几何。
 */
@Composable
fun OverlayLayer(
    task: Task,
    state: BlueprintUiState,
    gridPx: Float,
    density: Float,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val trim = MaterialTheme.colorScheme.tertiary
    val dash = remember(gridPx) { PathEffect.dashPathEffect(floatArrayOf(gridPx, gridPx), 0f) }

    Canvas(modifier.fillMaxSize().clearAndSetSemantics {}) {
        val camera = state.camera
        if (camera.scale <= 0f) return@Canvas
        val drag = state.drag
        val selection = state.selection
        val marquee = state.marquee
        val preview = state.linkPreview

        withTransform({
            translate(camera.offset.x, camera.offset.y)
            scale(camera.scale, camera.scale, Offset.Zero)
        }) {
            // 选中卡片的虚线框
            for (actionId in selection) {
                val action = task.getAction(actionId) ?: continue
                val size = state.cardSizes[actionId]
                    ?: CardGeometry.estimateSize(task, action, density)
                val pos = state.positionOf(action)
                val dx = if (drag != null && actionId in drag.actionIds) drag.pendingOffset.x else 0f
                val dy = if (drag != null && actionId in drag.actionIds) drag.pendingOffset.y else 0f
                val left = pos.x * gridPx + dx - gridPx
                val top = pos.y * gridPx + dy - gridPx
                drawRect(
                    color = primary,
                    topLeft = Offset(left, top),
                    size = Size(size.width + gridPx * 2, size.height + gridPx * 2),
                    style = Stroke(width = 1.5f, pathEffect = dash),
                )
            }

            // 搜索命中卡片的高亮框
            val searchHit = state.search.current
            if (searchHit != null) {
                val action = task.getAction(searchHit.actionId)
                if (action != null) {
                    val size = state.cardSizes[action.id]
                        ?: CardGeometry.estimateSize(task, action, density)
                    val pos = state.positionOf(action)
                    drawRect(
                        color = Color(0xFFFFB300),
                        topLeft = Offset(pos.x * gridPx, pos.y * gridPx),
                        size = Size(size.width.toFloat(), size.height.toFloat()),
                        style = Stroke(width = 3f, pathEffect = dash),
                    )
                }
            }

            // 框选
            if (marquee != null) {
                val rect = marquee.rect
                drawRect(color = primary.copy(alpha = 0.08f), topLeft = rect.topLeft, size = rect.size)
                drawRect(
                    color = primary,
                    topLeft = rect.topLeft,
                    size = rect.size,
                    style = Stroke(width = 1.5f, pathEffect = dash),
                )
            }

            // 连线目标槽高亮
            val targetPinId = preview?.targetPinId
            if (targetPinId != null) {
                state.pinSlots[targetPinId]?.let { rect ->
                    drawCircle(
                        color = trim,
                        radius = max(rect.width(), rect.height()) * 0.9f,
                        center = Offset(rect.centerX(), rect.centerY()),
                        style = Stroke(width = gridPx / 4f),
                    )
                }
            }
            // 源槽高亮
            if (preview != null) {
                state.pinSlots[preview.sourcePinId]?.let { rect ->
                    drawCircle(
                        color = primary,
                        radius = max(rect.width(), rect.height()) * 0.8f,
                        center = Offset(rect.centerX(), rect.centerY()),
                        style = Stroke(width = gridPx / 4f),
                    )
                }
            }
        }
    }
}
