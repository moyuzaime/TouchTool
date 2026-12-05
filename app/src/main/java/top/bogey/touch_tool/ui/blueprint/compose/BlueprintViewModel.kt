package top.bogey.touch_tool.ui.blueprint.compose

import androidx.lifecycle.ViewModel
import top.bogey.touch_tool.bean.save.task.TaskSaver
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.undo.ComposeUndoManager

/**
 * 画布会话：持有 Task、UI 状态、任务栈、Controller 与撤销栈（方案 §5.1 / §6.5）。
 * 只保存 taskId；进程重建后重新走 TaskSaver.loadAsync，相机/选择不持久化（与经典页一致）。
 */
class BlueprintViewModel : ViewModel() {
    val state = BlueprintUiState()
    val undo = ComposeUndoManager()
    val stack = BlueprintTaskStack()
    val controller = BlueprintController(state, undo, stack)

    private var loadingTaskId: String? = null

    fun load(taskId: String) {
        if (controller.task?.id == taskId) return
        if (loadingTaskId == taskId) return
        loadingTaskId = taskId
        TaskSaver.getInstance().loadAsync(taskId) { task ->
            loadingTaskId = null
            if (task == null) {
                state.loaded = true
                state.loadFailed = true
                return@loadAsync
            }
            controller.attach(task)
            // 蓝图会话存活期间 pin 住任务，禁止 TaskSaver 回收
            TaskSaver.getInstance().pin(taskId)
        }
    }

    fun currentTask(): Task? = controller.task

    override fun onCleared() {
        while (true) {
            val ref = stack.pop() ?: break
            ref.task.save()
            TaskSaver.getInstance().unpin(ref.task.id)
        }
        val task = controller.task
        if (task != null) {
            task.save()
            TaskSaver.getInstance().unpin(task.id)
        }
        controller.dispose()
        undo.clear()
    }
}
