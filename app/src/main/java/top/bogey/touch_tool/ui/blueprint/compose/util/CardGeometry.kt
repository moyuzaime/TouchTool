package top.bogey.touch_tool.ui.blueprint.compose.util

import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.special_pin.AlwaysShowPin
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin
import top.bogey.touch_tool.bean.task.Task
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 卡片/针脚的纯几何：估卡宽高、四向分区、算槽位。
 * 与 [top.bogey.touch_tool.ui.blueprint.card.ActionCard] 一样按「行高 36dp、槽 18dp」，
 * 已测量的 [top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState.pinSlots] 优先于这里的估算。
 */
object CardGeometry {
    const val GRID_DP = 12f
    const val ROW_DP = 36f
    const val SLOT_DP = 18f
    const val MIN_WIDTH_DP = 144f
    const val MAX_WIDTH_DP = 720f
    const val PADDING_DP = 8f
    const val HEADER_DP = 48f
    const val DESC_DP = 24f
    const val ACTION_DP = 32f

    // 四个方位的针脚：top/bottom 为执行针脚（纵向），left/right 为值针脚
    data class Sections(
        val top: List<Pin>,
        val left: List<Pin>,
        val right: List<Pin>,
        val bottom: List<Pin>,
    )

    fun visiblePins(task: Task?, action: Action): List<Pin> =
        visiblePins(action.expandType, action.getPins(), task)

    fun visiblePins(expandType: Action.ExpandType, pins: List<Pin>, task: Task?): List<Pin> =
        pins.filter { isPinVisible(expandType, it, task) }

    fun isPinVisible(task: Task?, action: Action, pin: Pin): Boolean =
        isPinVisible(action.expandType, pin, task)

    // 与经典 PinView.expand 相同的三态规则：连线优先、HALF 隐藏 hide 针脚、NONE 只显示已连线
    fun isPinVisible(expandType: Action.ExpandType, pin: Pin, task: Task?): Boolean {
        if (pin is NotShowPin) return false
        if (pin is AlwaysShowPin) return true
        if (task != null) {
            // 新卡尚未 addAction 时 owner 不在任务里，showAble 可能按 owner 取动作而 NPE；
            // 这种暂时状态按"可见"处理，等真正入任务后由 revision 重算。
            val ownerId = pin.ownerId
            val owner = if (ownerId == null) null else task.getAction(ownerId)
            if (owner != null && !pin.showAble(task)) return false
        }
        if (expandType == Action.ExpandType.FULL) return true
        if (pin.isLinked) return true
        return expandType == Action.ExpandType.HALF && !pin.isHide
    }

    fun sections(task: Task?, action: Action): Sections =
        sections(action.expandType, action.getPins(), task)

    fun sections(expandType: Action.ExpandType, pins: List<Pin>, task: Task?): Sections {
        val top = ArrayList<Pin>()
        val left = ArrayList<Pin>()
        val right = ArrayList<Pin>()
        val bottom = ArrayList<Pin>()
        for (pin in visiblePins(expandType, pins, task)) {
            when {
                pin.isOut && pin.isVertical -> bottom.add(pin)
                pin.isOut -> right.add(pin)
                pin.isVertical -> top.add(pin)
                else -> left.add(pin)
            }
        }
        return Sections(top, left, right, bottom)
    }

