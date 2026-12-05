package top.bogey.touch_tool.ui.blueprint.compose.card.renderers

import androidx.compose.runtime.Composable
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.NormalPinSections

/**
 * 动态针脚卡渲染器（方案阶段 1.2）：多针脚成组行 + 默认针脚分段。
 *
 * 成组规则在 [top.bogey.touch_tool.ui.blueprint.compose.util.PinRowReorder] 与
 * [top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry.effectiveGroupSize] 里：
 * 一次添加 N 个针脚，同组 N 个并作一行、拖动整行移动；夹着默认针脚时在边界停下。
 * 「＋ 添加针脚」行由 PinAdd 针脚自己的编辑器（[top.bogey.touch_tool.ui.blueprint.compose.card.PinEditor]）绘制。
 */
object DynamicPinsCardRenderer : ComposeCardRenderer {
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
