package top.bogey.touch_tool.ui.blueprint.compose.util

import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.ActionInfo
import top.bogey.touch_tool.bean.action.normal.ShowTextAction
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd
import top.bogey.touch_tool.bean.pin.special_pin.AlwaysShowPin
import top.bogey.touch_tool.bean.pin.special_pin.NotShowPin
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.card.DynamicPinsActionCard
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 卡片/针脚的纯几何：估卡宽高、四向分区、算槽位。
 * 与 [top.bogey.touch_tool.ui.blueprint.card.ActionCard] 一样按「行高 36dp、槽 18dp」，
 * 已测量的 [top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState.pinSlots] 优先于这里的估算。
 *
 * 动态针脚卡（[DynamicPinsActionCard]）的高度按「成组行」估算：一次添加多个针脚时同组并一行，
 * 与 [PinRowReorder.rows] 的排布一致，避免高度估算偏大导致视口裁剪/连线端点跑偏。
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
    // 卡片专有内容（输入配置/自定义卡/动态参数卡的添加按钮等）额外高度
    const val EXTRA_ROW_DP = 32f
    // 顶/底执行针脚一行的胶囊宽度（纵向执行针脚拖动换位的步长）
    const val EXECUTE_PILL_DP = 88f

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

    // 一次添加多个针脚时同组并作一行；非动态针脚卡按 1 处理
    fun groupSize(action: Action): Int {
        for (pin in action.getPins()) {
            val add = pin.pinValue() as? PinAdd ?: continue
            return add.getPins().size.coerceAtLeast(1)
        }
        return 1
    }

    fun isGroupedCard(action: Action): Boolean =
        ActionInfo.getActionInfo(action.type)?.cardClass == DynamicPinsActionCard::class.java

    fun effectiveGroupSize(action: Action): Int =
        if (isGroupedCard(action)) groupSize(action) else 1

    // 左右值针脚的成组行数量（输入/输出分开算）
    fun valueRowCount(action: Action, out: Boolean): Int {
        val rows = PinRowReorder.rows(
            action.getPins(), vertical = false, out = out, groupSize = effectiveGroupSize(action),
        )
        return rows.size
    }

    fun valueRows(action: Action, out: Boolean): List<PinRowReorder.PinRow> =
        PinRowReorder.rows(
            action.getPins(), vertical = false, out = out, groupSize = effectiveGroupSize(action),
        )

    // ShowText 卡的网格尺寸（格 × 12dp）；未设置时返回 null，由内容自适应
    fun showTextSize(action: Action, density: Float): IntSize? {
        val showText = action as? ShowTextAction ?: return null
        val size = showText.size ?: return null
        if (size.x <= 0 || size.y <= 0) return null
        return IntSize(
            (size.x * GRID_DP * density).roundToInt(),
            (size.y * GRID_DP * density).roundToInt(),
        )
    }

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
        // ShowText 卡宽度即动作保存的网格宽度
        showTextSize(action, 1f)?.let { return it.width.toFloat() }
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
        // ShowText 卡按动作里保存的网格尺寸绘制（经典 ShowTextAction.getSize）
        showTextSize(action, density)?.let { return it }
        val sections = sections(task, action)
        val pad = PADDING_DP * density
        val header = HEADER_DP * density
        val desc = if (action.description.isNullOrEmpty()) 0f else DESC_DP * density
        val actionRow = ACTION_DP * density
        val topH = if (sections.top.isEmpty()) 0f else ROW_DP * density
        val bottomH = if (sections.bottom.isEmpty()) 0f else ROW_DP * density
        // 左右值针脚按成组行估算（动态针脚卡同组一行），避免行数算多
        val group = effectiveGroupSize(action)
        val leftRows = PinRowReorder.rows(sections.left, false, false, group).size
        val rightRows = PinRowReorder.rows(sections.right, false, true, group).size
        val mainH = max(leftRows, rightRows) * ROW_DP * density
        // 专有卡片的「添加」按钮/类型选择行占一行
        val extraH = if (hasExtraContentRow(action)) EXTRA_ROW_DP * density else 0f
        val height = (pad * 2 + header + desc + actionRow + topH + mainH + bottomH + extraH).roundToInt()
        return IntSize((cardWidthDp(task, action) * density).roundToInt(), height)
    }

    // 卡片专有内容：输入配置/自定义卡/动态参数卡的添加按钮，列表卡的类型选择行
    fun hasExtraContentRow(action: Action): Boolean {
        val cardClass = ActionInfo.getActionInfo(action.type)?.cardClass ?: return false
        return cardClass == top.bogey.touch_tool.ui.blueprint.card.InputConfigActionCard::class.java ||
            cardClass == top.bogey.touch_tool.ui.blueprint.card.CustomActionCard::class.java ||
            cardClass == top.bogey.touch_tool.ui.blueprint.card.DynamicParamsActionCard::class.java ||
            cardClass == top.bogey.touch_tool.ui.blueprint.card.CreateListActionCard::class.java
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
