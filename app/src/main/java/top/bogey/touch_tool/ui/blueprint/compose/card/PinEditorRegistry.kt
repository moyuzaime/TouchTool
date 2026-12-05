package top.bogey.touch_tool.ui.blueprint.compose.card

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute
import top.bogey.touch_tool.bean.pin.pin_objects.pin_number.PinNumber
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinArea
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinColor
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinImage
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinPoint
import top.bogey.touch_tool.bean.pin.pin_objects.pin_scale_able.PinTouchPath
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinSingleSelect
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.AddPinRow
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.AppEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.AreaEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.BooleanEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.ColorEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.ComplexRow
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.ExecuteEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.ImageEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.ValueAreaEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.NumberEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.PointEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.SelectEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.StringEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.TouchEditor
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValue

// 值编辑器分派处需要提交撤销命令，但方案 §5.4 的 PinEditor 签名不带 controller；
// 由卡片层用 CompositionLocal 注入，保持文档签名不变。
val LocalBlueprintController = staticCompositionLocalOf<BlueprintController?> { null }

/**
 * 值控件分派：不再走 PinInfo.getWidget() 反射，改 Compose 类型分派（方案 §5.4）。
 * 阶段 2 全部用 Dialog 编辑；内联 BasicTextField 见阶段 3。
 */
@Composable
fun PinEditor(
    pin: Pin,
    task: Task,
    enabled: Boolean,
    revision: Int,
    onChanged: () -> Unit,
) {
    // 值的可变对象被原地修改：revision 变化时强制重建编辑区，避免强跳过留下旧摘要
    key(revision) {
        when (val value = pin.pinValue()) {
            is PinBoolean -> BooleanEditor(pin, value, enabled, onChanged)
            is PinSingleSelect -> SelectEditor(pin, value, task, enabled, onChanged)
            is PinString -> StringEditor(pin, value, task, enabled, onChanged)
            is PinNumber<*> -> NumberEditor(pin, value, task, enabled, onChanged)
            is PinValueArea -> ValueAreaEditor(pin, value, enabled, onChanged)
            is PinColor -> ColorEditor(pin, value, enabled, onChanged)
            is PinApplication -> AppEditor(pin, value, enabled, onChanged)
            is PinPoint -> PointEditor(pin, value, enabled, onChanged)
            is PinArea -> AreaEditor(pin, value, enabled, onChanged)
            is PinTouchPath -> TouchEditor(pin, value, enabled, onChanged)
            is PinImage -> ImageEditor(pin, value, enabled, onChanged)
            is PinExecute -> ExecuteEditor(pin, value)
            is PinAdd -> {
                val controller = LocalBlueprintController.current
                val action = task.getAction(pin.ownerId.orEmpty())
                AddPinRow(enabled = action != null && !action.isLocked) {
                    if (action != null) controller?.addDynamicPins(action, pin)
                }
            }
            else -> ComplexRow(pin, value)
        }
    }
}
