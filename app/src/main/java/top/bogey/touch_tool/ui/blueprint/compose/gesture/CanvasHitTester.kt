package top.bogey.touch_tool.ui.blueprint.compose.gesture

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry

data class HitCard(val actionId: String, val bounds: Rect)

data class HitPin(
    val pinId: String,
    val actionId: String,
    val out: Boolean,
    val vertical: Boolean,
    val bounds: Rect,
)

/**
 * 命中测试的纯逻辑部分（方案 §5.6）：屏幕坐标由调用方先转成内容坐标。
 * 卡片按绘制顺序返回，命中最上层；针脚按槽位距离取最近。
 */
object CanvasHitTester {

    fun hitPin(pins: List<HitPin>, point: Offset): HitPin? {
        var best: HitPin? = null
        var bestDistance = Float.MAX_VALUE
        for (pin in pins) {
            if (!pin.bounds.contains(point)) continue
            val distance = (pin.bounds.center - point).getDistanceSquared()
            if (distance < bestDistance) {
                bestDistance = distance
                best = pin
            }
        }
        return best
    }

    fun hitCard(cards: List<HitCard>, point: Offset): HitCard? {
        for (i in cards.indices.reversed()) {
            if (cards[i].bounds.contains(point)) return cards[i]
        }
        return null
    }

    fun marqueeSelect(cards: List<HitCard>, area: Rect): List<String> =
        cards.filter { it.bounds.overlaps(area) }.map { it.actionId }

    // 卡片按「普通 -> 选中」排序，与 zIndex 一致；同层按 action 声明顺序
    fun buildCardHits(
        task: Task,
        state: BlueprintUiState,
        gridPx: Float,
        density: Float,
    ): List<HitCard> {
        val normal = ArrayList<HitCard>()
        val selected = ArrayList<HitCard>()
        for (action in task.getActions()) {
            if (action == null) continue
            val size = state.cardSizes[action.id] ?: CardGeometry.estimateSize(task, action, density)
            val rect = CardGeometry.cardRect(state.positionOf(action), size, gridPx)
            val hit = HitCard(action.id, rect.toComposeRect())
            if (action.id in state.selection) selected.add(hit) else normal.add(hit)
        }
        return normal + selected
    }

    fun buildPinHits(
        task: Task,
        state: BlueprintUiState,
        gridPx: Float,
        density: Float,
    ): List<HitPin> {
        val result = ArrayList<HitPin>()
        for (action in task.getActions()) {
            if (action == null) continue
            for (pin in action.getPins()) {
                val measured = state.pinSlots[pin.id]
                val bounds = if (measured != null) {
                    Rect(measured.left, measured.top, measured.right, measured.bottom)
                } else {
                    val size = state.cardSizes[action.id]
                        ?: CardGeometry.estimateSize(task, action, density)
                    val rect = CardGeometry.slotRect(task, action, pin, size.width.toFloat(), density)
                    val pos = state.positionOf(action)
                    rect.offset(pos.x * gridPx, pos.y * gridPx)
                    Rect(rect.left, rect.top, rect.right, rect.bottom)
                }
                result.add(
                    HitPin(
                        pinId = pin.id,
                        actionId = action.id,
                        out = pin.isOut,
                        vertical = pin.isVertical,
                        bounds = bounds,
                    )
                )
            }
        }
        return result
    }
}

private fun android.graphics.RectF.toComposeRect(): Rect = Rect(left, top, right, bottom)
