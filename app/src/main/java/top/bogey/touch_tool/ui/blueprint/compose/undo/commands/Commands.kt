package top.bogey.touch_tool.ui.blueprint.compose.undo.commands

import android.graphics.Point
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.code.TaskCode

interface ComposeUndoCommand {
    val label: String

    fun undo()

    fun redo()

    // 允许「同一个值/属性连续编辑」合并成一条；默认不合并
    fun mergeInto(previous: ComposeUndoCommand?): Boolean = false
}

// 加卡（含粘贴/复制出来的副本）
class AddActionsCommand(
    private val task: Task,
    private val actions: List<Action>,
    override val label: String = "添加卡片",
) : ComposeUndoCommand {
    override fun undo() {
        actions.forEach { task.removeAction(it.id) }
    }

    override fun redo() {
        actions.forEach { action ->
            if (task.getAction(action.id) == null) task.addAction(action)
        }
    }
}

// 删卡：恢复时先把动作加回任务，再按快照重建连线
class RemoveActionsCommand(
    private val task: Task,
    private val actions: List<Action>,
    private val links: Map<String, Map<String, String>>,
    override val label: String = "删除卡片",
) : ComposeUndoCommand {
    override fun undo() {
        actions.forEach { action ->
            if (task.getAction(action.id) == null) task.addAction(action)
        }
        PinSnapshot.restore(task, links)
    }

    override fun redo() {
        PinSnapshot.clear(task, links.keys)
        actions.forEach { task.removeAction(it.id) }
    }
}

// 移动卡片：一个拖动手势一条命令，只存动作 id -> 网格坐标
class MoveActionsCommand(
    private val task: Task,
    private val before: Map<String, Point>,
    private val after: Map<String, Point>,
    override val label: String = "移动卡片",
) : ComposeUndoCommand {
    override fun undo() = apply(before)

    override fun redo() = apply(after)

    private fun apply(positions: Map<String, Point>) {
        for ((id, point) in positions) {
            val action = task.getAction(id) ?: continue
            action.setPos(point.x, point.y)
        }
    }
}

// 连线/断线/换线：先清空涉及针脚，再按两端快照 mutualAddLink 重建
class LinkChangeCommand(
    private val task: Task,
    private val before: Map<String, Map<String, String>>,
    private val after: Map<String, Map<String, String>>,
    override val label: String,
) : ComposeUndoCommand {
    private val beforeCopy = PinSnapshot.copy(before)
    private val afterCopy = PinSnapshot.copy(after)

    init {
        PinSnapshot.normalize(beforeCopy, afterCopy)
    }

    override fun undo() = apply(beforeCopy)

    override fun redo() = apply(afterCopy)

    private fun apply(links: Map<String, Map<String, String>>) {
        val keys = LinkedHashSet<String>()
        keys.addAll(beforeCopy.keys)
        keys.addAll(afterCopy.keys)
        PinSnapshot.clear(task, keys)
        PinSnapshot.restore(task, links)
    }
}

// 针脚值：before/after 各存一份 PinBase 拷贝；连续编辑由 mergeInto 合并
class PinValueCommand(
    private val task: Task,
    private val pinKey: String,
    private val before: PinBase?,
    private var after: PinBase?,
    override val label: String = "修改针脚值",
) : ComposeUndoCommand {
    override fun undo() = apply(before)

    override fun redo() = apply(after)

    override fun mergeInto(previous: ComposeUndoCommand?): Boolean {
        if (previous !is PinValueCommand) return false
        if (previous.pinKey != pinKey) return false
        previous.after = after
        return true
    }

    private fun apply(value: PinBase?) {
        val pin = PinSnapshot.resolve(task, pinKey) ?: return
        val current = pin.getValue(PinBase::class.java)
        if (value == null) {
            pin.setValue(null)
        } else if (current != null) {
            current.sync(value)
        } else {
            pin.setValue(value.copy())
        }
        pin.notifyValueUpdated(task)
    }
}

