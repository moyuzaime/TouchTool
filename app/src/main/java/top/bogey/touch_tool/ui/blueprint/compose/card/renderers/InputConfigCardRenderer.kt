package top.bogey.touch_tool.ui.blueprint.compose.card.renderers

import androidx.compose.runtime.Composable
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.parent.DynamicPinsAction
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.CardAddPinRow
import top.bogey.touch_tool.ui.blueprint.compose.card.LocalCardContext
import top.bogey.touch_tool.ui.blueprint.compose.card.PinColumns
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry

/**
 * 输入配置卡渲染器（方案阶段 1.2）：对齐经典 `InputConfigActionCard`。
 * 动态输入/输出针脚成对添加（同 uid），按左右列排布；其余针脚保持四向布局。
 */
object InputConfigCardRenderer : ComposeCardRenderer {
    @Composable
    override fun Render(
        action: Action,
        task: Task,
        state: BlueprintUiState,
        controller: BlueprintController,
    ) {
        val ctx = LocalCardContext.current ?: return
        val sections = CardGeometry.sections(task, action)
        val dynamic = (action as? DynamicPinsAction)?.dynamicPins.orEmpty()
        val dynamicIds = dynamic.map { it.id }.toHashSet()
        val dynamicIn = dynamic.filter { !it.isOut }
        val dynamicOut = dynamic.filter { it.isOut }

        PinColumns(
            top = sections.top.filter { it.id !in dynamicIds },
            left = sections.left.filter { it.id !in dynamicIds } + dynamicIn,
            right = sections.right.filter { it.id !in dynamicIds } + dynamicOut,
            bottom = sections.bottom.filter { it.id !in dynamicIds },
        )

        CardAddPinRow(text = "＋ 添加输入", enabled = !action.isLocked) {
            controller.addInputPair(action)
        }
    }
}