    // 卡片宽度（dp）：标题、描述、左右两列针脚摘要的估算，向上取整到网格
    fun cardWidthDp(task: Task?, action: Action): Float {
        val sections = sections(task, action)
        var width = (action.title?.length ?: 0) * 7f + 90f
        val descWidth = (action.description?.length ?: 0) * 6f + 24f
        width = max(width, descWidth)
        for (pin in sections.left + sections.right) {
            val title = pin.getTitle().orEmpty().length
            val value = min(pin.pinValue()?.toString()?.length ?: 0, 16)
            val column = title * 7f + value * 6f + 46f
            width = max(width, column * 2f + 16f)
        }
        val clamped = width.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP)
        val steps = kotlin.math.ceil(clamped / GRID_DP).toInt()
        return (steps * GRID_DP).toFloat()
    }

    // 未测量卡片的估算：标题/描述/分区行数决定高度，宽度用 cardWidthDp
    fun estimateSize(task: Task?, action: Action, density: Float): IntSize {
        val sections = sections(task, action)
        val pad = PADDING_DP * density
        val header = HEADER_DP * density
        val desc = if (action.description.isNullOrEmpty()) 0f else DESC_DP * density
        val actionRow = ACTION_DP * density
        val topH = if (sections.top.isEmpty()) 0f else ROW_DP * density
        val bottomH = if (sections.bottom.isEmpty()) 0f else ROW_DP * density
        val mainH = max(sections.left.size, sections.right.size) * ROW_DP * density
        val height = (pad * 2 + header + desc + actionRow + topH + mainH + bottomH).roundToInt()
        return IntSize((cardWidthDp(task, action) * density).roundToInt(), height)
    }

    // 槽位矩形（内容坐标、未含卡片左上角）：已测量的 pinSlots 优先由调用方处理
    fun slotRect(
        task: Task?,
        action: Action,
        pin: Pin,
        cardWidthPx: Float,
        density: Float,
    ): RectF = slotRect(
        task,
        action.description,
        action.expandType,
        action.getPins(),
        pin,
        cardWidthPx,
        density,
    )

    fun slotRect(
        task: Task?,
        description: String?,
        expandType: Action.ExpandType,
        pins: List<Pin>,
        pin: Pin,
        cardWidthPx: Float,
        density: Float,
    ): RectF {
        val slot = SLOT_DP * density
        val center = slotCenter(task, description, expandType, pins, pin, cardWidthPx, density)
        return RectF(
            center.x - slot / 2,
            center.y - slot / 2,
            center.x + slot / 2,
            center.y + slot / 2,
        )
    }

    // 槽中心（纯几何，无 Android 类型，便于 JVM 单测）
    fun slotCenter(
        task: Task?,
        description: String?,
        expandType: Action.ExpandType,
        pins: List<Pin>,
        pin: Pin,
        cardWidthPx: Float,
        density: Float,
    ): Offset {
        val sections = sections(expandType, pins, task)
        val pad = PADDING_DP * density
        val row = ROW_DP * density
        var y = pad + HEADER_DP * density
        if (!description.isNullOrEmpty()) y += DESC_DP * density
        y += ACTION_DP * density

        val center: Pair<Float, Float> = when {
            pin in sections.top -> {
                val index = sections.top.indexOf(pin)
                val count = sections.top.size.coerceAtLeast(1)
                val x = pad + (index + 0.5f) * (cardWidthPx - pad * 2) / count
                Pair(x, y + row / 2)
            }

            pin in sections.bottom -> {
                val index = sections.bottom.indexOf(pin)
                val count = sections.bottom.size.coerceAtLeast(1)
                val topH = if (sections.top.isEmpty()) 0f else row
                val mainH = max(sections.left.size, sections.right.size) * row
                val x = pad + (index + 0.5f) * (cardWidthPx - pad * 2) / count
                Pair(x, y + topH + mainH + row / 2)
            }

            pin in sections.left -> {
                val index = sections.left.indexOf(pin)
                val topH = if (sections.top.isEmpty()) 0f else row
                Pair(0f, y + topH + index * row + row / 2)
            }

            else -> {
                val index = sections.right.indexOf(pin)
                val topH = if (sections.top.isEmpty()) 0f else row
                Pair(cardWidthPx, y + topH + index * row + row / 2)
            }
        }
        return androidx.compose.ui.geometry.Offset(center.first, center.second)
    }

    // 卡片在内容坐标里的矩形；pos 为网格坐标（来自可观察的 state.cardPositions）
    fun cardRect(pos: IntOffset, size: IntSize, gridPx: Float): RectF {
        val left = pos.x * gridPx
        val top = pos.y * gridPx
        return RectF(left, top, left + size.width, top + size.height)
    }
}