// 动态针脚增删：整份针脚顺序 + 相关连线快照，撤销/重做时整体回写
class PinListChangeCommand(
    private val task: Task,
    private val actionId: String,
    beforePins: List<Pin>,
    afterPins: List<Pin>,
    beforeLinks: Map<String, Map<String, String>>,
    afterLinks: Map<String, Map<String, String>>,
    override val label: String,
) : ComposeUndoCommand {
    private val beforePins = beforePins.toList()
    private val afterPins = afterPins.toList()
    private val beforeLinks = PinSnapshot.copy(beforeLinks)
    private val afterLinks = PinSnapshot.copy(afterLinks)
    private val keys: Set<String> = LinkedHashSet<String>().apply {
        addAll(beforeLinks.keys)
        addAll(afterLinks.keys)
    }

    override fun undo() = apply(this.beforePins, this.beforeLinks)

    override fun redo() = apply(this.afterPins, this.afterLinks)

    private fun apply(pins: List<Pin>, links: Map<String, Map<String, String>>) {
        val action = task.getAction(actionId) ?: return
        action.getPins().clear()
        action.getPins().addAll(pins)
        PinSnapshot.clear(task, keys)
        PinSnapshot.restore(task, links)
    }
}

// 任务代码应用：整树替换，撤销/重做把前后文本分别 apply 回来
class TaskCodeApplyCommand(
    private val task: Task,
    private val beforeCode: String,
    private val afterCode: String,
    private val onApplied: () -> Unit,
) : ComposeUndoCommand {
    override val label: String = "任务代码"

    override fun undo() = apply(beforeCode)

    override fun redo() = apply(afterCode)

    private fun apply(code: String) {
        try {
            TaskCode.apply(task, code)
            task.save()
            onApplied()
        } catch (_: Exception) {
            // 文本校验不过时保持当前页面；经典编辑器保存时已拦一次
        }
    }
}

enum class PropertyKind { EXPAND, LOCK, DESCRIPTION, SHOW_TEXT_SIZE }

// 展开/锁定/描述/文本卡尺寸：只存动作 id 与前后值
class PropertyCommand(
    private val task: Task,
    private val actionId: String,
    private val kind: PropertyKind,
    private var before: Any?,
    private var after: Any?,
    override val label: String,
) : ComposeUndoCommand {
    override fun undo() = apply(before)

    override fun redo() = apply(after)

    override fun mergeInto(previous: ComposeUndoCommand?): Boolean {
        if (previous !is PropertyCommand) return false
        if (previous.actionId != actionId || previous.kind != kind) return false
        previous.after = after
        return true
    }

    private fun apply(value: Any?) {
        val action = task.getAction(actionId) ?: return
        when (kind) {
            PropertyKind.EXPAND -> action.expandType = value as? Action.ExpandType ?: Action.ExpandType.HALF
            PropertyKind.LOCK -> action.isLocked = value as? Boolean ?: false
            PropertyKind.DESCRIPTION -> action.description = value as? String
            PropertyKind.SHOW_TEXT_SIZE -> {
                val showText = action as? top.bogey.touch_tool.bean.action.normal.ShowTextAction ?: return
                showText.size = value as? Point ?: Point()
            }
        }
    }
}

// 自动整理（方案阶段 1.4）：存全部动作整理前后的坐标，撤销/重做整批回写
class ArrangeCommand(
    private val task: Task,
    before: Map<String, Point>,
    after: Map<String, Point>,
    override val label: String = "自动整理",
) : ComposeUndoCommand {
    private val before = copy(before)
    private val after = copy(after)

    private fun copy(source: Map<String, Point>): LinkedHashMap<String, Point> {
        val result = LinkedHashMap<String, Point>()
        source.forEach { (id, point) -> result[id] = Point(point) }
        return result
    }

    override fun undo() = apply(before)

    override fun redo() = apply(after)

    private fun apply(positions: Map<String, Point>) {
        for ((id, point) in positions) {
            val action = task.getAction(id) ?: continue
            action.setPos(point.x, point.y)
        }
    }
}

// 转自定义任务（方案阶段 1.4）：子任务对象与父任务引用都保留；
// 撤销只摘除子任务，重做再挂回去，界面切换由调用方回调处理。
class ExchangeCommand(
    private val parent: Task,
    private val child: Task,
    private val undoUi: () -> Unit,
    private val redoUi: () -> Unit,
) : ComposeUndoCommand {
    override val label: String = "转自定义任务"

    override fun undo() {
        parent.removeTask(child.id)
        parent.save()
        undoUi()
    }

    override fun redo() {
        if (parent.getTask(child.id) == null) parent.addTask(child)
        parent.save()
        redoUi()
    }
}

// 复合命令：一次操作里跨多类变更（如粘贴一组卡并恢复组内连线）
class CompositeCommand(
    private val commands: List<ComposeUndoCommand>,
    override val label: String,
) : ComposeUndoCommand {
    override fun undo() {
        for (i in commands.indices.reversed()) commands[i].undo()
    }

    override fun redo() {
        commands.forEach { it.redo() }
    }
}
