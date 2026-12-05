package top.bogey.touch_tool.ui.blueprint.compose.card

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import top.bogey.touch_tool.R
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.ActionInfo
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.PinInfo
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.TextEditDialog
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValue
import top.bogey.touch_tool.ui.blueprint.card.ShowTextActionCard
import kotlin.math.roundToInt

/**
 * 单张 Compose 卡片：标题/描述/四向针脚，宽度按网格取整；只组合视口内的卡由 CardLayer 负责。
 * 红线（方案 §0）：卡片是 composable，不画进 Canvas，保住中文文本/输入法/无障碍。
 */
@Composable
fun BlueprintCard(
    action: Action,
    task: Task,
    state: BlueprintUiState,
    controller: BlueprintController,
    gridPx: Float,
    enabled: Boolean,
) {
    // 订阅 revision：任务模型可变，UI 只靠它刷新
    @Suppress("UNUSED_VARIABLE") val revision = state.revision
    val selected = action.id in state.selection
    val context = LocalContext.current
    val sections = CardGeometry.sections(task, action)
    val cardWidthDp = CardGeometry.cardWidthDp(task, action)
    var descriptionDialog by remember(action.id) { mutableStateOf(false) }
    var cardCoordinates by remember(action.id) { mutableStateOf<LayoutCoordinates?>(null) }

    val expandIcon = when (action.expandType) {
        Action.ExpandType.NONE -> R.drawable.icon_visibility_off
        Action.ExpandType.HALF -> R.drawable.icon_symptoms
        Action.ExpandType.FULL -> R.drawable.icon_visibility
    }
    val sampleValue = sections.left.firstOrNull()?.pinValue()
        ?: sections.right.firstOrNull()?.pinValue()
    val accentInt = sampleValue?.let { PinInfo.getPinInfo(it)?.getColor(context) } ?: 0
    val accentColor = if (accentInt == 0) MaterialTheme.colorScheme.primary else Color(accentInt)
    val running = state.running[action.id] == true
    val cardZIndex = when {
        ActionInfo.getActionInfo(action.type)?.cardClass == ShowTextActionCard::class.java -> -1f
        selected -> 1f
        else -> 0f
    }

    Card(
        modifier = Modifier
            .zIndex(cardZIndex)
            .offset {
                // 读可观察位置表：拖动提交/撤销后由快照状态驱动重新布局
                val pos = state.positionOf(action)
                IntOffset(
                    (pos.x * gridPx).roundToInt(),
                    (pos.y * gridPx).roundToInt(),
                )
            }
            .graphicsLayer {
                // 拖动只动绘制层，不触发布局/槽位重算；连线端点读 state.drag 里的 pendingOffset
                val drag = state.drag
                if (drag != null && action.id in drag.actionIds) {
                    translationX = drag.pendingOffset.x
                    translationY = drag.pendingOffset.y
                }
            }
            .width(cardWidthDp.dp)
            .onGloballyPositioned { cardCoordinates = it }
            .onSizeChanged { state.updateCardSize(action.id, it) }
            // 不合并子节点：针脚/值控件需要独立可访问（方案 §5.8）
            .semantics {
                contentDescription = "卡片：${action.title.orEmpty()}" + if (running) "，运行中" else ""
                traversalIndex = (action.pos.y * 10000 + action.pos.x).toFloat()
                isTraversalGroup = true
                customActions = listOf(
                    CustomAccessibilityAction("展开或收起") {
                        controller.cycleExpand(action)
                        true
                    },
                    CustomAccessibilityAction(if (action.isLocked) "解锁" else "锁定") {
                        controller.toggleLock(action)
                        true
                    },
                    CustomAccessibilityAction("复制卡片") {
                        controller.duplicateActions(listOf(action), gridPx)
                        true
                    },
                    CustomAccessibilityAction("删除卡片") {
                        controller.removeActions(listOf(action))
                        true
                    },
                )
            },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = when {
            running -> BorderStroke(3.dp, Color(0xFF2E7D32))
            selected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        elevation = CardDefaults.cardElevation(defaultElevation = if (selected) 10.dp else 4.dp),
    ) {
        Column {
            // 标题行：图标 + 标题 + 展开
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(CardGeometry.HEADER_DP.dp)
                    .padding(start = 8.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val info = ActionInfo.getActionInfo(action.type)
                if (info != null) {
                    Icon(
                        painter = painterResource(info.icon),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp).alpha(0.55f),
                        tint = accentColor,
                    )
                }
                Text(
                    text = action.title.orEmpty(),
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (running) {
                    Text(
                        text = "运行中",
                        color = Color(0xFF2E7D32),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
                CardIconButton(expandIcon, "展开") { controller.cycleExpand(action) }
            }

            if (!action.description.isNullOrEmpty()) {
                Text(
                    text = action.description.orEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(CardGeometry.DESC_DP.dp)
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 8.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 操作行
            Row(
                modifier = Modifier.fillMaxWidth().height(CardGeometry.ACTION_DP.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CardIconButton(R.drawable.icon_edit, "编辑描述") { descriptionDialog = true }
                CardIconButton(
                    if (action.isLocked) R.drawable.icon_lock else R.drawable.icon_lock_open,
                    "锁定",
                ) { controller.toggleLock(action) }
                CardIconButton(R.drawable.icon_content_copy, "复制") {
                    controller.duplicateActions(listOf(action), gridPx)
                }
                CardIconButton(R.drawable.icon_delete, "删除") {
                    controller.removeActions(listOf(action))
                }
            }

            // 顶部执行针脚
            if (sections.top.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().height(CardGeometry.ROW_DP.dp)) {
                    sections.top.forEach { pin ->
                        ExecutePinPill(
                            pin, state, controller, accentColor,
                            cardCoordinates, action.pos.x * gridPx, action.pos.y * gridPx,
                        )
                    }
                }
            }

            // 左右值针脚
            if (sections.left.isNotEmpty() || sections.right.isNotEmpty()) {
                Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        sections.left.forEach { pin ->
                            ValuePinRow(
                                pin, task, state, controller, accentColor, enabled, true,
                                cardCoordinates, action.pos.x * gridPx, action.pos.y * gridPx,
                            )
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        sections.right.forEach { pin ->
                            ValuePinRow(
                                pin, task, state, controller, accentColor, enabled, false,
                                cardCoordinates, action.pos.x * gridPx, action.pos.y * gridPx,
                            )
                        }
                    }
                }
            }

            // 底部执行针脚
            if (sections.bottom.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().height(CardGeometry.ROW_DP.dp)) {
                    sections.bottom.forEach { pin ->
                        ExecutePinPill(
                            pin, state, controller, accentColor,
                            cardCoordinates, action.pos.x * gridPx, action.pos.y * gridPx,
                            bottom = true,
                        )
                    }
                }
            }
        }
    }

    if (descriptionDialog) {
        TextEditDialog(
            title = "编辑描述",
            initial = action.description.orEmpty(),
            numeric = false,
            multiline = true,
            onDismiss = { descriptionDialog = false },
            onConfirm = { text ->
                controller.setDescription(action, text.ifBlank { null })
                descriptionDialog = false
            },
        )
    }

}

@Composable
private fun CardIconButton(icon: Int, description: String, onClick: () -> Unit) {
    IconButton(modifier = Modifier.size(28.dp), onClick = onClick) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// 左右值针脚一行：槽点 + 标题 + 值控件；行高固定 36dp（方案 §5.3）
@Composable
private fun ValuePinRow(
    pin: Pin,
    task: Task,
    state: BlueprintUiState,
    controller: BlueprintController,
    accentColor: Color,
    enabled: Boolean,
    left: Boolean,
    cardCoordinates: LayoutCoordinates?,
    baseX: Float,
    baseY: Float,
) {
    var orderMenu by remember(pin.id) { mutableStateOf(false) }
    var dragOffset by remember(pin.id) { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val rowHeightPx = with(density) { CardGeometry.ROW_DP.dp.toPx() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(CardGeometry.ROW_DP.dp)
            .graphicsLayer { translationY = dragOffset },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (left) PinSlot(pin, state, controller, accentColor, cardCoordinates, baseX, baseY)
        Text(
            text = pin.title.orEmpty(),
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        PinEditor(
            pin = pin,
            task = task,
            enabled = enabled,
            revision = state.revision,
            onChanged = { controller.onPinValueChanged(pin) },
        )
        if (pin.isDynamic && !pin.isVertical) {
            val action = task.getAction(pin.ownerId.orEmpty())
            Box {
                Text(
                    text = "≡",
                    modifier = Modifier
                        .size(24.dp)
                        .pointerInput(pin.id, action?.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                // 先消费 down，避免长按同时触发卡片菜单
                                down.consume()
                                val start = down.position
                                val startTime = System.currentTimeMillis()
                                var longPressed = false
                                while (true) {
                                    val event = if (!longPressed) {
                                        val remaining = viewConfiguration.longPressTimeoutMillis -
                                            (System.currentTimeMillis() - startTime)
                                        if (remaining <= 0) {
                                            longPressed = true
                                            null
                                        } else {
                                            withTimeoutOrNull(remaining) { awaitPointerEvent() }
                                        }
                                    } else {
                                        awaitPointerEvent()
                                    }
                                    if (event == null) {
                                        longPressed = true
                                        continue
                                    }
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.changedToUpIgnoreConsumed()) {
                                        val steps = (dragOffset / rowHeightPx).roundToInt()
                                        dragOffset = 0f
                                        if (action != null && steps != 0) {
                                            val sign = if (steps > 0) 1 else -1
                                            repeat(abs(steps)) {
                                                controller.moveDynamicPin(action, pin, sign)
                                            }
                                        } else if (!longPressed &&
                                            (change.position - start).getDistance() <=
                                            viewConfiguration.touchSlop
                                        ) {
                                            // 短按才开菜单；长按但没拖动不弹菜单
                                            orderMenu = true
                                        }
                                        break
                                    }
                                    if (!longPressed) {
                                        if ((change.position - start).getDistance() >
                                            viewConfiguration.touchSlop
                                        ) {
                                            break
                                        }
                                    } else {
                                        change.consume()
                                        dragOffset += change.positionChange().y
                                    }
                                }
                            }
                        }
                        .semantics {
                            contentDescription = "针脚排序"
                            // 只给无障碍一个点击动作；触摸手势由 pointerInput 接管
                            onClick(label = "打开排序菜单") {
                                orderMenu = true
                                true
                            }
                        },
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                )
                DropdownMenu(expanded = orderMenu, onDismissRequest = { orderMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("上移") },
                        enabled = action != null && controller.canMoveDynamicPin(action, pin, -1),
                        onClick = {
                            orderMenu = false
                            action?.let { controller.moveDynamicPin(it, pin, -1) }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("下移") },
                        enabled = action != null && controller.canMoveDynamicPin(action, pin, 1),
                        onClick = {
                            orderMenu = false
                            action?.let { controller.moveDynamicPin(it, pin, 1) }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("删除针脚") },
                        enabled = action != null,
                        onClick = {
                            orderMenu = false
                            action?.let { controller.removeDynamicPin(it, pin) }
                        },
                    )
                }
            }
        } else if (pin.isDynamic) {
            IconButton(
                onClick = {
                    task.getAction(pin.ownerId.orEmpty())?.let { controller.removeDynamicPin(it, pin) }
                },
                modifier = Modifier.size(24.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.icon_close),
                    contentDescription = "删除针脚",
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        if (!left) PinSlot(pin, state, controller, accentColor, cardCoordinates, baseX, baseY)
    }
}

// 顶/底执行针脚：横向并排的小胶囊，槽点在上/下边缘
@Composable
private fun RowScope.ExecutePinPill(
    pin: Pin,
    state: BlueprintUiState,
    controller: BlueprintController,
    accentColor: Color,
    cardCoordinates: LayoutCoordinates?,
    baseX: Float,
    baseY: Float,
    bottom: Boolean = false,
) {
    Box(
        modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = pin.title.orEmpty().ifEmpty { "执行" },
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PinSlot(
            pin = pin,
            state = state,
            controller = controller,
            accentColor = accentColor,
            cardCoordinates = cardCoordinates,
            baseX = baseX,
            baseY = baseY,
            modifier = Modifier.align(if (bottom) Alignment.BottomCenter else Alignment.TopCenter),
        )
    }
}

// 槽点：只负责画与上报几何；拖动/命中由根手势统一处理
@Composable
private fun PinSlot(
    pin: Pin,
    state: BlueprintUiState,
    controller: BlueprintController,
    accentColor: Color,
    cardCoordinates: LayoutCoordinates?,
    baseX: Float,
    baseY: Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val linked = pin.isLinked
    Box(
        modifier = modifier
            .size(CardGeometry.SLOT_DP.dp)
            .semantics {
                val direction = if (pin.isOut) "输出" else "输入"
                val valueText = when (val value = pin.pinValue()) {
                    null -> "无值"
                    is PinExecute -> "执行"
                    else -> value.toString().orEmpty().takeIf {
                        it.isNotBlank() && !it.contains('@') && !it.startsWith("top.bogey")
                    } ?: "无值"
                }
                contentDescription = "${direction}针脚 ${pin.title.orEmpty()}，$valueText，" +
                    if (linked) "已连接" else "未连接"
                if (linked) {
                    customActions = listOf(
                        CustomAccessibilityAction("断开连接") {
                            controller.disconnect(pin)
                            true
                        },
                    )
                }
            }
            .onGloballyPositioned { coords ->
                val actionId = pin.ownerId ?: return@onGloballyPositioned
                if (state.drag?.actionIds?.contains(actionId) == true) return@onGloballyPositioned
                val card = cardCoordinates ?: return@onGloballyPositioned
                // 页面退出/卡片移除时 callback 可能晚到，detached 节点上算 boundingBox 会触发
                // "LayoutNode should be attached to an owner"，先判 attach
                if (!card.isAttached || !coords.isAttached) return@onGloballyPositioned
                // 槽位相对卡片的布局框（不含相机/绘制变换），再换算到内容坐标
                val relative = card.localBoundingBoxOf(coords, clipBounds = false)
                val left = baseX + relative.left
                val top = baseY + relative.top
                state.updatePinSlot(
                    pin.id,
                    android.graphics.RectF(
                        left,
                        top,
                        left + coords.size.width,
                        top + coords.size.height,
                    ),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(10.dp)) {
            val radius = size.minDimension / 2f
            if (linked) {
                drawCircle(accentColor, radius)
            } else {
                drawCircle(accentColor, radius, style = Stroke(width = density.density * 1.5f))
            }
        }
    }
}


