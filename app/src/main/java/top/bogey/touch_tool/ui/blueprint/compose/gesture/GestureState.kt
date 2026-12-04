package top.bogey.touch_tool.ui.blueprint.compose.gesture

// 画布单指/双指手势的状态机（方案 §5.6）
enum class GestureState {
    IDLE,
    PAN,
    DRAG_CARDS,
    DRAG_LINK,
    MARQUEE,
    LONG_PRESS,
    ZOOM,
}
