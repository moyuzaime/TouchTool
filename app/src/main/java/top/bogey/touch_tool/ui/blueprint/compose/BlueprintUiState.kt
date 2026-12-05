package top.bogey.touch_tool.ui.blueprint.compose

import android.graphics.Point
import android.graphics.RectF
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.save.SavedCardGroup
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.ui.blueprint.compose.canvas.CameraState
import java.io.File

// 拖动中的卡片：结束才写 action.pos，中间态只留在 state.drag
data class DragSession(
    val actionIds: Set<String>,
    val startPositions: Map<String, Point>,
    val pendingOffset: Offset = Offset.Zero,
    val moved: Boolean = false,
)

// 拖针脚连线时的预览线
data class LinkPreview(
    val sourcePinId: String,
    val sourceActionId: String,
    val fromOut: Boolean,
    val vertical: Boolean,
    val startContent: Offset,
    val pointerContent: Offset,
    val targetPinId: String? = null,
)

data class MarqueeSession(
    val startContent: Offset,
    val currentContent: Offset,
) {
    val rect: Rect
        get() = Rect(
            minOf(startContent.x, currentContent.x),
            minOf(startContent.y, currentContent.y),
            maxOf(startContent.x, currentContent.x),
            maxOf(startContent.y, currentContent.y),
        )
}

data class SearchHit(
    val actionId: String,
    val pinId: String?,
    val title: String,
    val detail: String,
)

enum class SearchKind { ALL, CARD, PIN }

data class SearchState(
    val active: Boolean = false,
    val query: String = "",
    val kind: SearchKind = SearchKind.ALL,
    val caseSensitive: Boolean = false,
    val regex: Boolean = false,
    val pinyin: Boolean = false,
    val position: Boolean = false,
    val hits: List<SearchHit> = emptyList(),
    val index: Int = 0,
    // 结果面板是否展开；点结果/上一个/下一个后收起，避免挡住刚居中的卡片
    val resultsVisible: Boolean = false,
) {
    val current: SearchHit? get() = hits.getOrNull(index)
}

// 复制组：多个命名剪贴板（方案阶段 1.5）；actions 为已断外部连线、保留组内连线的副本
data class CopyGroup(
    val name: String,
    val actions: List<Action>,
    val links: List<Pair<Pair<Int, Int>, Pair<Int, Int>>>,
) {
    val size: Int get() = actions.size
}

// 顶栏/更多菜单里跟随针脚连线跳转后保存的相机位置（方案阶段 2.3 跳回）
data class JumpBackState(
    val camera: CameraState,
    val sourcePinKey: String,
)

// 相机动画请求：token 变化时由 Screen 做一次 220ms 动画（跳边/跳回/聚焦/适配）
data class CameraRequest(
    val camera: CameraState,
    val token: Int,
)

// 多条连线时先选一条再跳转
data class LinkFocusTarget(
    val targetPinKey: String,
    val label: String,
)

// 原始尺寸长截图的进度与结果（方案 §6.4）
data class CaptureState(
    val running: Boolean = false,
    val progress: Float = 0f,
    val file: File? = null,
    val width: Int = 0,
    val height: Int = 0,
    val preview: android.graphics.Bitmap? = null,
    val failed: Boolean = false,
)

/**
 * 画布的所有 UI 中间态。任务模型本身可变，但 Compose 只观察这里；
 * 写模型一律走 BlueprintController，外部变更靠 revision bump 刷新。
 */
@Stable
class BlueprintUiState {
    var taskId by mutableStateOf<String?>(null)
    var title by mutableStateOf("")
    var camera by mutableStateOf(CameraState())
    var selection by mutableStateOf<Set<String>>(emptySet())
    var revision by mutableIntStateOf(0)
    var drag by mutableStateOf<DragSession?>(null)
    // 当前指针屏幕位置；边缘自动滚动用它判断靠近哪条边
    var pointerScreen by mutableStateOf<Offset?>(null)
    var linkPreview by mutableStateOf<LinkPreview?>(null)
    var editingPinId by mutableStateOf<String?>(null)
    var search by mutableStateOf(SearchState())
    // 搜索/定位请求：token 变化时由 Screen 做一次相机动画
    var focusActionId by mutableStateOf<String?>(null)
    var focusToken by mutableIntStateOf(0)
    var showEditTools by mutableStateOf(false)
    var viewport by mutableStateOf(IntSize.Zero)
    var loaded by mutableStateOf(false)
    var loadFailed by mutableStateOf(false)
    var marquee by mutableStateOf<MarqueeSession?>(null)
    var cardMenuActionId by mutableStateOf<String?>(null)
    // 点按已连接针脚时弹出的「断开连接」菜单；存 ownerId|pinId
    var pinMenuKey by mutableStateOf<String?>(null)
    // 正在拖动的动态针脚，以及当前拖动方向上唯一的换位目标；只驱动该目标的反向让位
    var draggingPinId by mutableStateOf<String?>(null)
    var draggingTargetPinId by mutableStateOf<String?>(null)
    var draggingTargetOffsetDp by mutableFloatStateOf(0f)
    // 拖动中行的让位预览（dp）：不写数据，只在松手后真正换位
    var draggingPreviewShifts by mutableStateOf<Map<String, Float>>(emptyMap())
    var captureRect by mutableStateOf<RectF?>(null)

