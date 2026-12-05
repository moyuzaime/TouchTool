package top.bogey.touch_tool.ui.blueprint.compose.card

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import top.bogey.touch_tool.R
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.ActionCheckResult
import top.bogey.touch_tool.bean.action.ActionInfo
import top.bogey.touch_tool.bean.pin.PinInfo
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.card.ShowTextActionCard
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState
import top.bogey.touch_tool.ui.blueprint.compose.card.editors.TextEditDialog
import top.bogey.touch_tool.ui.blueprint.compose.card.renderers.CardChrome
import top.bogey.touch_tool.ui.blueprint.compose.card.renderers.CardChromeAware
import top.bogey.touch_tool.ui.blueprint.compose.card.renderers.CardRendererRegistry
import top.bogey.touch_tool.ui.blueprint.compose.card.renderers.ShowTextCardRenderer
import top.bogey.touch_tool.ui.blueprint.compose.theme.BlueprintTokens
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValue
import top.bogey.touch_tool.utils.DisplayUtil
import kotlin.math.roundToInt

/**
 * 单张 Compose 卡片外壳：标题/描述/操作行/错误徽标/坐标文字 + 渲染器卡身。
 * 只组合视口内的卡由 CardLayer 负责。
 * 红线（方案 §0）：卡片是 composable，不画进 Canvas，保住中文文本/输入法/无障碍。
 *
 * 状态优先级（方案阶段 1.2）：错误 > 运行中 > 选中 > 暂存组高亮 > 普通。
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
    val running = state.running[action.id] == true
    val highlighted = state.savedGroupHighlight.contains(action.id)
    val context = LocalContext.current
    val density = LocalDensity.current
    val renderer = remember(action.type) { CardRendererRegistry.forAction(action) }
    val chromeAware = renderer as? CardChromeAware
    val chrome = chromeAware?.chrome ?: CardChrome.NORMAL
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
    // 检查结果缓存：每次重组调 action.check 代价高，按动作 id + revision 缓存
    val checkResult = remember(action.id, revision) { CardCheck.importantResult(action, task) }
    val hasError = checkResult?.type == ActionCheckResult.ResultType.ERROR
    val cardZIndex = when {
        ActionInfo.getActionInfo(action.type)?.cardClass == ShowTextActionCard::class.java -> -1f
        selected || running -> 1f
        else -> 0f
    }
    val border = when {
        hasError -> BorderStroke(BlueprintTokens.cardBorderSelected, MaterialTheme.colorScheme.error)
        running -> BorderStroke(BlueprintTokens.cardBorderRunning, BlueprintTokens.running)
        selected -> BorderStroke(BlueprintTokens.cardBorderSelected, MaterialTheme.colorScheme.primary)
        highlighted -> BorderStroke(BlueprintTokens.cardBorderSelected, MaterialTheme.colorScheme.tertiary)
        else -> BorderStroke(BlueprintTokens.cardBorderWidth, MaterialTheme.colorScheme.outlineVariant)
    }
    // 卡片入场动画（方案阶段 3）：只在首次组合时淡入并轻微放大
    var appeared by remember(action.id) { mutableStateOf(false) }
    LaunchedEffect(action.id) { appeared = true }
    val appearScale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.94f,
        animationSpec = tween(BlueprintTokens.CARD_ENTER_MS),
        label = "cardAppearScale",
    )
    val appearAlpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(BlueprintTokens.CARD_ENTER_MS),
        label = "cardAppearAlpha",
    )
    val cardContext = CardContext(
        action = action,
        task = task,
        state = state,
        controller = controller,
        enabled = enabled,
        accentColor = accentColor,
        gridPx = gridPx,
        density = density.density,
    )
    val showTextSize = if (chrome == CardChrome.TRANSPARENT) {
        CardGeometry.showTextSize(action, density.density)
    } else {
        null
    }

    Card(
        modifier = Modifier
            .zIndex(cardZIndex)
            .offset {
                // 读可观察位置表：拖动提交/撤销后由快照状态驱动重新布局
                val pos = state.positionOf(action)
                IntOffset((pos.x * gridPx).roundToInt(), (pos.y * gridPx).roundToInt())
            }
            .graphicsLayer {
                // 拖动只动绘制层，不触发布局/槽位重算；连线端点读 state.drag 里的 pendingOffset
                val drag = state.drag
                if (drag != null && action.id in drag.actionIds) {
                    translationX = drag.pendingOffset.x
                    translationY = drag.pendingOffset.y
                }
                scaleX = appearScale
                scaleY = appearScale
                alpha = appearAlpha
            }
            .then(
                if (showTextSize != null) {
                    Modifier
                        .width((showTextSize.width / density.density).dp)
                        .height((showTextSize.height / density.density).dp)
                } else if (chrome == CardChrome.TRANSPARENT) {
                    Modifier.width(
                        (ShowTextCardRenderer.DEFAULT_WIDTH_GRID * CardGeometry.GRID_DP).dp
                    ).height(
                        (ShowTextCardRenderer.DEFAULT_HEIGHT_GRID * CardGeometry.GRID_DP).dp
                    )
                } else {
                    Modifier.width(cardWidthDp.dp)
                }
            )
            .onGloballyPositioned { cardCoordinates = it }
            .onSizeChanged { state.updateCardSize(action.id, it) }
            // 不合并子节点：针脚/值控件需要独立可访问（方案 §5.8）
            .semantics {
                contentDescription = "卡片：${action.title.orEmpty()}" + if (running) "，运行中" else ""
                traversalIndex = (action.pos.y * 10000 + action.pos.x).toFloat()
                isTraversalGroup = true
                customActions = buildList {
                    if (chromeAware?.hideExpand(action) != true) {
                        add(
                            CustomAccessibilityAction("展开或收起") {
                                controller.cycleExpand(action)
                                true
                            }
                        )
                    }
                    add(
                        CustomAccessibilityAction(if (action.isLocked) "解锁" else "锁定") {
                            controller.toggleLock(action)
                            true
                        }
                    )
                    if (chromeAware?.hideCopy(action) != true) {
                        add(
                            CustomAccessibilityAction("复制卡片") {
                                controller.duplicateActions(listOf(action), gridPx)
                                true
                            }
                        )
                    }
                    add(
                        CustomAccessibilityAction("删除卡片") {
                            controller.removeActions(listOf(action))
                            true
                        }
                    )
                }
            },
        colors = CardDefaults.cardColors(
            containerColor = if (chrome == CardChrome.TRANSPARENT) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        shape = RoundedCornerShape(BlueprintTokens.cardCorner),
        border = border,
        elevation = CardDefaults.cardElevation(
            defaultElevation = when {
                running || selected -> BlueprintTokens.cardElevationActive
                else -> BlueprintTokens.cardElevation
            }
        ),
    ) {
        CompositionLocalProvider(
            LocalCardContext provides cardContext,
            LocalPinSlotHost provides PinSlotHost(
                coordinates = cardCoordinates,
                baseX = action.pos.x * gridPx,
                baseY = action.pos.y * gridPx,
            ),
            LocalBlueprintController provides controller,
        ) {
            if (chrome == CardChrome.TRANSPARENT) {
                Box(Modifier.fillMaxSize()) {
                    renderer.Render(action, task, state, controller)
                }
            } else {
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
                                color = BlueprintTokens.running,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                        }
                        if (chromeAware?.hideExpand(action) != true) {
                            CardIconButton(expandIcon, "展开") { controller.cycleExpand(action) }
                        }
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

                    // 操作行：描述 / 锁定 / 复制 / 删除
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
                        if (chromeAware?.hideCopy(action) != true) {
                            CardIconButton(R.drawable.icon_content_copy, "复制") {
                                controller.duplicateActions(listOf(action), gridPx)
                            }
                        }
                        CardIconButton(R.drawable.icon_delete, "删除") {
                            controller.removeActions(listOf(action))
                        }
                    }

                    checkResult?.let { result ->
                        // 个别检查结果没有文案资源（msg=0），退化成通用提示，避免 getString(0) 抛异常
                        val message = if (result.msg == 0) "检查未通过" else context.getString(result.msg)
                        CardErrorBadge(
                            message = message,
                            background = Color(
                                DisplayUtil.getAttrColor(context, result.type.backgroundColor)
                            ),
                            foreground = Color(
                                DisplayUtil.getAttrColor(context, result.type.textColor)
                            ),
                        )
                    }

                    renderer.Render(action, task, state, controller)

                    CardPositionText(action.pos.x, action.pos.y)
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
