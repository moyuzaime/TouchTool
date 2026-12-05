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
