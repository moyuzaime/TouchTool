package top.bogey.touch_tool.ui.blueprint.compose.card.renderers

import androidx.compose.runtime.Composable
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.NormalPinSections

/**
 * 通用卡渲染器（方案阶段 1.2）：四向针脚 + 每针脚一行，与经典 `NormalActionCard` 等价。
 * 同时是渲染注册表的 fallback。
 */
object NormalCardRenderer : ComposeCardRenderer {
    @Composable
    override fun Render(
        action: Action,
        task: Task,
        state: BlueprintUiState,
        controller: BlueprintController,
    ) {
        NormalPinSections(action)
    }
}
