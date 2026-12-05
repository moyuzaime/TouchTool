package top.bogey.touch_tool.ui.blueprint.compose.card

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.ActionCheckResult
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintController
import top.bogey.touch_tool.ui.blueprint.compose.BlueprintUiState

/**
 * 卡片渲染上下文：等价于方案 §6.1 里 Render 的参数，
 * 供卡片外壳与共享部件（针脚行/槽点/按钮）读取，避免把一长串参数逐层传递。
 */
data class CardContext(
    val action: Action,
    val task: Task,
    val state: BlueprintUiState,
    val controller: BlueprintController,
    val enabled: Boolean,
    val accentColor: Color,
    val gridPx: Float,
    val density: Float,
)

val LocalCardContext = staticCompositionLocalOf<CardContext?> { null }

// 槽位几何宿主：卡片自己在内容坐标里的左上角 + 卡片 LayoutCoordinates
data class PinSlotHost(
    val coordinates: LayoutCoordinates?,
    val baseX: Float,
    val baseY: Float,
)

val LocalPinSlotHost = staticCompositionLocalOf<PinSlotHost?> { null }

// 卡片检查结果：错误/警告徽标用（方案阶段 1.2 的「卡片错误徽标」）
object CardCheck {
    fun importantResult(action: Action, task: Task): ActionCheckResult.Result? {
        return try {
            val result = ActionCheckResult()
            action.check(result, task)
            result.importantResult
        } catch (_: Exception) {
            null
        }
    }
}
