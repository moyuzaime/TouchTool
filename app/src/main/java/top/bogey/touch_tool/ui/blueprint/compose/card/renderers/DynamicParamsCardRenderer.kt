package top.bogey.touch_tool.ui.blueprint.compose.card.renderers

import androidx.compose.runtime.Composable
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.CardAddPinRow
import top.bogey.touch_tool.ui.blueprint.compose.card.PinColumns
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry

/**
 * 动态参数卡渲染器（方案阶段 1.2）：对齐经典 `DynamicParamsActionCard`。
 * 动态参数是右侧横排的「参数针脚」，可继续添加；基础针脚仍按四向排布。
 */
object DynamicParamsCardRenderer : ComposeCardRenderer, CardChromeAware {
    override fun hideExpand(action: Action): Boolean = true

    @Composable
    override fun Render(
        action: Action,
        task: Task,
        state: BlueprintUiState,
        controller: BlueprintController,
    ) {
        val sections = CardGeometry.sections(task, action)
        val dynamic = action.getPins().filter { it.isDynamic && !it.isVertical }
        val dynamicIds = dynamic.map { it.id }.toHashSet()

        PinColumns(
            top = sections.top.filter { it.id !in dynamicIds },
            left = sections.left.filter { it.id !in dynamicIds },
            right = sections.right.filter { it.id !in dynamicIds } + dynamic,
            bottom = sections.bottom.filter { it.id !in dynamicIds },
        )

        CardAddPinRow(text = "＋ 添加参数", enabled = !action.isLocked) {
            controller.addPinFromTemplate(action, Pin(PinString(), 0, true, true))
        }
    }
}
