package top.bogey.touch_tool.ui.blueprint.compose.undo.commands

import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.task.Task

// 命令只存 id 与值快照，不持有 View；Task/Pin 对象按 id 现场解析
object PinSnapshot {
    fun key(pin: Pin): String? {
        val owner = pin.ownerId ?: return null
        val id = pin.id ?: return null
        return "$owner|$id"
    }

    fun key(ownerId: String, pinId: String): String = "$ownerId|$pinId"

    fun resolve(task: Task, key: String): Pin? {
        val index = key.lastIndexOf('|')
        if (index <= 0 || index >= key.length - 1) return null
        val action = task.getAction(key.substring(0, index)) ?: return null
        return action.getPinById(key.substring(index + 1))
    }

    fun capture(pins: Collection<Pin>): LinkedHashMap<String, HashMap<String, String>> {
        val result = LinkedHashMap<String, HashMap<String, String>>()
        for (pin in pins) {
            val key = key(pin) ?: continue
            result[key] = HashMap(pin.links)
        }
        return result
    }

    fun copy(source: Map<String, Map<String, String>>): LinkedHashMap<String, HashMap<String, String>> {
        val result = LinkedHashMap<String, HashMap<String, String>>()
        source.forEach { (key, links) -> result[key] = HashMap(links) }
        return result
    }

    // 两边键集对齐：撤销/重做时先清空全部涉及针脚，再按快照 mutualAddLink 重建
    fun normalize(
        before: MutableMap<String, HashMap<String, String>>,
        after: MutableMap<String, HashMap<String, String>>,
    ) {
        after.keys.forEach { before.putIfAbsent(it, HashMap()) }
        before.keys.forEach { after.putIfAbsent(it, HashMap()) }
    }

    fun clear(task: Task, keys: Set<String>) {
        for (key in HashSet(keys)) {
            resolve(task, key)?.clearLinks(task)
        }
    }

    fun restore(task: Task, links: Map<String, Map<String, String>>) {
        for ((key, targets) in links) {
            val pin = resolve(task, key) ?: continue
            for ((pinId, actionId) in targets) {
                val opposite = resolve(task, key(actionId, pinId)) ?: continue
                pin.mutualAddLink(task, opposite)
            }
        }
    }

    // 一组动作自身的针脚 + 与它们相连的对端针脚，删除/恢复连线时需要整组快照
    fun captureAround(task: Task, actions: List<Action>): LinkedHashMap<String, HashMap<String, String>> {
        val pins = LinkedHashSet<Pin>()
        for (action in actions) {
            for (pin in action.getPins()) {
                pins.add(pin)
                for ((pinId, actionId) in pin.links) {
                    val opposite = resolve(task, key(actionId, pinId)) ?: continue
                    pins.add(opposite)
                }
            }
        }
        return capture(pins)
    }
}
