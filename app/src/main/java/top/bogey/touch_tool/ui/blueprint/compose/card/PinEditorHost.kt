package top.bogey.touch_tool.ui.blueprint.compose.card

import androidx.compose.runtime.Composable
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd
import top.bogey.touch_tool.bean.pin.pin_objects.PinBoolean
import top.bogey.touch_tool.bean.pin.pin_objects.PinSubType
import top.bogey.touch_tool.bean.pin.pin_objects.PinValueArea
import top.bogey.touch_tool.bean.pin.pin_objects.pin_application.PinApplication
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinMultiSelect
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
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.NumberEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.PointEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.SelectEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.StringEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.TouchEditor
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.ValueAreaEditor
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValue

/**
 * 针脚编辑器宿主（方案 §6.2）：
 * - [PinEditorMode.INLINE]：布尔 / 普通数字 / 单行字符串 / 单选，直接在卡片里改；
 * - [PinEditorMode.DIALOG]：日期、时间、周期、变量、任务、节点、图片、区域、点、触摸，弹对话框；
 * - [PinEditorMode.CLASSIC_BRIDGE]：颜色、应用、图标、列表/字典等复杂值，短期直接复用经典 Picker/Dialog，
 *   返回后由卡片统一走 `controller.onPinValueChanged(pin)` 提交（含 before/after 快照与撤销命令）。
 *
 * 分派仍是按值类型（替代经典的 `PinInfo.getWidget()` 反射），模式只用于说明与调度边界。
 */
enum class PinEditorMode { INLINE, DIALOG, CLASSIC_BRIDGE }

object PinEditorHost {

    fun modeOf(pin: Pin): PinEditorMode {
        return when (val value = pin.pinValue()) {
            is PinBoolean, is PinSingleSelect -> PinEditorMode.INLINE
            is PinNumber<*> -> when (value.subType) {
                // 日期/时间/周期弹 Picker，其余数字内联
                PinSubType.DATE, PinSubType.TIME, PinSubType.PERIODIC -> PinEditorMode.DIALOG
                else -> PinEditorMode.INLINE
            }

            is PinString -> when (value.subType) {
                // 单行字符串内联；多行/文件内容等需要对话框
                PinSubType.NORMAL, PinSubType.SINGLE_LINE, PinSubType.AUTO_PIN -> PinEditorMode.INLINE
                else -> PinEditorMode.DIALOG
            }

            is PinPoint, is PinArea, is PinImage, is PinTouchPath, is PinApplication,
            is PinMultiSelect -> PinEditorMode.DIALOG

            is PinColor, is PinValueArea -> PinEditorMode.CLASSIC_BRIDGE
            else -> PinEditorMode.CLASSIC_BRIDGE
        }
    }

    @Composable
    fun Editor(
        pin: Pin,
        task: Task,
        enabled: Boolean,
        onChanged: () -> Unit,
    ) {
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
                val controller: BlueprintController? = LocalBlueprintController.current
                val action = task.getAction(pin.ownerId.orEmpty())
                AddPinRow(enabled = action != null && !action.isLocked) {
                    if (action != null) controller?.addDynamicPins(action, pin)
                }
            }

            else -> ComplexRow(pin, value)
        }
    }
}
