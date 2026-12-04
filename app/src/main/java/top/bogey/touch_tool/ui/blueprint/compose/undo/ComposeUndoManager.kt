package top.bogey.touch_tool.ui.blueprint.compose.undo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.ComposeUndoCommand

/**
 * Compose 画布的撤销栈：栈上限 50、record 清 redo、isApplying 抑制重复记录。
 * 与经典 BlueprintUndoManager 语义一致，但不依赖 View，命令只持 ID + 值快照。
 */
class ComposeUndoManager {
    interface OnChangedListener {
        fun onChanged()
    }

    private val undoStack = ArrayDeque<ComposeUndoCommand>()
    private val redoStack = ArrayDeque<ComposeUndoCommand>()

    var isApplying: Boolean = false
        private set

    var canUndo by mutableStateOf(false)
        private set

    var canRedo by mutableStateOf(false)
        private set

    private var listener: OnChangedListener? = null

    fun setOnChangedListener(listener: OnChangedListener?) {
        this.listener = listener
    }

    fun record(command: ComposeUndoCommand?) {
        if (isApplying || command == null) return

        // 连续编辑同一个值/同一个属性合并成一条，避免撤销栈被打散
        val top = undoStack.firstOrNull()
        if (command.mergeInto(top)) {
            redoStack.clear()
            notifyChanged()
            return
        }
        undoStack.addFirst(command)
        while (undoStack.size > MAX_HISTORY) undoStack.removeLast()
        redoStack.clear()
        notifyChanged()
    }

    fun undo(): Boolean {
        if (isApplying) return false
        val command = undoStack.removeFirstOrNull() ?: return false
        isApplying = true
        try {
            command.undo()
        } finally {
            isApplying = false
        }
        redoStack.addFirst(command)
        notifyChanged()
        return true
    }

    fun redo(): Boolean {
        if (isApplying) return false
        val command = redoStack.removeFirstOrNull() ?: return false
        isApplying = true
        try {
            command.redo()
        } finally {
            isApplying = false
        }
        undoStack.addFirst(command)
        notifyChanged()
        return true
    }

    fun clear() {
        if (undoStack.isEmpty() && redoStack.isEmpty()) return
        undoStack.clear()
        redoStack.clear()
        notifyChanged()
    }

    fun undoLabel(): String = undoStack.firstOrNull()?.label.orEmpty()

    fun redoLabel(): String = redoStack.firstOrNull()?.label.orEmpty()

    private fun notifyChanged() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
        listener?.onChanged()
    }

    companion object {
        const val MAX_HISTORY = 50
    }
}
