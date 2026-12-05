package top.bogey.touch_tool.ui.blueprint.compose

import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import top.bogey.touch_tool.MainApplication
import top.bogey.touch_tool.service.ITaskListener
import top.bogey.touch_tool.service.TaskRunnable
import top.bogey.touch_tool.R
import top.bogey.touch_tool.utils.AppUtil
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.start.ManualStartAction
import top.bogey.touch_tool.bean.action.start.StartAction
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.card.ShowTextActionCard
import top.bogey.touch_tool.ui.blueprint.compose.canvas.CameraState
import top.bogey.touch_tool.ui.blueprint.compose.canvas.GridLayer
import top.bogey.touch_tool.ui.blueprint.compose.canvas.LinkLayer
import top.bogey.touch_tool.ui.blueprint.code.TaskCode
import top.bogey.touch_tool.ui.blueprint.code.TaskCodeDialog
import top.bogey.touch_tool.ui.blueprint.compose.canvas.OverlayLayer
import top.bogey.touch_tool.ui.blueprint.compose.card.BlueprintCard
import top.bogey.touch_tool.ui.blueprint.compose.card.LocalBlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.gesture.CanvasHitTester
import top.bogey.touch_tool.ui.blueprint.compose.gesture.blueprintGestures
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import top.bogey.touch_tool.ui.blueprint.compose.util.SearchMatcher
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

    // 搜索命中/定位：相机 220ms 动画到卡片中心
    LaunchedEffect(state.focusToken) {
        val actionId = state.focusActionId ?: return@LaunchedEffect
        val task = controller.task ?: return@LaunchedEffect
        val action = task.getAction(actionId) ?: return@LaunchedEffect
        if (state.viewport.width <= 0 || state.viewport.height <= 0) return@LaunchedEffect
        val size = state.cardSizes[actionId]
            ?: CardGeometry.estimateSize(task, action, density.density)
        val pos = state.positionOf(action)
        val centerX = pos.x * gridPx + size.width / 2f
        val centerY = pos.y * gridPx + size.height / 2f
        val scale = state.camera.scale
        val targetX = state.viewport.width / 2f - centerX * scale
        val targetY = state.viewport.height / 2f - centerY * scale
        val startX = state.camera.offset.x
        val startY = state.camera.offset.y
        animate(0f, 1f, animationSpec = tween(220, easing = FastOutSlowInEasing)) { v, _ ->
            state.camera = state.camera.copy(
                offset = Offset(startX + (targetX - startX) * v, startY + (targetY - startY) * v)
            )
        }
    }
    val gridColor = MaterialTheme.colorScheme.primary
    val focusManager = LocalFocusManager.current
    val task = controller.task
    // 只截画布内容（网格/连线/卡片/覆盖层），不含顶栏与搜索面板
    val exportLayer = rememberGraphicsLayer()
    val exportScope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .onSizeChanged { state.viewport = it }
            .pointerInput(controller, gridPx) {
                blueprintGestures(state, controller, gridPx, density.density) {
                    focusManager.clearFocus()
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    exportLayer.record { this@drawWithContent.drawContent() }
                    drawLayer(exportLayer)
                },
        ) {
            GridLayer(state = state, gridPx = gridPx, color = gridColor)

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
            exportLayer = exportLayer,
            exportScope = exportScope,
            onBack = onBack,
            onClassicEditor = onClassicEditor,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        SearchResultsPanel(
            state = state,
            controller = controller,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 52.dp, start = 8.dp, end = 8.dp),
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
                // 可见集合只读估算尺寸：测量回调写 cardSizes 时不能让卡片在 measure 期间进出组合
                val size = CardGeometry.estimateSize(task, action, density)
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
    exportLayer: GraphicsLayer,
    exportScope: CoroutineScope,
    onBack: () -> Unit,
    onClassicEditor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val keyboard = LocalSoftwareKeyboardController.current
    val task = controller.task
    var moreMenu by remember { mutableStateOf(false) }
    // 顶栏自适应：≥400dp 40dp 图标；窄屏缩到 36dp；<360dp 把撤销/重做放第二行
    val screenWidth = LocalConfiguration.current.screenWidthDp
    val iconSize = if (screenWidth < 420) 36.dp else 40.dp
    val secondRow = screenWidth < 360 && !state.search.active

    Column(
        modifier = modifier.fillMaxWidth().statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        if (state.search.active) {
            IconButton(
                onClick = {
                    controller.closeSearch()
                    keyboard?.hide()
                },
                modifier = Modifier.size(iconSize),
            ) {
                Icon(painterResource(R.drawable.icon_arrow_back), contentDescription = "关闭搜索")
            }
            SearchField(
                state = state,
                controller = controller,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            )
            val hits = state.search.hits
            Text(
                text = if (hits.isEmpty()) "0/0" else "${state.search.index + 1}/${hits.size}",
                modifier = Modifier
                    .clickable(enabled = hits.isNotEmpty()) { controller.showSearchResults() }
                    .padding(horizontal = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
            IconButton(
                onClick = { controller.stepSearch(-1) },
                enabled = state.search.index > 0,
                modifier = Modifier.size(iconSize),
            ) {
                Icon(painterResource(R.drawable.icon_keyboard_arrow_up), contentDescription = "上一个")
            }
            IconButton(
                onClick = { controller.stepSearch(1) },
                enabled = state.search.index < hits.lastIndex,
                modifier = Modifier.size(iconSize),
            ) {
                Icon(painterResource(R.drawable.icon_keyboard_arrow_down), contentDescription = "下一个")
            }
            IconButton(
                onClick = {
                    controller.closeSearch()
                    keyboard?.hide()
                },
                modifier = Modifier.size(iconSize),
            ) {
                Icon(painterResource(R.drawable.icon_close), contentDescription = "关闭")
            }
        } else {
            IconButton(onClick = onBack, modifier = Modifier.size(iconSize)) {
                Icon(painterResource(R.drawable.icon_arrow_back), contentDescription = "返回")
            }
            Text(
                text = state.title,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
            )
            IconButton(onClick = { controller.openSearch() }, modifier = Modifier.size(iconSize)) {
                Icon(painterResource(R.drawable.icon_search), contentDescription = "搜索")
            }
            if (!secondRow) {
                IconButton(
                    onClick = { controller.undo() },
                    enabled = canUndo,
                    modifier = Modifier.size(iconSize),
                ) {
                    Icon(painterResource(R.drawable.icon_undo), contentDescription = "撤销")
                }
                IconButton(
                    onClick = { controller.redo() },
                    enabled = canRedo,
                    modifier = Modifier.size(iconSize),
                ) {
                    Icon(painterResource(R.drawable.icon_redo), contentDescription = "重做")
                }
            }
            IconButton(
                onClick = { task?.let { runTask(context, it, state) } },
                modifier = Modifier.size(iconSize),
            ) {
                Icon(painterResource(R.drawable.icon_play_arrow), contentDescription = "运行")
            }
            IconButton(
                onClick = {
                    if (task != null) {
                        SelectActionDialog(context, task, ResultCallback { action ->
                            if (action != null) {
                                controller.addActionAtViewportCenter(action, gridPx, density.density)
                            }
                        }).show()
                    }
                },
                modifier = Modifier.size(iconSize),
            ) {
                Icon(painterResource(R.drawable.icon_add), contentDescription = "加卡")
            }
            IconButton(onClick = { controller.save() }, modifier = Modifier.size(iconSize)) {
                Icon(painterResource(R.drawable.icon_save), contentDescription = "保存")
            }
        }
        Box {
            IconButton(onClick = { moreMenu = true }, modifier = Modifier.size(iconSize)) {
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
                    text = { Text("任务代码") },
                    enabled = task != null,
                    onClick = {
                        moreMenu = false
                        controller.save()
                        task?.let { t ->
                            val before = runCatching { TaskCode.dump(t) }.getOrNull()
                            TaskCodeDialog.show(context, t) {
                                val after = runCatching { TaskCode.dump(t) }.getOrNull()
                                controller.onTaskCodeApplied(before, after)
                                Toast.makeText(context, R.string.task_code_applied, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
                DropdownMenuItem(
                    text = { Text("导出截图") },
                    onClick = {
                        moreMenu = false
                        exportScope.launch {
                            val savedCamera = state.camera
                            try {
                                // 临时缩放到能装下全部卡片，截整张画布后再恢复相机
                                val t = task
                                if (t != null && state.viewport.width > 0 && state.viewport.height > 0) {
                                    var left = Float.MAX_VALUE
                                    var top = Float.MAX_VALUE
                                    var right = -Float.MAX_VALUE
                                    var bottom = -Float.MAX_VALUE
                                    for (action in t.getActions()) {
                                        if (action == null) continue
                                        val size = CardGeometry.estimateSize(t, action, density.density)
                                        val pos = state.positionOf(action)
                                        left = minOf(left, pos.x * gridPx)
                                        top = minOf(top, pos.y * gridPx)
                                        right = maxOf(right, pos.x * gridPx + size.width)
                                        bottom = maxOf(bottom, pos.y * gridPx + size.height)
                                    }
                                    if (right > left && bottom > top) {
                                        val fit = minOf(
                                            state.viewport.width / (right - left + gridPx * 2),
                                            state.viewport.height / (bottom - top + gridPx * 2),
                                        ).coerceIn(0.05f, 1f)
                                        state.camera = CameraState(
                                            offset = Offset(
                                                state.viewport.width / 2f - (left + right) / 2f * fit,
                                                state.viewport.height / 2f - (top + bottom) / 2f * fit,
                                            ),
                                            scale = fit,
                                        )
                                        withFrameNanos { }
                                        withFrameNanos { }
                                    }
                                }
                                val bitmap = exportLayer.toImageBitmap().asAndroidBitmap()
                                AppUtil.shareImage(context, bitmap)
                            } catch (e: Exception) {
                                Toast.makeText(context, "导出截图失败", Toast.LENGTH_SHORT).show()
                            } finally {
                                state.camera = savedCamera
                            }
                        }
                    },
                )
                DropdownMenuItem(
                    text = { Text("卡片代码") },
                    enabled = task != null,
                    onClick = {
                        moreMenu = false
                        controller.save()
                        task?.let { t ->
                            val before = runCatching { TaskCode.dump(t) }.getOrNull()
                            TaskCodeDialog.showCardPicker(context, t) {
                                val after = runCatching { TaskCode.dump(t) }.getOrNull()
                                controller.onTaskCodeApplied(before, after)
                                Toast.makeText(context, R.string.task_code_applied, Toast.LENGTH_SHORT).show()
                            }
                        }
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
        if (secondRow) {
            Row(
                modifier = Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { controller.undo() },
                    enabled = canUndo,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(painterResource(R.drawable.icon_undo), contentDescription = "撤销")
                }
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = { controller.redo() },
                    enabled = canRedo,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(painterResource(R.drawable.icon_redo), contentDescription = "重做")
                }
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
private fun SearchField(
    state: BlueprintUiState,
    controller: BlueprintController,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    var text by remember { mutableStateOf(state.search.query) }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    BasicTextField(
        value = text,
        onValueChange = {
            text = it
            controller.updateSearch(it)
        },
        modifier = modifier
            .height(38.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(19.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .focusRequester(focusRequester),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { controller.stepSearch(0) }),
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) {
                    Text(
                        text = "搜索卡片/针脚",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                inner()
            }
        },
    )
}

@Composable
private fun SearchResultsPanel(
    state: BlueprintUiState,
    controller: BlueprintController,
    modifier: Modifier = Modifier,
) {
    val search = state.search
    if (!search.active || !search.resultsVisible) return
    val groups = remember(search.hits) {
        search.hits.withIndex().groupBy { it.value.actionId }.values.toList()
    }
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(max = 320.dp),
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (kind in SearchKind.entries) {
                    FilterChip(
                        selected = search.kind == kind,
                        onClick = { controller.setSearchKind(kind) },
                        label = {
                            Text(
                                when (kind) {
                                    SearchKind.ALL -> "全部"
                                    SearchKind.CARD -> "卡片"
                                    SearchKind.PIN -> "针脚"
                                }
                            )
                        },
                    )
                }
                FilterChip(
                    selected = search.caseSensitive,
                    onClick = { controller.toggleSearchCaseSensitive() },
                    label = { Text("Aa") },
                )
                FilterChip(
                    selected = search.regex,
                    onClick = { controller.toggleSearchRegex() },
                    label = { Text(".*") },
                )
                FilterChip(
                    selected = search.pinyin,
                    onClick = { controller.toggleSearchPinyin() },
                    label = { Text("拼") },
                )
                FilterChip(
                    selected = search.position,
                    onClick = { controller.toggleSearchPosition() },
                    label = { Text("位") },
                )
            }
            if (search.hits.isEmpty()) {
                Text(
                    text = "无结果",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LazyColumn {
                for (group in groups) {
                    item(key = "h${group.first().value.actionId}") {
                        Text(
                            text = group.first().value.title.substringBefore(" · "),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, top = 6.dp, bottom = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    items(group, key = { "i${it.index}" }) { indexed ->
                        val hit = indexed.value
                        val index = indexed.index
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (index == search.index) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    } else {
                                        Color.Transparent
                                    }
                                )
                                .clickable { controller.selectSearchHit(index) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = highlightText(
                                        if (hit.pinId != null) {
                                            hit.title.substringAfter(" · ", hit.title)
                                        } else {
                                            hit.title
                                        },
                                        search.query,
                                        search.caseSensitive,
                                        search.regex,
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (hit.detail.isNotBlank()) {
                                    Text(
                                        text = highlightText(
                                            hit.detail,
                                            search.query,
                                            search.caseSensitive,
                                            search.regex,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (hit.pinId != null) {
                                Text(
                                    text = "针脚",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun highlightText(
    text: String,
    query: String,
    caseSensitive: Boolean = false,
    regex: Boolean = false,
): AnnotatedString {
    val range = SearchMatcher.find(text, query.trim(), caseSensitive, regex)
        ?: return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        addStyle(
            SpanStyle(background = Color(0xFFFFE082), color = Color.Black),
            range.first,
            range.last + 1,
        )
    }
}

@Composable
private fun MenuRow(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(text)
    }
}

private fun runTask(context: android.content.Context, task: Task, state: BlueprintUiState) {
    val service = MainApplication.getInstance().service
    if (service == null || !service.isEnabled) {
        Toast.makeText(context, R.string.blueprint_run_hint, Toast.LENGTH_SHORT).show()
        return
    }
    val manual = task.getActions(ManualStartAction::class.java).firstOrNull() as? ManualStartAction
    if (manual != null) {
        // onStart/onFinish 只按本次 runnable 回调；启动被拒时不会亮起
        service.runTask(task, manual, object : ITaskListener {
            private var currentActionId: String? = null

            override fun onStart(runnable: TaskRunnable) {
                state.running[manual.id] = true
            }

            override fun onExecute(runnable: TaskRunnable, action: Action, progress: Int) {
                if (action.id == currentActionId) return
                currentActionId?.let { state.running.remove(it) }
                if (action.id != manual.id) state.running[action.id] = true
                currentActionId = action.id
            }

            override fun onFinish(runnable: TaskRunnable) {
                currentActionId?.let { state.running.remove(it) }
                state.running.remove(manual.id)
            }
        })
        return
    }
    val hasStart = task.getActions(StartAction::class.java).isNotEmpty()
    val hint = if (hasStart) R.string.blueprint_run_trigger_only else R.string.blueprint_run_no_manual
    Toast.makeText(context, hint, Toast.LENGTH_SHORT).show()
}
