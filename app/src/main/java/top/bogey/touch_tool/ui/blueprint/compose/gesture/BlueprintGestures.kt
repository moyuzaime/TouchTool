package top.bogey.touch_tool.ui.blueprint.compose.gesture

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlinx.coroutines.withTimeoutOrNull
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.MarqueeSession

/**
 * 画布手势：单指空白平移、双指缩放、拖卡、拖针脚连线、长按卡片菜单、长按空白框选。
 * 根 pointerInput 只在子控件未消费时工作（awaitFirstDown(requireUnconsumed = true)）。
 */
const val DOUBLE_TAP_TIMEOUT_MS = 300L

suspend fun PointerInputScope.blueprintGestures(
    state: BlueprintUiState,
    controller: BlueprintController,
    gridPx: Float,
    density: Float,
    onTap: () -> Unit = {},
) {
    awaitEachGesture {
        // 上个手势可能被对话框/窗口切换打断，先清掉残留中间态，避免虚框卡在画布上
        if (state.drag != null) controller.cancelDrag()
        if (state.linkPreview != null) controller.cancelLink()
        state.marquee = null
        state.pointerScreen = null
        val down = awaitFirstDown(requireUnconsumed = true)
        // 点画布（卡片/空白）时收起内联编辑焦点；点输入框自身会先消费 down，不会走到这里
        onTap()
        state.pointerScreen = down.position
        val task = controller.task ?: return@awaitEachGesture
        val downContent = state.camera.screenToContent(down.position)
        val pinHits = CanvasHitTester.buildPinHits(task, state, gridPx, density)
        val cardHits = CanvasHitTester.buildCardHits(task, state, gridPx, density)
        val pinHit = CanvasHitTester.hitPin(pinHits, downContent)
        val cardHit = CanvasHitTester.hitCard(cardHits, downContent)

        var mode = GestureState.IDLE
        var cardPending = false
        var blankPending = false
        var targetPinId: String? = null
        var sourcePin: Pin? = null
        var linkTargetHits = emptyList<HitPin>()
        var lastPosition = down.position
        var total = Offset.Zero
        var longPressHandled = false
        val longPressStart = System.currentTimeMillis()

        when {
            pinHit != null -> {
                mode = GestureState.DRAG_LINK
                val action = task.getAction(pinHit.actionId)
                val pin = action?.getPinById(pinHit.pinId)
                if (pin != null) {
                    sourcePin = pin
                    // 只保留方向/类型可连的目标，避免扩大的命中区吸到不可连针脚
                    linkTargetHits = pinHits.filter { hit ->
                        val target = task.getAction(hit.actionId)?.getPinById(hit.pinId)
                        target != null && pin.linkAble(target)
                    }
                    controller.beginLink(pin, pinHit.bounds.center)
                } else {
                    mode = GestureState.IDLE
                }
            }

            cardHit != null -> {
                cardPending = true
                if (cardHit.actionId !in state.selection) {
                    controller.select(setOf(cardHit.actionId))
                }
            }

            else -> blankPending = true
        }

        while (true) {
            val event = if (!longPressHandled && (cardPending || blankPending) && mode == GestureState.IDLE) {
                val remaining = viewConfiguration.longPressTimeoutMillis -
                    (System.currentTimeMillis() - longPressStart)
                if (remaining <= 0L) null else withTimeoutOrNull(remaining) { awaitPointerEvent() }
            } else {
                awaitPointerEvent()
            }

            if (event == null) {
                longPressHandled = true
                if (total.getDistance() <= viewConfiguration.touchSlop) {
                    if (cardPending && cardHit != null) {
                        state.cardMenuActionId = cardHit.actionId
                        mode = GestureState.LONG_PRESS
                    } else if (blankPending) {
                        mode = GestureState.MARQUEE
                        state.marquee = MarqueeSession(downContent, downContent)
                    }
                }
                continue
            }

            val changes = event.changes
            if (changes.isEmpty()) break

            // 双指缩放/平移
            if (changes.size >= 2) {
                longPressHandled = true
                if (mode == GestureState.DRAG_CARDS) controller.cancelDrag()
                if (mode == GestureState.DRAG_LINK) controller.cancelLink()
                if (mode == GestureState.MARQUEE) state.marquee = null
                mode = GestureState.ZOOM

                val zoom = event.calculateZoom()
                val centroid = event.calculateCentroid(useCurrent = true)
                val pan = event.calculatePan()
                var camera = state.camera
                if (zoom != 1f && centroid != Offset.Unspecified) {
                    camera = camera.zoomAt(centroid, camera.scale * zoom)
                }
                if (pan != Offset.Zero) camera = camera.panBy(pan)
                state.camera = camera
                changes.forEach { it.consume() }
                continue
            }

            val change = changes.firstOrNull { it.id == down.id } ?: changes.first()
            state.pointerScreen = change.position
            if (!change.pressed) {
                // 抬手指：结束当前手势
                when (mode) {
                    GestureState.DRAG_CARDS -> controller.commitDrag(gridPx)
                    GestureState.DRAG_LINK -> {
                        if (targetPinId != null) {
                            controller.finishLink(targetPinId)
                        } else {
                            controller.cancelLink()
                            // 单点（未拖动）：等 300ms 没有第二次点击才跟随连线，双击＝断开确认
                            if (sourcePin != null &&
                                total.getDistance() <= viewConfiguration.touchSlop
                            ) {
                                controller.onPinTap(sourcePin)
                            }
                        }
                    }

                    GestureState.MARQUEE -> {
                        val marquee = state.marquee
                        state.marquee = null
                        if (marquee != null) {
                            controller.select(
                                CanvasHitTester.marqueeSelect(cardHits, marquee.rect).toSet()
                            )
                        }
                    }

                    GestureState.PAN, GestureState.LONG_PRESS, GestureState.ZOOM -> Unit
                    GestureState.IDLE -> {
                        if (blankPending && total.getDistance() <= viewConfiguration.touchSlop) {
                            // 空白双击：适配全部 ↔ 1x（方案阶段 2.4）
                            val now = System.currentTimeMillis()
                            if (now - state.lastCanvasTapTime in 1..DOUBLE_TAP_TIMEOUT_MS) {
                                state.lastCanvasTapTime = 0L
                                controller.toggleDoubleTapFit(gridPx, density)
                            } else {
                                state.lastCanvasTapTime = now
                                controller.clearSelection()
                            }
                        }
                    }
                }
                if (mode == GestureState.DRAG_CARDS) controller.cancelDrag()
                if (mode == GestureState.DRAG_LINK) controller.cancelLink()
                break
            }

            // 缩放后只剩一根手指：切回平移，位置基准重置，避免跳一下
            if (mode == GestureState.ZOOM) {
                mode = GestureState.PAN
                lastPosition = change.position
                continue
            }

            val delta = change.position - lastPosition
            lastPosition = change.position
            total += delta
            if (!longPressHandled && total.getDistance() > viewConfiguration.touchSlop) {
                longPressHandled = true
            }

            when (mode) {
                GestureState.IDLE -> {
                    if (cardPending && total.getDistance() > viewConfiguration.touchSlop) {
                        controller.beginDrag(state.selection, task.getActions())
                        mode = GestureState.DRAG_CARDS
                        controller.updateDrag(delta / state.camera.scale)
                    } else if (blankPending && total.getDistance() > viewConfiguration.touchSlop) {
                        mode = GestureState.PAN
                        state.camera = state.camera.panBy(delta)
                    }
                }

                GestureState.PAN -> state.camera = state.camera.panBy(delta)

                GestureState.DRAG_CARDS -> controller.updateDrag(delta / state.camera.scale)

                GestureState.DRAG_LINK -> {
                    val content = state.camera.screenToContent(change.position)
                    val hit = CanvasHitTester.hitPin(linkTargetHits, content)
                    targetPinId = hit?.pinId
                    controller.updateLink(content, targetPinId)
                }

                GestureState.MARQUEE -> {
                    val marquee = state.marquee
                    if (marquee != null) {
                        state.marquee = marquee.copy(
                            currentContent = state.camera.screenToContent(change.position)
                        )
                    }
                }

                else -> Unit
            }

            if (mode != GestureState.IDLE) change.consume()
        }

        // 手势被系统取消时清理中间态
        if (state.drag != null && mode != GestureState.DRAG_CARDS) controller.cancelDrag()
        if (state.linkPreview != null && mode != GestureState.DRAG_LINK) controller.cancelLink()
        if (state.marquee != null && mode != GestureState.MARQUEE) state.marquee = null
        state.pointerScreen = null
    }
}
