package top.bogey.touch_tool.ui.blueprint.compose.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 画布设计 token（方案阶段 3）：圆角、间距、字号、阴影与状态色集中在这里，
 * 卡片/针脚/面板都从 token 取值，避免各处硬编码导致视觉漂移。
 * 颜色仍以 MaterialTheme 动态主色为准，这里只固定「语义状态」与几何尺寸。
 */
object BlueprintTokens {
    // 几何
    val cardCorner = 12.dp
    val cardBorderWidth = 1.dp
    val cardBorderSelected = 2.dp
    val cardBorderRunning = 3.dp
    val cardElevation = 4.dp
    val cardElevationActive = 10.dp
    val panelCorner = 12.dp
    val panelElevation = 8.dp
    val slotSize = 18.dp
    val slotDotSize = 10.dp
    val pinRowHeight = 36.dp
    val cardHeaderHeight = 48.dp
    val cardActionHeight = 32.dp
    val gridDp = 12f

    // 字号
    val pinTitleSize = 10.sp
    val positionSize = 9.sp

    // 语义状态色（运行中绿、断连/无效目标红、连线目标高亮用主色）
    val running = Color(0xFF2E7D32)
    val invalidTarget = Color(0xFFC62828)
    val savedGroupHighlightAlpha = 0.10f

    // 动画节奏
    const val CAMERA_ANIM_MS = 220
    const val PIN_SHIFT_MS = 120
    const val NEIGHBOR_SHIFT_IN_MS = 140
    const val NEIGHBOR_SHIFT_OUT_MS = 180
    const val CARD_ENTER_MS = 140
}
