package top.bogey.touch_tool.ui.blueprint.compose.card.renderers

import androidx.compose.runtime.Composable
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.task.ExecuteTaskAction
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.CardAddPinRow
import top.bogey.touch_tool.ui.blueprint.compose.card.LocalCardContext
import top.bogey.touch_tool.ui.blueprint.compose.card.NormalPinSections

/**
 * 执行任务卡渲染器（方案阶段 1.2）：四向针脚 + 「进入子任务」入口。
 * 对齐经典 `ExecuteCustomActionCard` 的 settingButton：点击把目标任务压进任务栈。
 */
object ExecuteCustomCardRenderer : ComposeCardRenderer {
    @Composable
    override fun Render(
        action: Action,
        task: Task,
        state: BlueprintUiState,
        controller: BlueprintController,
    ) {
        val ctx = LocalCardContext.current ?: return
        NormalPinSections(action)
        val executeTask = (action as? ExecuteTaskAction)?.getTask(task) ?: return
        CardAddPinRow(
            text = "进入子任务：${executeTask.title.orEmpty()}",
            enabled = !action.isLocked,
        ) {
            ctx.controller.pushTask(executeTask)
        }
    }
}