    // ===== 阶段 1.1 任务栈 / 跳回 =====
    // 当前任务在栈里的深度（ViewModel 的 BlueprintTaskStack 镜像，供顶栏判断返回）
    var stackDepth by mutableIntStateOf(0)
    // 跟随连线跳转前的相机位置；非空时顶栏显示「跳回」
    var jumpBack by mutableStateOf<JumpBackState?>(null)
    // 多条连线时的分支选择框
    var linkFocusTargets by mutableStateOf<List<LinkFocusTarget>?>(null)
    var linkFocusSourceKey by mutableStateOf<String?>(null)
    // 相机动画请求（跳边/跳回/聚焦/适配都由它驱动）
    var cameraRequest by mutableStateOf<CameraRequest?>(null)
    // 单点/双击针脚：等 300ms 没有第二次点击才跳转（与经典页一致）
    var pendingPinTapKey by mutableStateOf<String?>(null)
    var pendingPinTapToken by mutableIntStateOf(0)

    // ===== 阶段 2 辅助工具 / 长截图 =====
    // 方向盘中心模式：true=跳到边界，false=平移一屏
    var steeringJumpEnabled by mutableStateOf(false)
    var capture by mutableStateOf<CaptureState?>(null)
    // 空白处双击判断（非快照状态，只在手势里读写）
    var lastCanvasTapTime: Long = 0L

    // ===== 阶段 1.5 复制组 / 暂存组 =====
    var copyGroups by mutableStateOf<List<CopyGroup>>(emptyList())
    var copyGroupPanelOpen by mutableStateOf(false)
    var savedGroups by mutableStateOf<List<SavedCardGroup>>(emptyList())
    // 暂存组高亮的组下标（-1=无）；卡片高亮集合由它解析
    var highlightedGroup by mutableIntStateOf(-1)
    var savedGroupPanelOpen by mutableStateOf(false)

    // 尺寸/槽位变化只 bump 几何代际，连线缓存据此失效；不参与卡片的粗粒度重组
    var geometryVersion by mutableIntStateOf(0)
        private set

    val cardSizes = mutableStateMapOf<String, IntSize>()
    // action.pos 不是快照状态；卡片位置另存一份可观察的网格坐标，拖动/撤销后才会触发重新布局
    val cardPositions = mutableStateMapOf<String, IntOffset>()
    val pinSlots = mutableStateMapOf<String, RectF>()
    val running = mutableStateMapOf<String, Boolean>()
    // 暂存组高亮的卡片（只影响视觉，不写模型）
    val savedGroupHighlight = mutableStateListOf<String>()

    fun positionOf(action: Action): IntOffset =
        cardPositions[action.id] ?: IntOffset(action.pos.x, action.pos.y)

    fun updatePosition(actionId: String, x: Int, y: Int) {
        val next = IntOffset(x, y)
        if (cardPositions[actionId] == next) return
        cardPositions[actionId] = next
        geometryVersion++
    }

    // 任务模型整体变化（加载、撤销、外部 apply）后按 action.pos 重建位置表
    fun syncPositions(task: Task?) {
        cardPositions.clear()
        if (task != null) {
            for (action in task.getActions()) {
                if (action == null) continue
                cardPositions[action.id] = IntOffset(action.pos.x, action.pos.y)
            }
        }
        geometryVersion++
    }

    fun updateCardSize(actionId: String, size: IntSize) {
        if (cardSizes[actionId] == size) return
        cardSizes[actionId] = size
        geometryVersion++
    }

    fun updatePinSlot(pinId: String, rect: RectF) {
        val old = pinSlots[pinId]
        if (old != null && old.left == rect.left && old.top == rect.top &&
            old.right == rect.right && old.bottom == rect.bottom
        ) return
        pinSlots[pinId] = rect
        geometryVersion++
    }

    fun clearLayout() {
        cardSizes.clear()
        pinSlots.clear()
        geometryVersion++
    }

    fun bumpGeometry() {
        geometryVersion++
    }

    // 切任务时清掉与上一任务绑定的中间态
    fun clearTaskBoundState() {
        selection = emptySet()
        cardMenuActionId = null
        pinMenuKey = null
        drag = null
        linkPreview = null
        marquee = null
        editingPinId = null
        jumpBack = null
        linkFocusTargets = null
        linkFocusSourceKey = null
        cameraRequest = null
        pendingPinTapKey = null
        highlightedGroup = -1
        savedGroupHighlight.clear()
        copyGroupPanelOpen = false
        savedGroupPanelOpen = false
        baseHidden()
    }

    private fun baseHidden() {
        captureRect = null
        pointerScreen = null
    }
}
