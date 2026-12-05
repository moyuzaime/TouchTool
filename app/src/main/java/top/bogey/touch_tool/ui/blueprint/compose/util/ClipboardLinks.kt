package top.bogey.touch_tool.ui.blueprint.compose.util

import top.bogey.touch_tool.bean.pin.Pin

data class PinRef(val actionIndex: Int, val pinIndex: Int)

/**
 * 复制组时收集「组内」连线：只保留两端都在选中集合里的链接，
 * 按源针脚 id 排序去重，返回 (动作下标, 针脚下标) 对，粘贴后按同样下标重建。
 */
object ClipboardLinks {

    fun collect(pinsByAction: List<List<Pin>>): List<Pair<PinRef, PinRef>> {
        val index = HashMap<String, PinRef>()
        pinsByAction.forEachIndexed { actionIndex, pins ->
            pins.forEachIndexed { pinIndex, pin ->
                index[pin.id] = PinRef(actionIndex, pinIndex)
            }
        }
        val result = ArrayList<Pair<PinRef, PinRef>>()
        pinsByAction.forEachIndexed { actionIndex, pins ->
            pins.forEachIndexed { pinIndex, pin ->
                val source = PinRef(actionIndex, pinIndex)
                for (linkedId in pin.getLinks().keys) {
                    val target = index[linkedId] ?: continue
                    // 两端都会记录同一条链接，按 id 只取一次
                    if (pin.id > linkedId) continue
                    result.add(source to target)
                }
            }
        }
        return result
    }
}
