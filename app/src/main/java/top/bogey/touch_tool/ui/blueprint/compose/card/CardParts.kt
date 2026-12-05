package top.bogey.touch_tool.ui.blueprint.compose.card

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withTimeoutOrNull
import top.bogey.touch_tool.R
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import top.bogey.touch_tool.ui.blueprint.compose.util.PinRowReorder
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValue
import kotlin.math.roundToInt

/**
 * 卡片共享部件（方案阶段 1.2）：标题行/操作行/错误徽标/坐标文字/针脚行/槽点。
 * 8 类卡片渲染器只拼「卡身内容」，外壳与这些部件保持同一套视觉与手势。
 */

@Composable
fun CardIconButton(
    icon: Int,
    description: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    size: Int = 28,
    onClick: () -> Unit,
) {
    IconButton(modifier = Modifier.size(size.dp), onClick = onClick) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            modifier = Modifier.size(16.dp),
            tint = tint,
        )
    }
}

// 槽点：只负责画与上报几何；拖动/命中由根手势统一处理
@Composable
fun PinSlot(pin: Pin, modifier: Modifier = Modifier) {
    val ctx = LocalCardContext.current ?: return
    val host = LocalPinSlotHost.current
    val density = LocalDensity.current
    val linked = pin.isLinked
    // 拖线时的目标反馈（方案阶段 3）：合法目标描主色环，非法目标描红色环
    val preview = ctx.state.linkPreview
    var targetState = 0
    if (preview != null && preview.sourcePinId != pin.id) {
        val source = ctx.task.getAction(preview.sourceActionId)?.getPinById(preview.sourcePinId)
        targetState = when {
            source == null -> 0
            source.isOut != pin.isOut && source.linkAble(pin) -> 1
            else -> 2
        }
    }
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
                            ctx.controller.disconnect(pin)
                            true
                        },
                    )
                }
            }
            .onGloballyPositioned { coords ->
                val actionId = pin.ownerId ?: return@onGloballyPositioned
                if (ctx.state.drag?.actionIds?.contains(actionId) == true) return@onGloballyPositioned
                val card = host?.coordinates ?: return@onGloballyPositioned
                // 页面退出/卡片移除时 callback 可能晚到，detached 节点上算 boundingBox 会触发
                // "LayoutNode should be attached to an owner"，先判 attach
                if (!card.isAttached || !coords.isAttached) return@onGloballyPositioned
                // 槽位相对卡片的布局框（不含相机/绘制变换），再换算到内容坐标
                val relative = card.localBoundingBoxOf(coords, clipBounds = false)
                val left = host.baseX + relative.left
                val top = host.baseY + relative.top
                ctx.state.updatePinSlot(
                    pin.id,
                    android.graphics.RectF(left, top, left + coords.size.width, top + coords.size.height),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(CardGeometry.SLOT_DP.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = 5.dp.toPx()
            if (targetState == 1) {
                drawCircle(
                    ctx.accentColor.copy(alpha = 0.18f),
                    radius = radius * 1.8f,
                    center = center,
                )
                drawCircle(
                    ctx.accentColor,
                    radius = radius * 1.55f,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            } else if (targetState == 2) {
                drawCircle(
                    top.bogey.touch_tool.ui.blueprint.compose.theme.BlueprintTokens.invalidTarget,
                    radius = radius * 1.55f,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
            if (linked) {
                drawCircle(ctx.accentColor, radius, center)
            } else {
                drawCircle(
                    ctx.accentColor, radius, center,
                    style = Stroke(width = density.density * 1.5f),
                )
            }
        }
    }
}

// 一次添加多个针脚时同组并一行；拖动单位是一整行的高度
private fun rowUnitPins(action: top.bogey.touch_tool.bean.action.Action, pin: Pin): Int {
    val rows = PinRowReorder.rows(
        action.getPins(), pin.isVertical, pin.isOut, CardGeometry.effectiveGroupSize(action),
    )
    val row = rows.firstOrNull { row -> row.pins.any { it === pin } } ?: return 1
    return row.pins.size.coerceAtLeast(1)
}

/**
 * 长按拖动一行：标题/手柄区域可拖动，值控件与删除按钮不参与，避免抢编辑手势。
 * @param unitPx 一次换位对应的像素距离（水平行=行高，纵向执行针脚=胶囊宽度）
 */
@Composable
fun pinRowDragModifier(
    pin: Pin,
    action: top.bogey.touch_tool.bean.action.Action,
    unitPx: Float,
    horizontal: Boolean,
): Modifier {
    val ctx = LocalCardContext.current ?: return Modifier
    val haptic = LocalHapticFeedback.current
    return Modifier.pointerInput(pin.id, action.id, unitPx, horizontal) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // 先消费 down，避免长按同时触发卡片菜单
            down.consume()
            val startTime = System.currentTimeMillis()
            var longPressed = false
            var offset = 0f
            val startPosition = down.position

            fun beginDrag() {
                longPressed = true
                ctx.controller.startPinDrag(action, pin)
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }

            try {
                while (true) {
                    val event = if (!longPressed) {
                        val remaining = viewConfiguration.longPressTimeoutMillis -
                            (System.currentTimeMillis() - startTime)
                        if (remaining <= 0) {
                            beginDrag()
                            null
                        } else {
                            withTimeoutOrNull(remaining) { awaitPointerEvent() }
                        }
                    } else {
                        awaitPointerEvent()
                    }
                    if (event == null) {
                        if (!longPressed) beginDrag()
                        continue
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUpIgnoreConsumed()) {
                        val steps = (offset / unitPx).roundToInt()
                        ctx.controller.stopPinDrag(pin)
                        if (steps != 0) ctx.controller.moveDynamicPinRows(action, pin, steps)
                        break
                    }
                    if (!longPressed) {
                        if ((change.position - startPosition).getDistance() >
                            viewConfiguration.touchSlop
                        ) break
                    } else {
                        // 先取位移再消费，消费后 positionChange() 会变 0
                        val delta = change.positionChange()
                        change.consume()
                        offset += if (horizontal) delta.x else delta.y
                        ctx.controller.updatePinDragTarget(action, pin, offset, unitPx)
                    }
                }
            } finally {
                ctx.controller.stopPinDrag(pin)
            }
        }
    }
}

// 左右值针脚一行：槽点 + 标题 + 值控件；行高固定 36dp（方案 §5.3）
@Composable
fun ValuePinRow(
    pin: Pin,
    left: Boolean,
    rowUnitPins: Int = 1,
    showDelete: Boolean = true,
) {
    val ctx = LocalCardContext.current ?: return
    val state = ctx.state
    val density = LocalDensity.current
    val rowHeightPx = with(density) { CardGeometry.ROW_DP.dp.toPx() }
    var dragOffset by remember(pin.id) { mutableFloatStateOf(0f) }
    val action = ctx.task.getAction(pin.ownerId.orEmpty())
    val canDrag = action != null && pin.isDynamic && !pin.isVertical && ctx.enabled

    // 其它行让位预览；跨过半行才出现，松手后由数据换位接管
    val previewShiftDp = state.draggingPreviewShifts[pin.id] ?: 0f
    val previewShift by animateFloatAsState(
        targetValue = previewShiftDp,
        animationSpec = tween(120, easing = FastOutSlowInEasing),
        label = "pinPreviewShift",
    )
    // 未跨行时的 3dp 反向让位提示
    val neighborActive = state.draggingTargetPinId == pin.id
    val neighborOffsetDp by animateFloatAsState(
        targetValue = if (neighborActive) state.draggingTargetOffsetDp else 0f,
        animationSpec = tween(
            durationMillis = if (neighborActive) 140 else 180,
            easing = FastOutSlowInEasing,
        ),
        label = "pinNeighborOffset",
    )
    val dragActive = state.draggingPinId == pin.id
    val dragModifier = if (canDrag && action != null) {
        pinRowDragModifier(pin, action, rowHeightPx * rowUnitPins, horizontal = false)
    } else {
        Modifier
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(CardGeometry.ROW_DP.dp)
            .graphicsLayer {
                translationY = dragOffset +
                    previewShift * density.density +
                    neighborOffsetDp * density.density
                shadowElevation = if (dragActive) 8.dp.toPx() else 0f
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (left) PinSlot(pin)
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(dragModifier)
                .then(
                    if (canDrag) {
                        Modifier.semantics {
                            contentDescription = "长按拖动排序"
                            // 无障碍无法拖动：提供整行上移/下移的自定义动作（方案阶段 3）
                            customActions = listOf(
                                CustomAccessibilityAction("向上移动一行") {
                                    ctx.controller.moveDynamicPinRows(action, pin, -1)
                                    true
                                },
                                CustomAccessibilityAction("向下移动一行") {
                                    ctx.controller.moveDynamicPinRows(action, pin, 1)
                                    true
                                },
                            )
                        }
                    } else {
                        Modifier
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = pin.title.orEmpty(),
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (pin.isDynamic && !pin.isVertical) {
                Text(
                    text = "≡",
                    modifier = Modifier.size(28.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        PinEditor(
            pin = pin,
            task = ctx.task,
            enabled = ctx.enabled,
            revision = state.revision,
            onChanged = { ctx.controller.onPinValueChanged(pin) },
        )
        if (showDelete && pin.isDynamic && action != null) {
            IconButton(
                onClick = { ctx.controller.removeDynamicPin(action, pin) },
                modifier = Modifier.size(24.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.icon_close),
                    contentDescription = "删除针脚",
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        if (!left) PinSlot(pin)
    }
}

// 顶/底执行针脚：横向并排的小胶囊，槽点在上/下边缘
@Composable
fun RowScope.ExecutePinPill(pin: Pin, bottom: Boolean = false) {
    val ctx = LocalCardContext.current ?: return
    val density = LocalDensity.current
    val state = ctx.state
    val action = ctx.task.getAction(pin.ownerId.orEmpty())
    val canDrag = action != null && pin.isDynamic && pin.isVertical && ctx.enabled
    var dragOffset by remember(pin.id) { mutableFloatStateOf(0f) }
    val previewShiftDp = state.draggingPreviewShifts[pin.id] ?: 0f
    val previewShift by animateFloatAsState(
        targetValue = previewShiftDp,
        animationSpec = tween(120, easing = FastOutSlowInEasing),
        label = "executePinPreviewShift",
    )
    val pillWidthPx = with(density) { 88.dp.toPx() }
    val dragModifier = if (canDrag && action != null) {
        pinRowDragModifier(pin, action, pillWidthPx, horizontal = true)
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(horizontal = 4.dp)
            .graphicsLayer {
                translationX = dragOffset + previewShift * density.density
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .then(dragModifier)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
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
            modifier = Modifier.align(if (bottom) Alignment.BottomCenter else Alignment.TopCenter),
        )
    }
}

// 通用四向针脚布局：normal 卡片与多个专有卡片共用
@Composable
fun NormalPinSections(action: top.bogey.touch_tool.bean.action.Action) {
    val ctx = LocalCardContext.current ?: return
    val sections = CardGeometry.sections(ctx.task, action)
    PinColumns(
        top = sections.top,
        left = sections.left,
        right = sections.right,
        bottom = sections.bottom,
        groupSize = CardGeometry.effectiveGroupSize(action),
    )
}

// 显式四向针脚布局：专有卡片把自己管理的动态针脚排除后，剩余针脚仍按四向排布
@Composable
fun PinColumns(
    top: List<Pin>,
    left: List<Pin>,
    right: List<Pin>,
    bottom: List<Pin>,
    groupSize: Int = 1,
) {
    if (top.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().height(CardGeometry.ROW_DP.dp)) {
            top.forEach { key(it.id) { ExecutePinPill(it) } }
        }
    }

    if (left.isNotEmpty() || right.isNotEmpty()) {
        val leftRows = PinRowReorder.rows(left, false, false, groupSize)
        val rightRows = PinRowReorder.rows(right, false, true, groupSize)
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                for (row in leftRows) {
                    for (pin in row.pins) {
                        key(pin.id) { ValuePinRow(pin, left = true, rowUnitPins = row.pins.size) }
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                for (row in rightRows) {
                    for (pin in row.pins) {
                        key(pin.id) { ValuePinRow(pin, left = false, rowUnitPins = row.pins.size) }
                    }
                }
            }
        }
    }

    if (bottom.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().height(CardGeometry.ROW_DP.dp)) {
            bottom.forEach { key(it.id) { ExecutePinPill(it, bottom = true) } }
        }
    }
}

// 只渲染指定针脚集合（专有卡片排除自己管理的动态针脚后剩余的部分）
@Composable
fun PinsOfAction(
    pins: List<Pin>,
    left: Boolean,
    rowUnitPins: Int = 1,
) {
    for (pin in pins) {
        key(pin.id) { ValuePinRow(pin, left = left, rowUnitPins = rowUnitPins) }
    }
}

// 「＋ 添加针脚」行：专有卡片自己管理动态针脚列表时使用
@Composable
fun CardAddPinRow(text: String = "＋ 添加针脚", enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(CardGeometry.ACTION_DP.dp)
            .clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

// 错误/警告徽标：与经典 errorText 一致，取「错误 > 警告 > 提示」里最重的一条
@Composable
fun CardErrorBadge(message: String, background: Color, foreground: Color) {
    Text(
        text = message,
        modifier = Modifier
            .fillMaxWidth()
            .height(CardGeometry.ACTION_DP.dp)
            .background(background)
            .padding(horizontal = 8.dp),
        color = foreground,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

// 网格坐标文字：经典 posView 在卡片右下角
@Composable
fun CardPositionText(x: Int, y: Int) {
    Text(
        text = "$x,$y",
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp),
        textAlign = TextAlign.End,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        maxLines = 1,
    )
}
