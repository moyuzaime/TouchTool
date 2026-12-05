package top.bogey.touch_tool.ui.blueprint.compose.util

import top.bogey.touch_tool.bean.pin.Pin

/**
 * 成组行（方案阶段 1.2 / 2.5）：一次添加多个针脚的动作，同组针脚并作一行一起拖动。
 * 与经典 `DynamicPinsActionAdapter` 一致：按方位、按输入输出方向分行，
 * 动态针脚每 groupSize 个并一行，默认针脚各自一行且不参与排序。
 * 纯列表操作，便于 JVM 单测。
 */
object PinRowReorder {

    data class PinRow(val pins: List<Pin>, val dynamic: Boolean)

    fun rows(pins: List<Pin>, vertical: Boolean, out: Boolean, groupSize: Int): List<PinRow> {
        val size = groupSize.coerceAtLeast(1)
        val result = ArrayList<PinRow>()
        var group: MutableList<Pin>? = null
        var dynamicCount = 0
        for (pin in pins) {
            if (pin.isVertical != vertical || pin.isOut != out) continue
            if (pin.isDynamic && size > 1) {
                if (group == null || dynamicCount % size == 0) {
                    group = ArrayList()
                    result.add(PinRow(group, true))
                }
                group.add(pin)
                dynamicCount++
            } else {
                group = null
                result.add(PinRow(listOf(pin), false))
            }
        }
        return result
    }

    fun rowIndexOf(rows: List<PinRow>, pin: Pin): Int =
        rows.indexOfFirst { row -> row.pins.any { it === pin } }

    fun canMove(rows: List<PinRow>, from: Int, to: Int): Boolean {
        if (from == to || from !in rows.indices || to !in rows.indices) return false
        for (i in minOf(from, to)..maxOf(from, to)) {
            if (!rows[i].dynamic) return false
        }
        return true
    }

    // 拖动中整行让位预览：其它行按拖动方向临时偏移，不写数据
    fun previewShifts(rows: List<PinRow>, from: Int, steps: Int, rowHeightDp: Float): Map<String, Float> {
        if (from !in rows.indices) return emptyMap()
        val to = (from + steps).coerceIn(0, rows.lastIndex)
        if (to == from) return emptyMap()
        val shifts = HashMap<String, Float>()
        if (to > from) {
            for (i in from + 1..to) {
                for (pin in rows[i].pins) shifts[pin.id] = -rowHeightDp
            }
        } else {
            for (i in to until from) {
                for (pin in rows[i].pins) shifts[pin.id] = rowHeightDp
            }
        }
        return shifts
    }

    /**
     * 整行换位：只把参与排序的针脚按新的行顺序写回它们原本占用的位置，
     * 默认针脚不动（与经典 `DynamicPinsActionAdapter.swap` 一致）。
     */
    fun move(pins: MutableList<Pin>, rows: List<PinRow>, from: Int, to: Int): Boolean {
        if (!canMove(rows, from, to)) return false
        val oldDragPins = collectDragPins(rows)
        if (oldDragPins.isEmpty()) return false
        val slots = oldDragPins.map { pins.indexOf(it) }
        if (slots.any { it < 0 }) return false
        val reordered = rows.toMutableList()
        reordered.add(to, reordered.removeAt(from))
        val newDragPins = collectDragPins(reordered)
        if (newDragPins.size != slots.size) return false
        for (i in slots.indices) pins[slots[i]] = newDragPins[i]
        return true
    }

    fun collectDragPins(rows: List<PinRow>): List<Pin> {
        val result = ArrayList<Pin>()
        for (row in rows) {
            if (!row.dynamic) continue
            result.addAll(row.pins)
        }
        return result
    }
}
