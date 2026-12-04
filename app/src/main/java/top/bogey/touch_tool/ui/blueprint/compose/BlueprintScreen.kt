package top.bogey.touch_tool.ui.blueprint.compose

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import top.bogey.touch_tool.MainApplication
import top.bogey.touch_tool.R
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.start.ManualStartAction
import top.bogey.touch_tool.bean.action.start.StartAction
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.card.ShowTextActionCard
import top.bogey.touch_tool.ui.blueprint.compose.canvas.GridLayer
import top.bogey.touch_tool.ui.blueprint.compose.canvas.LinkLayer
import top.bogey.touch_tool.ui.blueprint.compose.canvas.OverlayLayer
import top.bogey.touch_tool.ui.blueprint.compose.card.BlueprintCard
import top.bogey.touch_tool.ui.blueprint.compose.card.LocalBlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.gesture.CanvasHitTester
import top.bogey.touch_tool.ui.blueprint.compose.gesture.blueprintGestures
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import top.bogey.touch_tool.ui.blueprint.compose.util.edgeScrollFactor
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionDialog
import top.bogey.touch_tool.utils.callback.ResultCallback

/**
 * 根布局 + 图层（方案 §3）：Grid/Link/Card/Overlay 各管一件事，顶栏浮在最上层。
 * 相机只在 graphicsLayer/draw 阶段读取，平移不触发卡片重组。
 */
@Composable
fun BlueprintScreen(
    viewModel: BlueprintViewModel,
    onBack: () -> Unit,
    onClassicEditor: () -> Unit,
) {
    val state = viewModel.state
    val controller = viewModel.controller
    val density = LocalDensity.current
    val gridPx = with(density) { CardGeometry.GRID_DP.dp.toPx() }
    val gridColor = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .onSizeChanged { state.viewport = it }
            .pointerInput(controller, gridPx) {
                blueprintGestures(state, controller, gridPx, density.density)
            },
    ) {
        GridLayer(state = state, gridPx = gridPx, color = gridColor)

        val task = controller.task
        if (task != null) {
            LinkLayer(
                task = task,
                state = state,
                gridPx = gridPx,
                density = density.density,
            )
            CardLayer(
                task = task,
                state = state,
                controller = controller,
                gridPx = gridPx,
                density = density.density,
            )
            OverlayLayer(
                task = task,
                state = state,
                gridPx = gridPx,
                density = density.density,
            )
        }

        EdgeAutoScrollEffect(
            state = state,
            controller = controller,
            gridPx = gridPx,
            density = density.density,
        )

        BlueprintTopBar(
            state = state,
            controller = controller,
            gridPx = gridPx,
            canUndo = viewModel.undo.canUndo,
            canRedo = viewModel.undo.canRedo,
            onBack = onBack,
            onClassicEditor = onClassicEditor,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        if (!state.loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (state.loadFailed) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("任务加载失败")
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onBack) { Text("返回") }
                }
            }
        }

        val menuActionId = state.cardMenuActionId
        if (menuActionId != null) {
            CardMenuDialog(
                task = task,
                actionId = menuActionId,
                controller = controller,
                gridPx = gridPx,
                onDismiss = { state.cardMenuActionId = null },
            )
        }

        val pinKey = state.pinMenuKey
        if (pinKey != null) {
            val pin = task?.let {
                top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PinSnapshot
                    .resolve(it, pinKey)
            }
            AlertDialog(
                onDismissRequest = { controller.dismissPinMenu() },
                title = { Text(pin?.title.orEmpty().ifEmpty { "针脚" }) },
                text = { Text("断开这条连线吗？") },
                confirmButton = {
                    TextButton(onClick = { controller.disconnectFromMenu() }) { Text("断开") }
                },
                dismissButton = {
                    TextButton(onClick = { controller.dismissPinMenu() }) { Text("取消") }
                },
            )
        }
    }
}

// 拖动/连线/框选时靠近视口边缘自动平移相机；拖卡时同步补 pending 偏移，让卡片跟住手指
@Composable
private fun EdgeAutoScrollEffect(
    state: BlueprintUiState,
    controller: BlueprintController,
    gridPx: Float,
    density: Float,
) {
    val active = state.drag != null || state.linkPreview != null || state.marquee != null
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        var lastNanos = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastNanos = now
            val pointer = state.pointerScreen ?: continue
            val width = state.viewport.width.toFloat()
            val height = state.viewport.height.toFloat()
            if (width <= 0f || height <= 0f) continue
            val direction = edgeScrollFactor(pointer, width, height, 56f * density)
            if (direction == Offset.Zero) continue

            val step = Offset(
                direction.x * 360f * density * dt,
                direction.y * 360f * density * dt,
            )
            state.camera = state.camera.panBy(step)
            // 卡片跟手：相机平移让内容在屏幕上移动 step，pending 要反向补 -step 才能留在指针下
            if (state.drag != null) controller.updateDrag(-step / state.camera.scale)
            val content = state.camera.screenToContent(pointer)
            state.marquee = state.marquee?.copy(currentContent = content)
            if (state.linkPreview != null) {
                val task = controller.task
                if (task != null) {
                    val hits = CanvasHitTester.buildPinHits(task, state, gridPx, density)
                    controller.updateLink(content, CanvasHitTester.hitPin(hits, content)?.pinId)
                } else {
                    controller.updateLink(content, null)
                }
            }
        }
    }
}

