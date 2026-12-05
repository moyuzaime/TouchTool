package top.bogey.touch_tool.ui.blueprint.compose.canvas

import android.content.Context
import android.graphics.PointF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.PinInfo
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.CardLayoutHelper
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.DragSession
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValue

private data class LinkModel(
    val sourcePinId: String,
    val targetPinId: String,
    val sourceActionId: String,
    val targetActionId: String,
    val path: Path,
    val brush: Brush,
    val selected: Boolean,
)

/**
 * 连线层：Path 在内容坐标构建并缓存，绘制时把相机变换套到 Canvas 上（方案 §5.5）。
 * 按连线自身包围盒裁剪/绘制，不按两端卡片是否可见，修掉经典页跨屏连线消失的问题。
 */
@Composable
fun LinkLayer(
    task: Task,
    state: BlueprintUiState,
    gridPx: Float,
    density: Float,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val fallback = MaterialTheme.colorScheme.primary
    val revision = state.revision
    val geometryVersion = state.geometryVersion
    val drag = state.drag
    val selection = state.selection

    val models = remember(revision, geometryVersion, drag, selection, gridPx, density, fallback) {
        buildLinkModels(task, state, gridPx, density, drag, selection, fallback, context)
    }
    val cornerEffect = remember(gridPx) {
        PathEffect.cornerPathEffect(gridPx * CardLayoutHelper.CORNER_GRID_COUNT / 2f)
    }
    val dashEffect = remember(gridPx) {
        PathEffect.dashPathEffect(floatArrayOf(gridPx, gridPx), 0f)
    }

    Canvas(modifier.fillMaxSize().clearAndSetSemantics {}) {
        val camera = state.camera
        if (camera.scale <= 0f) return@Canvas

        withTransform({
            translate(camera.offset.x, camera.offset.y)
            scale(camera.scale, camera.scale, Offset.Zero)
        }) {
            val normalStroke = Stroke(
                width = gridPx / 4f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = cornerEffect,
            )
            val selectedStroke = Stroke(
                width = gridPx / 2f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = cornerEffect,
            )
            for (model in models) {
                if (!model.selected) drawPath(model.path, model.brush, style = normalStroke)
            }
            for (model in models) {
                if (model.selected) drawPath(model.path, model.brush, style = selectedStroke)
            }

            // 拖针脚连线预览：虚线，目标槽吸附高亮由 OverlayLayer 画
            val preview = state.linkPreview
            if (preview != null) {
                val path = CardLayoutHelper.calculateLinkPath(
                    gridPx,
                    PointF(preview.startContent.x, preview.startContent.y),
                    PointF(preview.pointerContent.x, preview.pointerContent.y),
                    preview.vertical,
                ).asComposePath()
                drawPath(
                    path = path,
                    color = fallback,
                    style = Stroke(
                        width = gridPx / 4f,
                        cap = StrokeCap.Round,
                        pathEffect = dashEffect,
                    ),
                )
            }
        }
    }
}

private fun buildLinkModels(
    task: Task,
    state: BlueprintUiState,
    gridPx: Float,
    density: Float,
    drag: DragSession?,
    selection: Set<String>,
    fallback: Color,
    context: Context,
): List<LinkModel> {
    val models = ArrayList<LinkModel>()
    for (action in task.getActions()) {
        if (action == null) continue
        for (pin in action.getPins()) {
            if (!pin.isOut || pin.getLinks().isEmpty()) continue
            val startBase = pinCenter(task, state, action.id, pin.id, gridPx, density) ?: continue
            val start = startBase + dragOffsetFor(action.id, drag)
            for ((targetPinId, targetActionId) in pin.getLinks()) {
                val targetAction = task.getAction(targetActionId) ?: continue
                val targetPin = targetAction.getPinById(targetPinId) ?: continue
                val endBase = pinCenter(task, state, targetActionId, targetPinId, gridPx, density) ?: continue
                val end = endBase + dragOffsetFor(targetActionId, drag)
                if (start == end) continue

                val path = CardLayoutHelper.calculateLinkPath(
                    gridPx,
                    PointF(start.x, start.y),
                    PointF(end.x, end.y),
                    pin.isVertical,
                ).asComposePath()
                val startColor = pinColor(pin, fallback, context)
                val endColor = pinColor(targetPin, fallback, context)
                val brush = if (pin.isSameClass(targetPin)) {
                    SolidColor(startColor)
                } else {
                    Brush.linearGradient(listOf(startColor, endColor), start, end)
                }
                models.add(
                    LinkModel(
                        sourcePinId = pin.id,
                        targetPinId = targetPinId,
                        sourceActionId = action.id,
                        targetActionId = targetActionId,
                        path = path,
                        brush = brush,
                        selected = action.id in selection || targetActionId in selection,
                    )
                )
            }
        }
    }
    return models
}

private fun dragOffsetFor(actionId: String, drag: DragSession?): Offset {
    if (drag == null || actionId !in drag.actionIds) return Offset.Zero
    return drag.pendingOffset
}

private fun pinColor(pin: Pin, fallback: Color, context: Context): Color {
    val value = pin.pinValue() ?: return fallback
    val color = PinInfo.getPinInfo(value)?.getColor(context) ?: 0
    return if (color == 0) fallback else Color(color)
}

// 针脚槽中心：已测量的 pinSlots 优先；未测量卡按 CardGeometry 估算（内容坐标）
private fun pinCenter(
    task: Task,
    state: BlueprintUiState,
    actionId: String,
    pinId: String,
    gridPx: Float,
    density: Float,
): Offset? {
    state.pinSlots[pinId]?.let { rect ->
        return Offset(rect.centerX(), rect.centerY())
    }
    val action = task.getAction(actionId) ?: return null
    val pin = action.getPinById(pinId) ?: return null
    val size = state.cardSizes[actionId] ?: CardGeometry.estimateSize(task, action, density)
    val rect = CardGeometry.slotRect(task, action, pin, size.width.toFloat(), density)
    val pos = state.positionOf(action)
    return Offset(
        pos.x * gridPx + rect.centerX(),
        pos.y * gridPx + rect.centerY(),
    )
}
