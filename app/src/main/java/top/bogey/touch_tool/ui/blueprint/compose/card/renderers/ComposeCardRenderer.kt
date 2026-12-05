package top.bogey.touch_tool.ui.blueprint.compose.card.renderers

import androidx.compose.runtime.Composable
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.ActionInfo
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.card.CreateListActionCard
import top.bogey.touch_tool.ui.blueprint.card.CustomActionCard
import top.bogey.touch_tool.ui.blueprint.card.DynamicParamsActionCard
import top.bogey.touch_tool.ui.blueprint.card.DynamicPinsActionCard
import top.bogey.touch_tool.ui.blueprint.card.ExecuteCustomActionCard
import top.bogey.touch_tool.ui.blueprint.card.InputConfigActionCard
import top.bogey.touch_tool.ui.blueprint.card.ShowTextActionCard
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState

/**
 * 卡片渲染器（方案 §6.1）：按 `ActionInfo.cardClass` 分派，通用卡作为 fallback。
 * 渲染器只负责卡身视觉与局部交互，写模型仍走 [BlueprintController]。
 *
 * 卡片的标题/操作行/错误徽标/坐标文字由外壳统一绘制，Render 只画「卡身」内容，
 * 这样 8 类卡片的通用部件与手势保持一致（方案阶段 3「卡片专用视觉」只替换卡身）。
 */
interface ComposeCardRenderer {
    @Composable
    fun Render(
        action: Action,
        task: Task,
        state: BlueprintUiState,
        controller: BlueprintController,
    )
}

// 卡面形式：普通卡片 / 透明文本卡（ShowText）
enum class CardChrome { NORMAL, TRANSPARENT }

// 渲染器可选的卡面声明：外壳据此隐藏不适用的按钮或换用透明卡面
interface CardChromeAware {
    val chrome: CardChrome get() = CardChrome.NORMAL
    fun hideCopy(action: Action): Boolean = false
    fun hideExpand(action: Action): Boolean = false
}

/**
 * 按 `ActionInfo.getCardClass()` 选渲染器；未注册/未知动作落回通用卡。
 * 与经典 `CardFactory` 一样以卡片类为键，新增卡片类只需在此登记。
 */
object CardRendererRegistry {

    private val normal: ComposeCardRenderer = NormalCardRenderer

    fun forAction(action: Action): ComposeCardRenderer {
        val cardClass = ActionInfo.getActionInfo(action.type)?.cardClass ?: return normal
        return when (cardClass) {
            DynamicPinsActionCard::class.java -> DynamicPinsCardRenderer
            ShowTextActionCard::class.java -> ShowTextCardRenderer
            InputConfigActionCard::class.java -> InputConfigCardRenderer
            CustomActionCard::class.java -> CustomCardRenderer
            ExecuteCustomActionCard::class.java -> ExecuteCustomCardRenderer
            DynamicParamsActionCard::class.java -> DynamicParamsCardRenderer
            CreateListActionCard::class.java -> CreateListCardRenderer
            else -> normal
        }
    }

    // 通用卡 fallback（方案 §6.1：BlueprintCard 保留为 fallback）
    fun fallback(): ComposeCardRenderer = normal
}
