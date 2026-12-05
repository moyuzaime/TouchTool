package top.bogey.touch_tool.ui.blueprint.compose.util

import androidx.compose.ui.unit.IntSize
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangeAlgorithm.Child
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangeAlgorithm.Node
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangeAlgorithm.CardSizePx

/**
 * 把任务模型翻译成 [ArrangeAlgorithm] 的节点图（方案 §6.3）：
 * 只有「输出执行针脚」连出去的执行链和「输入值针脚」连进来的参数卡参与布局，
 * 与经典 `CardLayoutHelper.ActionArea` 的取边规则一致；每条针脚只取一条连线
 * （`Pin.getLinkedPin` 在多链接时按 pinId 最小取一条）。
 */
object ArrangePlanner {

    fun nodes(
        task: Task,
        sizeOf: (Action) -> IntSize,
    ): Map<String, Node> {
        val nodes = LinkedHashMap<String, Node>()
        for (action in task.getActions()) {
            if (action == null) continue
            val children = ArrayList<Child>()
            for (pin in action.getPins()) {
                if (!pin.isLinked) continue
                val isExecute = pin.pinValue() is PinExecute
                // 输入执行针脚与输出值针脚不参与整理布局
                if (isExecute != pin.isOut) continue
                val linked = pin.getLinkedPin(task) ?: continue
                val ownerId = linked.ownerId ?: continue
                if (task.getAction(ownerId) == null) continue
                children.add(Child(ownerId, isExecute))
            }
            val size = sizeOf(action)
            nodes[action.id] = Node(
                id = action.id,
                size = CardSizePx(size.width, size.height),
                locked = action.isLocked,
                children = children,
            )
        }
        return nodes
    }
}