@Composable
private fun CardLayer(
    task: Task,
    state: BlueprintUiState,
    controller: BlueprintController,
    gridPx: Float,
    density: Float,
) {
    // 只组合与视口相交的卡片；相机在 derivedState 里读，结果不变时不会触发重组
    val visibleCards by remember(task.id) {
        derivedStateOf {
            // 订阅 revision：任务模型是可变对象，增删卡后必须重算可见集合
            @Suppress("UNUSED_VARIABLE") val revision = state.revision
            val viewport = state.camera.viewportRect(state.viewport)
            val margin = 200f
            val padded = Rect(
                viewport.left - margin,
                viewport.top - margin,
                viewport.right + margin,
                viewport.bottom + margin,
            )
            val result = ArrayList<Action>()
            for (action in task.getActions()) {
                if (action == null) continue
                val size = state.cardSizes[action.id]
                    ?: CardGeometry.estimateSize(task, action, density)
                val rect = CardGeometry.cardRect(state.positionOf(action), size, gridPx)
                if (rect.right < padded.left || rect.left > padded.right ||
                    rect.bottom < padded.top || rect.top > padded.bottom
                ) continue
                result.add(action)
            }
            result
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationX = state.camera.offset.x
                translationY = state.camera.offset.y
                scaleX = state.camera.scale
                scaleY = state.camera.scale
                transformOrigin = TransformOrigin(0f, 0f)
            },
    ) {
        CompositionLocalProvider(LocalBlueprintController provides controller) {
            visibleCards.forEach { action ->
                androidx.compose.runtime.key(action.id) {
                    BlueprintCard(
                        action = action,
                        task = task,
                        state = state,
                        controller = controller,
                        gridPx = gridPx,
                        enabled = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun BlueprintTopBar(
    state: BlueprintUiState,
    controller: BlueprintController,
    gridPx: Float,
    canUndo: Boolean,
    canRedo: Boolean,
    onBack: () -> Unit,
    onClassicEditor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val task = controller.task
    var moreMenu by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(48.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.icon_arrow_back), contentDescription = "返回")
        }
        Text(
            text = state.title,
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
        )
        IconButton(onClick = { controller.undo() }, enabled = canUndo) {
            Icon(painterResource(R.drawable.icon_undo), contentDescription = "撤销")
        }
        IconButton(onClick = { controller.redo() }, enabled = canRedo) {
            Icon(painterResource(R.drawable.icon_redo), contentDescription = "重做")
        }
        IconButton(onClick = { task?.let { runTask(context, it) } }) {
            Icon(painterResource(R.drawable.icon_play_arrow), contentDescription = "运行")
        }
        IconButton(onClick = {
            if (task != null) {
                SelectActionDialog(context, task, ResultCallback { action ->
                    if (action != null) {
                        controller.addActionAtViewportCenter(action, gridPx, density.density)
                    }
                }).show()
            }
        }) {
            Icon(painterResource(R.drawable.icon_add), contentDescription = "加卡")
        }
        IconButton(onClick = { controller.save() }) {
            Icon(painterResource(R.drawable.icon_save), contentDescription = "保存")
        }
        Box {
            IconButton(onClick = { moreMenu = true }) {
                Icon(painterResource(R.drawable.icon_more_horiz), contentDescription = "更多")
            }
            DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                DropdownMenuItem(
                    text = { Text("经典编辑器") },
                    onClick = {
                        moreMenu = false
                        controller.save()
                        onClassicEditor()
                    },
                )
                DropdownMenuItem(
                    text = { Text("保存") },
                    onClick = {
                        moreMenu = false
                        controller.save()
                    },
                )
                DropdownMenuItem(
                    text = { Text("复制选中（${state.selection.size}）") },
                    enabled = state.selection.isNotEmpty(),
                    onClick = {
                        moreMenu = false
                        val count = controller.copySelection()
                        if (count > 0) {
                            Toast.makeText(context, "已复制 $count 张卡片", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
                DropdownMenuItem(
                    text = { Text("粘贴（${controller.clipboardSize}）") },
                    enabled = controller.clipboardSize > 0,
                    onClick = {
                        moreMenu = false
                        val count = controller.pasteClipboard(gridPx, density.density)
                        if (count > 0) {
                            Toast.makeText(context, "已粘贴 $count 张卡片", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun CardMenuDialog(
    task: Task?,
    actionId: String,
    controller: BlueprintController,
    gridPx: Float,
    onDismiss: () -> Unit,
) {
    val action = task?.getAction(actionId)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(action?.title.orEmpty()) },
        text = {
            Column {
                MenuRow("展开 / 收起") {
                    action?.let { controller.cycleExpand(it) }
                    onDismiss()
                }
                MenuRow(if (action?.isLocked == true) "解锁" else "锁定") {
                    action?.let { controller.toggleLock(it) }
                    onDismiss()
                }
                MenuRow("复制") {
                    action?.let { controller.duplicateActions(listOf(it), gridPx) }
                    onDismiss()
                }
                MenuRow("删除") {
                    action?.let { controller.removeActions(listOf(it)) }
                    onDismiss()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun MenuRow(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(text)
    }
}

private fun runTask(context: android.content.Context, task: Task) {
    val service = MainApplication.getInstance().service
    if (service == null || !service.isEnabled) {
        Toast.makeText(context, R.string.blueprint_run_hint, Toast.LENGTH_SHORT).show()
        return
    }
    val manual = task.getActions(ManualStartAction::class.java).firstOrNull() as? ManualStartAction
    if (manual != null) {
        service.runTask(task, manual)
        return
    }
    val hasStart = task.getActions(StartAction::class.java).isNotEmpty()
    val hint = if (hasStart) R.string.blueprint_run_trigger_only else R.string.blueprint_run_no_manual
    Toast.makeText(context, hint, Toast.LENGTH_SHORT).show()
}
