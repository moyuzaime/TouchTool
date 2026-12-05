package top.bogey.touch_tool.ui.blueprint.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.canvas.CameraState

/**
 * 任务栈条目（方案 §6.5）：进入子任务前保存相机/选中/滚动位置。
 * Compose 画布没有独立的滚动容器，滚动就是相机 offset，所以滚动不单列字段。
 */
data class TaskRef(
    val task: Task,
    val camera: CameraState,
    val selection: Set<String>,
)

/**
 * 蓝图任务栈：执行任务卡/选择任务卡进入子任务，返回 pop 并恢复相机与选中。
 * 只保存任务对象引用（与经典页一致）；子任务通过 parent 关系随任务树持久化。
 */
class BlueprintTaskStack {
    private val entries = ArrayDeque<TaskRef>()

    // Compose 需要观察深度来刷新顶栏「返回」与标题
    var depth by mutableIntStateOf(0)
        private set

    val canBack: Boolean get() = entries.isNotEmpty()

    fun push(entry: TaskRef) {
        entries.addFirst(entry)
        depth = entries.size
    }

    fun pop(): TaskRef? {
        val entry = entries.removeFirstOrNull() ?: return null
        depth = entries.size
        return entry
    }

    fun peek(): TaskRef? = entries.firstOrNull()

    // 任务栈里是否已有该任务（按对象身份判断，与经典页的 Set/Stack 语义一致）
    fun contains(task: Task): Boolean = entries.any { it.task === task }

    // 同任务重入时先摘掉旧位置，避免栈里同一任务出现两次（方案 §6.5 的 TaskRef 去重）
    fun remove(task: Task) {
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().task === task) iterator.remove()
        }
        depth = entries.size
    }

    fun clear() {
        entries.clear()
        depth = 0
    }
}
