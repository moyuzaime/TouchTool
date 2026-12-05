package top.bogey.touch_tool.ui.blueprint.compose.card.renderers

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.list.MakeListAction
import top.bogey.touch_tool.bean.action.map.MakeMapAction
import top.bogey.touch_tool.bean.pin.PinInfo
import top.bogey.touch_tool.bean.pin.pin_objects.PinMap
import top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.LocalCardContext
import top.bogey.touch_tool.ui.blueprint.compose.card.NormalPinSections
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry

/**
 * 新建列表 / 新建字典卡渲染器（方案阶段 1.2）：对齐经典 `CreateListActionCard`。
 * 额外提供元素/键/值类型切换（复用经典 PinInfo 自定义类型表与 LinkEventHandler 语义），
 * 输入项仍按左侧可拖动行排布；「添加针脚」由 PinAdd 针脚自己的编辑器负责。
 */
object CreateListCardRenderer : ComposeCardRenderer {
    @Composable
    override fun Render(
        action: Action,
        task: Task,
        state: BlueprintUiState,
        controller: BlueprintController,
    ) {
        LocalCardContext.current ?: return

        Column(Modifier.fillMaxWidth()) {
            when (action) {
                is MakeListAction -> {
                    val listPin = action.listPin
                    val pinList = listPin.getValue() as? PinList
                    val current = pinList?.valueType?.let { PinInfo.getPinInfo(it)?.title }.orEmpty()
                    TypeRow(label = "元素类型", value = current.ifEmpty { "任意" }) { info ->
                        controller.changeCollectionType(action, info, key = true)
                    }
                }

                is MakeMapAction -> {
                    val mapPin = action.mapPin
                    val pinMap = mapPin.getValue() as? PinMap
                    val keyTitle = pinMap?.keyType?.let { PinInfo.getPinInfo(it)?.title }.orEmpty()
                    val valueTitle = pinMap?.valueType?.let { PinInfo.getPinInfo(it)?.title }.orEmpty()
                    TypeRow(label = "键类型", value = keyTitle.ifEmpty { "任意" }) { info ->
                        controller.changeCollectionType(action, info, key = true)
                    }
                    TypeRow(label = "值类型", value = valueTitle.ifEmpty { "任意" }) { info ->
                        controller.changeCollectionType(action, info, key = false)
                    }
                }

                else -> Unit
            }
            NormalPinSections(action)
        }
    }

    // 类型下拉：经典 CreateListActionCard 用 ListPopupWindow 展平 PinInfo.getCustomPinInfoMap
    @Composable
    private fun TypeRow(label: String, value: String, onSelect: (PinInfo) -> Unit) {
        var expanded by remember { mutableStateOf(false) }
        val types = remember { flattenCustomPinInfo() }
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(CardGeometry.ACTION_DP.dp)
                    .clickable { expanded = true }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "$label：$value",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                for (info in types) {
                    DropdownMenuItem(
                        text = { Text(info.title) },
                        onClick = {
                            expanded = false
                            onSelect(info)
                        },
                    )
                }
            }
        }
    }

    private fun flattenCustomPinInfo(): List<PinInfo> {
        val result = ArrayList<PinInfo>()
        PinInfo.getCustomPinInfoMap().forEach { (_, list) -> result.addAll(list) }
        return result
    }
}
