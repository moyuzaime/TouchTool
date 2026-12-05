package top.bogey.touch_tool.ui.blueprint.compose.card.renderers

import android.graphics.Point
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import top.bogey.touch_tool.R
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.normal.ShowTextAction
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.CardIconButton
import top.bogey.touch_tool.ui.blueprint.compose.card.LocalCardContext
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import kotlin.math.roundToInt

/**
 * 透明文本卡渲染器（方案阶段 1.2 / 阶段 3 卡片专用视觉）：
 * 对齐经典 `ShowTextActionCard` —— 半透明卡面、正文即备注、无针脚、右下角拖拽改尺寸。
 * 卡面尺寸存 `ShowTextAction.size`（网格数），与经典一致，任务代码兼容。
 */
object ShowTextCardRenderer : ComposeCardRenderer, CardChromeAware {
    override val chrome: CardChrome = CardChrome.TRANSPARENT

    // 与经典 ShowTextActionCard 的 MIN_SIZE 一致
    private const val MIN_SIZE_GRID = 10
    const val DEFAULT_WIDTH_GRID = 20
    const val DEFAULT_HEIGHT_GRID = 10

    @Composable
    override fun Render(
        action: Action,
        task: Task,
        state: BlueprintUiState,
        controller: BlueprintController,
    ) {
        val ctx = LocalCardContext.current ?: return
        val density = LocalDensity.current
        val showText = action as? ShowTextAction ?: return
        var text by remember(action.id) { mutableStateOf(action.description.orEmpty()) }
        var committed by remember(action.id) { mutableStateOf(action.description.orEmpty()) }
        var resizing by remember(action.id) { mutableStateOf(false) }

        // 外部变更（撤销/重做、任务代码应用）同步回输入框；自己输入的值不回灌
        LaunchedEffect(state.revision) {
            val external = action.description.orEmpty()
            if (external != committed) {
                text = external
                committed = external
            }
        }

        val gridPx = with(density) { CardGeometry.GRID_DP.dp.toPx() }

        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    CardIconButton(
                        if (action.isLocked) R.drawable.icon_lock else R.drawable.icon_lock_open,
                        "锁定",
                    ) { controller.toggleLock(action) }
                    CardIconButton(R.drawable.icon_content_copy, "复制") {
                        controller.duplicateActions(listOf(action), ctx.gridPx)
                    }
                    CardIconButton(R.drawable.icon_delete, "删除") {
                        controller.removeActions(listOf(action))
                    }
                }
                BasicTextField(
                    value = text,
                    onValueChange = { next ->
                        text = next
                        if (next != committed) {
                            // 连续输入由 PropertyCommand.mergeInto 合成一条撤销命令；退出时统一落盘
                            controller.setDescription(action, next, save = false)
                            committed = next
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .onFocusChanged { focus ->
                            if (!focus.isFocused && !resizing) controller.save()
                        },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onPrimary,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onPrimary),
                )
            }

            // 右下角尺寸柄：按网格像素换算成 ShowTextAction.size（与经典 MIN_SIZE=10 一致）
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(24.dp)
                    .background(
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                        RoundedCornerShape(topStart = 8.dp),
                    )
                    .pointerInput(action.id) {
                        detectDragGestures(
                            onDragStart = { resizing = true },
                            onDragEnd = {
                                resizing = false
                                controller.save()
                            },
                            onDragCancel = {
                                resizing = false
                                controller.save()
                            },
                        ) { change, drag ->
                            change.consume()
                            val current = showText.size
                            val baseX = if (current.x <= 0) DEFAULT_WIDTH_GRID else current.x
                            val baseY = if (current.y <= 0) DEFAULT_HEIGHT_GRID else current.y
                            val dx = (drag.x / gridPx).roundToInt()
                            val dy = (drag.y / gridPx).roundToInt()
                            controller.setShowTextSize(
                                action,
                                Point(
                                    (baseX + dx).coerceAtLeast(MIN_SIZE_GRID),
                                    (baseY + dy).coerceAtLeast(MIN_SIZE_GRID),
                                ),
                                save = false,
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.icon_line_curve),
                    contentDescription = "拖动调整大小",
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
