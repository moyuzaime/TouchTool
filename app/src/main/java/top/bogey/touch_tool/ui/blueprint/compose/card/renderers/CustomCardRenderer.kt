package top.bogey.touch_tool.ui.blueprint.compose.card.renderers

import androidx.compose.runtime.Composable
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.task.CustomStartAction
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.CardAddPinRow
import top.bogey.touch_tool.ui.blueprint.compose.card.PinColumns
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry

/**
 * 自定义卡渲染器（方案阶段 1.2）：对齐经典 `CustomActionCard`。
 * 自定义开始卡只有输出针脚、不显示复制；自定义结束卡只有输入针脚。
 * 动态针脚可加值针脚或执行针脚，顺序按动作的针脚列表。
 */
object CustomCardRenderer : ComposeCardRenderer, CardChromeAware {
    override fun hideCopy(action: Action): Boolean = action is CustomStartAction

    override fun hideExpand(action: Action): Boolean = true

    @Composable
    override fun Render(
        action: Action,
        task: Task,
        state: BlueprintUiState,
        controller: BlueprintController,
    ) {
        val out = action is CustomStartAction
        val sections = CardGeometry.sections(task, action)
        val dynamic = action.getPins().filter { it.isDynamic }
        val dynamicIds = dynamic.map { it.id }.toHashSet()

        PinColumns(
            top = sections.top.filter { it.id !in dynamicIds } +
                dynamic.filter { it.isVertical && !it.isOut },
            left = sections.left.filter { it.id !in dynamicIds } +
                dynamic.filter { !it.isVertical && !it.isOut },
            right = sections.right.filter { it.id !in dynamicIds } +
                dynamic.filter { !it.isVertical && it.isOut },
            bottom = sections.bottom.filter { it.id !in dynamicIds } +
                dynamic.filter { it.isVertical && it.isOut },
        )

        CardAddPinRow(text = "＋ 添加针脚", enabled = !action.isLocked) {
            controller.addPinFromTemplate(action, Pin(PinString(), 0, out, true))
        }
        CardAddPinRow(text = "＋ 添加执行针脚", enabled = !action.isLocked) {
            controller.addPinFromTemplate(action, Pin(PinExecute(), 0, out, true))
        }
    }
}
