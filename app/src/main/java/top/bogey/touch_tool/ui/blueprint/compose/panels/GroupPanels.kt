package top.bogey.touch_tool.ui.blueprint.compose.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.bogey.touch_tool.R
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.utils.AppUtil

/**
 * 暂存组面板（方案阶段 1.5）：接 `SavedGroupSaver`，按任务持久化。
 * 点组聚焦并选中组内卡片；长按改名；右侧按钮删除 / 移到视口中心；顶部清空。
 */
@Composable
fun SavedGroupPanel(
    state: BlueprintUiState,
    controller: BlueprintController,
    gridPx: Float,
    density: Float,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val groups = state.savedGroups
    if (!state.savedGroupPanelOpen || groups.isEmpty()) return

    Surface(
        modifier = modifier.fillMaxWidth(0.8f),
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "暂存组（${groups.size}）",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                )
                TextButton(onClick = { controller.clearSavedGroups() }) {
                    Text("清空", color = MaterialTheme.colorScheme.error)
                }
                IconButton(onClick = { controller.closeSavedGroupPanel() }) {
                    Icon(
                        painter = painterResource(R.drawable.icon_close),
                        contentDescription = "关闭暂存组",
                    )
                }
            }
            LazyColumn(Modifier.heightIn(max = 200.dp)) {
                itemsIndexed(groups) { index, group ->
                    val name = group.name.ifEmpty {
                        context.getString(R.string.blueprint_saved_group_default, index + 1)
                    }
                    val selected = index == state.highlightedGroup
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (selected) MaterialTheme.colorScheme.tertiaryContainer
                                else MaterialTheme.colorScheme.surface,
                                RoundedCornerShape(8.dp),
                            )
                            .pointerInput(index, group.name, group.ids.size) {
                                detectTapGestures(
                                    onTap = {
                                        controller.focusSavedGroup(index, gridPx, density)
                                    },
                                    onLongPress = {
                                        AppUtil.showEditDialog(
                                            context,
                                            R.string.blueprint_saved_group_name,
                                            group.name,
                                        ) { newName ->
                                            controller.renameSavedGroup(index, newName.orEmpty())
                                        }
                                    },
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${group.ids.size} 张卡片",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = {
                                controller.moveSavedGroupToViewCenter(index, gridPx, density)
                            },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.icon_my_location),
                                contentDescription = "移到视口中心",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        IconButton(onClick = { controller.removeSavedGroup(index) }) {
                            Icon(
                                painter = painterResource(R.drawable.icon_delete),
                                contentDescription = "删除暂存组",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 复制组面板（方案阶段 1.5）：多个命名复制组，粘贴到视口中心并重建组内连线。
 * 点组粘贴；长按改名；右侧删除；顶部清空。
 */
@Composable
fun CopyGroupPanel(
    state: BlueprintUiState,
    controller: BlueprintController,
    gridPx: Float,
    density: Float,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val groups = state.copyGroups
    if (!state.copyGroupPanelOpen || groups.isEmpty()) return

    Surface(
        modifier = modifier.fillMaxWidth(0.8f),
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "复制组（${groups.size}）",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                )
                TextButton(onClick = { controller.clearCopyGroups() }) {
                    Text("清空", color = MaterialTheme.colorScheme.error)
                }
                IconButton(onClick = { controller.closeCopyGroupPanel() }) {
                    Icon(
                        painter = painterResource(R.drawable.icon_close),
                        contentDescription = "关闭复制组",
                    )
                }
            }
            LazyColumn(Modifier.heightIn(max = 200.dp)) {
                itemsIndexed(groups) { index, group ->
                    val name = group.name.ifEmpty {
                        context.getString(R.string.blueprint_copy_group_item, index + 1, group.size)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(index, group.name, group.size) {
                                detectTapGestures(
                                    onTap = {
                                        controller.pasteCopyGroup(index, gridPx, density)
                                    },
                                    onLongPress = {
                                        AppUtil.showEditDialog(
                                            context,
                                            R.string.blueprint_copy_group_name,
                                            group.name,
                                        ) { newName ->
                                            controller.renameCopyGroup(index, newName.orEmpty())
                                        }
                                    },
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${group.size} 张卡片",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { controller.removeCopyGroup(index) }) {
                            Icon(
                                painter = painterResource(R.drawable.icon_delete),
                                contentDescription = "删除复制组",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
}
