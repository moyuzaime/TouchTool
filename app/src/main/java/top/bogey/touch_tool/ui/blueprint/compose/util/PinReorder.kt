package top.bogey.touch_tool.ui.blueprint.compose.util

import top.bogey.touch_tool.bean.pin.Pin

/**
 * 动态针脚换位：只在同方位（左右/上下）、同输入输出方向的动态针脚之间进行，
 * 且两个针脚之间不能夹默认针脚（resultPin 会把动态针脚分段）。
 * 纯列表操作，便于单测。
 */
object PinReorder {

    fun canMove(pins: List<Pin>, pin: Pin, delta: Int): Boolean {
        if (!pin.isDynamic || delta == 0) return false
        val siblings = pins.filter {
            it.isDynamic && it.isVertical == pin.isVertical && it.isOut == pin.isOut
        }
        val from = siblings.indexOf(pin)
        if (from < 0) return false
        val to = from + delta
        if (to !in siblings.indices) return false
        val fromIndex = pins.indexOf(pin)
        val targetIndex = pins.indexOf(siblings[to])
        if (fromIndex < 0 || targetIndex < 0) return false
        val low = minOf(fromIndex, targetIndex)
        val high = maxOf(fromIndex, targetIndex)
        for (i in low + 1 until high) {
            if (!pins[i].isDynamic) return false
        }
        return true
    }

    const val NEIGHBOR_OFFSET_DP = 3f

    /**
     * 与 pin 同一连续可换位组的动态针脚：同方位、同输入输出方向，且中间不能夹默认针脚。
     * 用于拖动时定位相邻换位目标，不改变数据。
     */
    fun group(pins: List<Pin>, pin: Pin): List<Pin> {
        if (!pin.isDynamic) return emptyList()
        val index = pins.indexOf(pin)
        if (index < 0) return emptyList()
        val same = { p: Pin ->
            p.isDynamic && p.isVertical == pin.isVertical && p.isOut == pin.isOut
        }
        var start = index
        while (start > 0 && same(pins[start - 1])) start--
        var end = index
        while (end + 1 < pins.size && same(pins[end + 1])) end++
        return pins.subList(start, end + 1).filter(same)
    }

    /**
     * 相邻目标的反向让位偏移：向上拖（offset<0）目标向下 +3dp；
     * 向下拖（offset>0）目标向上 -3dp。未移动返回 0。
     */
    fun neighborOffsetDp(dragOffset: Float): Float = when {
        dragOffset < 0f -> NEIGHBOR_OFFSET_DP
        dragOffset > 0f -> -NEIGHBOR_OFFSET_DP
        else -> 0f
    }

    // 拖动中的让位预览：返回同组其它针脚应临时偏移的 dp，不写数据
    fun previewShifts(pins: List<Pin>, pin: Pin, steps: Int, rowHeightDp: Float): Map<String, Float> {
        val group = group(pins, pin)
        val from = group.indexOf(pin)
        if (from < 0) return emptyMap()
        val to = (from + steps).coerceIn(0, group.lastIndex)
        if (to == from) return emptyMap()
        val shifts = HashMap<String, Float>()
        if (to > from) {
            for (i in from + 1..to) shifts[group[i].id] = -rowHeightDp
        } else {
            for (i in to until from) shifts[group[i].id] = rowHeightDp
        }
        return shifts
    }

    // 拖动方向上的相邻换位目标；只用于反向让位反馈，不改变顺序
    fun target(pins: List<Pin>, pin: Pin, delta: Int): Pin? {
        if (delta == 0) return null
        val group = group(pins, pin)
        val from = group.indexOf(pin)
        if (from < 0) return null
        return group.getOrNull(from + if (delta > 0) 1 else -1)
    }

    fun move(pins: MutableList<Pin>, pin: Pin, delta: Int): Boolean {
        if (!canMove(pins, pin, delta)) return false
        val siblings = pins.filter {
            it.isDynamic && it.isVertical == pin.isVertical && it.isOut == pin.isOut
        }
        val from = siblings.indexOf(pin)
        val target = siblings[from + delta]
        val fromIndex = pins.indexOf(pin)
        val targetIndex = pins.indexOf(target)
        pins.removeAt(fromIndex)
        val insertAt = pins.indexOf(target) + if (fromIndex < targetIndex) 1 else 0
        pins.add(insertAt, pin)
        return true
    }
}
