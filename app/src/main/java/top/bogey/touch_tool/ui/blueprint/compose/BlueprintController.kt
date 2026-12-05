package top.bogey.touch_tool.ui.blueprint.compose

import android.graphics.Point
import android.graphics.RectF
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.action.normal.ShowTextAction
import top.bogey.touch_tool.bean.action.start.StartAction
import top.bogey.touch_tool.bean.action.task.CustomEndAction
import top.bogey.touch_tool.bean.action.task.CustomStartAction
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase
import top.bogey.touch_tool.bean.save.SavedCardGroup
import top.bogey.touch_tool.bean.save.SavedGroupSaver
import top.bogey.touch_tool.bean.save.setting.SettingSaver
import top.bogey.touch_tool.bean.save.task.TaskSaveListener
import top.bogey.touch_tool.bean.save.task.TaskSaver
import top.bogey.touch_tool.bean.save.variable.VariableSaveListener
import top.bogey.touch_tool.bean.save.variable.VariableSaver
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.bean.task.Variable
import top.bogey.touch_tool.ui.blueprint.compose.canvas.CameraState
import top.bogey.touch_tool.ui.blueprint.compose.undo.ComposeUndoManager
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.AddActionsCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.ArrangeCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.ExchangeCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.LinkChangeCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.MoveActionsCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PinListChangeCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PinSnapshot
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PinValueCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.TaskCodeApplyCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PropertyCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PropertyKind
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.RemoveActionsCommand
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangeAlgorithm
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangePlanner
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import top.bogey.touch_tool.ui.blueprint.compose.util.ClipboardLinks
import top.bogey.touch_tool.ui.blueprint.compose.util.PinReorder
import top.bogey.touch_tool.ui.blueprint.compose.util.PinRowReorder
import top.bogey.touch_tool.ui.blueprint.compose.util.SearchMatcher
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValue
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValueString
import top.bogey.touch_tool.utils.AppUtil
import top.bogey.touch_tool.utils.GsonUtil
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 所有写操作的唯一入口：改模型 -> 记录撤销 -> bump revision -> 按需 task.save()。
 * 拖动、连线预览、值编辑的中间态留在 BlueprintUiState，结束时才写模型并记一条命令。
 * 任务栈/相机跳转/复制组/暂存组/整理/转自定义任务也都在这里，Composable 不直接改模型。
 */
class BlueprintController(
    private val state: BlueprintUiState,
    private val undo: ComposeUndoManager,
    private val stack: BlueprintTaskStack,
) : TaskSaveListener, VariableSaveListener {

    var task: Task? = null
        private set

    // 一次针脚值编辑的边界：begin 抓旧值，commit 比较后记一条命令
    private var editingKey: String? = null
    private var editingBefore: PinBase? = null

    init {
        TaskSaver.getInstance().addListener(this)
        VariableSaver.getInstance().addListener(this)
    }

    fun dispose() {
        TaskSaver.getInstance().removeListener(this)
        VariableSaver.getInstance().removeListener(this)
        task = null
    }

    fun attach(task: Task) {
        attachInternal(task)
        stack.clear()
        state.stackDepth = 0
    }

    private fun attachInternal(task: Task, camera: CameraState? = null, selection: Set<String>? = null) {
        this.task = task
        state.taskId = task.id
        state.title = task.title.orEmpty()
        state.loaded = true
        state.loadFailed = false
        state.clearTaskBoundState()
        state.selection = selection ?: emptySet()
        state.camera = camera ?: CameraState()
        state.copyGroups = emptyList()
        state.clearLayout()
        state.syncPositions(task)
        loadSavedGroups()
        state.revision++
    }

    fun save() {
        task?.save()
    }

    // 任务代码/卡片代码应用后整树已替换：清场景缓存、选中与搜索，旧命令失效；
    // 有前后文本时记一条可撤销命令（撤销把应用前文本再 apply 回来）
    fun onTaskCodeApplied(beforeCode: String?, afterCode: String?) {
        val t = task ?: return
        reloadAfterTaskCode(t)
        undo.clear()
        if (beforeCode != null && afterCode != null && beforeCode != afterCode) {
            undo.record(
                TaskCodeApplyCommand(t, beforeCode, afterCode) { reloadAfterTaskCode(t) },
            )
        }
    }

    private fun reloadAfterTaskCode(t: Task) {
        t.save()
        state.title = t.title.orEmpty()
        state.selection = emptySet()
        state.cardMenuActionId = null
        state.pinMenuKey = null
        state.search = SearchState()
        state.clearLayout()
        state.syncPositions(t)
        loadSavedGroups()
        state.revision++
    }

    fun bump(save: Boolean) {
        state.revision++
        if (save) task?.save()
    }

    // ===== 撤销/重做 =====

    fun undo(): Boolean {
        val applied = undo.undo()
        if (applied) {
            state.selection = emptySet()
            state.syncPositions(task)
            bump(save = true)
        }
        return applied
    }

    fun redo(): Boolean {
        val applied = undo.redo()
        if (applied) {
            state.selection = emptySet()
            state.syncPositions(task)
            bump(save = true)
        }
        return applied
    }

    private fun record(command: top.bogey.touch_tool.ui.blueprint.compose.undo.commands.ComposeUndoCommand) {
        if (undo.isApplying) return
        undo.record(command)
    }

    // ===== 任务栈（方案阶段 1.1 / §6.5）=====

    val canBack: Boolean get() = stack.canBack

    // 进入子任务：保存当前任务与相机/选中，attach 子任务（首次进入用默认相机）
    fun pushTask(target: Task): Boolean {
        val current = task ?: return false
        if (current === target || current.id == target.id) return false
        commitValueEdit()
        current.save()
        stack.remove(target)
        stack.push(TaskRef(current, state.camera, state.selection))
        TaskSaver.getInstance().unpin(current.id)
        TaskSaver.getInstance().pin(target.id)
        undo.clear()
        attachInternal(target)
        state.stackDepth = stack.depth
        return true
    }

    // 返回上一层：恢复相机与选中；撤销边界按任务独立（切任务即清栈）
    fun popTask(): Boolean {
        val ref = stack.pop() ?: return false
        val current = task
        if (current != null) {
            commitValueEdit()
            current.save()
            TaskSaver.getInstance().unpin(current.id)
        }
        TaskSaver.getInstance().pin(ref.task.id)
        undo.clear()
        attachInternal(ref.task, ref.camera, ref.selection)
        state.stackDepth = stack.depth
        return true
    }

    // 顶栏返回：有子任务先返回任务栈，否则交给页面退出
    fun back(onExit: () -> Unit) {
        if (!popTask()) onExit()
    }

    fun rootTask(): Task? {
        var current = task
        while (true) {
            val parent = current?.parent ?: return current
            current = parent
        }
    }

    // ===== 相机（方案阶段 2.1–2.4）=====

    private fun requestCamera(camera: CameraState) {
        val token = (state.cameraRequest?.token ?: 0) + 1
        state.cameraRequest = CameraRequest(camera, token)
    }

    // 缩放条：0~1 对应 0.2~2.0 倍，以视口中心为锚点（与经典 setScaleValue 一致）
    fun setScalePercent(percent: Float) {
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return
        val target = 0.2f + percent.coerceIn(0f, 1f) * 1.8f
        val focus = Offset(viewport.width / 2f, viewport.height / 2f)
        state.camera = state.camera.zoomAt(focus, target)
    }

    // 方向盘：按屏幕比例平移一屏
    fun panToEdge(direction: Int) {
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return
        val halfWidth = viewport.width / 2f
        val halfHeight = viewport.height / 2f
        val dx = when (direction) {
            0 -> halfWidth
            2 -> -halfWidth
            else -> 0f
        }
        val dy = when (direction) {
            1 -> halfHeight
            3 -> -halfHeight
            else -> 0f
        }
        requestCamera(state.camera.panBy(Offset(dx, dy)))
    }

    // 方向盘：跳到该方向上最远的卡片，按经典口径水平居中、垂直放在 1/3 处
    fun jumpToEdge(direction: Int, forceSelect: Boolean, gridPx: Float, density: Float) {
        val t = task ?: return
        val actions = t.getActions().filterNotNull()
        if (actions.isEmpty()) return
        val horizontal = direction == 0 || direction == 2
        var target: Action? = null
        var edgeValue = 0
        for (action in actions) {
            val value = if (horizontal) action.pos.x else action.pos.y
            if (target == null ||
                (if (direction == 0 || direction == 1) value < edgeValue else value > edgeValue)
            ) {
                target = action
                edgeValue = value
            }
        }
        val action = target ?: return
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return
        val size = cardSize(t, action, density)
        val scale = state.camera.scale
        val camera = if (horizontal) {
            state.camera.copy(
                offset = Offset(
                    -action.pos.x * gridPx + (viewport.width - size.width * scale) / 2f,
                    state.camera.offset.y,
                )
            )
        } else {
            state.camera.copy(
                offset = Offset(
                    state.camera.offset.x,
                    -action.pos.y * gridPx + (viewport.height - size.height * scale) / 3f,
                )
            )
        }
        requestCamera(camera)
        if (forceSelect || state.selection.isEmpty()) state.selection = setOf(action.id)
    }

    // 适配全部卡片：按全部卡片包围盒缩放到视口内（留 2 格边距）
    fun fitAll(gridPx: Float, density: Float) {
        val t = task ?: return
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return
        val bounds = contentBounds(t, gridPx, density) ?: return
        val fit = min(
            viewport.width / (bounds.width() + gridPx * 2),
            viewport.height / (bounds.height() + gridPx * 2),
        ).coerceIn(0.2f, 2f)
        val camera = CameraState(
            offset = Offset(
                viewport.width / 2f - (bounds.left + bounds.right) / 2f * fit,
                viewport.height / 2f - (bounds.top + bounds.bottom) / 2f * fit,
            ),
            scale = fit,
        )
        requestCamera(camera)
    }

    // 双击画布：适配全部 ↔ 1x（方案阶段 2.4）
    fun toggleDoubleTapFit(gridPx: Float, density: Float) {
        val t = task ?: return
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return
        val bounds = contentBounds(t, gridPx, density) ?: return
        val fit = min(
            viewport.width / (bounds.width() + gridPx * 2),
            viewport.height / (bounds.height() + gridPx * 2),
        ).coerceIn(0.2f, 2f)
        if (state.camera.scale > 0.99f) {
            fitAll(gridPx, density)
            return
        }
        // 回到 1x：以全部卡片中心为锚点，保持内容不跳位
        val centerContent = Offset((bounds.left + bounds.right) / 2f, (bounds.top + bounds.bottom) / 2f)
        requestCamera(
            CameraState(
                offset = Offset(
                    viewport.width / 2f - centerContent.x,
                    viewport.height / 2f - centerContent.y,
                ),
                scale = 1f,
            )
        )
    }

    // 聚焦某张卡（跟随连线/搜索/暂存组）：相机居中并选中
    fun focusCardCenter(actionId: String, select: Boolean = true, gridPx: Float, density: Float) {
        val t = task ?: return
        val action = t.getAction(actionId) ?: return
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return
        val size = cardSize(t, action, density)
        val scale = state.camera.scale
        val centerX = action.pos.x * gridPx + size.width / 2f
        val centerY = action.pos.y * gridPx + size.height / 2f
        requestCamera(
            state.camera.copy(
                offset = Offset(
                    viewport.width / 2f - centerX * scale,
                    viewport.height / 2f - centerY * scale,
                )
            )
        )
        if (select) state.selection = setOf(actionId)
    }

    // ===== 跟随连线跳转 / 跳回（方案阶段 2.3）=====

    // 单点针脚：300ms 内没有第二次点击才算「跟随连线」，第二次点击按双击处理（断开）
    fun onPinTap(pin: Pin) {
        val key = PinSnapshot.key(pin) ?: return
        if (state.pendingPinTapKey == key) {
            state.pendingPinTapKey = null
            if (pin.isLinked) showPinMenu(pin)
            return
        }
        state.pendingPinTapKey = key
        state.pendingPinTapToken++
    }

    fun followPendingPinTap() {
        val key = state.pendingPinTapKey ?: return
        state.pendingPinTapKey = null
        val t = task ?: return
        val pin = PinSnapshot.resolve(t, key) ?: return
        followPinLink(pin)
    }

    fun followPinLink(pin: Pin) {
        val t = task ?: return
        if (!pin.isLinked) return
        val entries = pin.links.entries.toList()
        if (entries.isEmpty()) return
        if (entries.size > 1) {
            state.linkFocusSourceKey = PinSnapshot.key(pin)
            state.linkFocusTargets = entries.map { entry ->
                val target = PinSnapshot.resolve(t, PinSnapshot.key(entry.value, entry.key))
                val owner = target?.ownerId?.let { t.getAction(it) }
                val label = buildString {
                    append(owner?.title.orEmpty())
                    append(" · ")
                    append(target?.title.orEmpty())
                }
                LinkFocusTarget(PinSnapshot.key(entry.value, entry.key), label)
            }
            return
        }
        jumpToOpposite(pin, entries.first())
    }

    fun selectLinkTarget(targetKey: String) {
        state.linkFocusTargets = null
        val t = task ?: return
        val sourceKey = state.linkFocusSourceKey
        state.linkFocusSourceKey = null
        val source = sourceKey?.let { PinSnapshot.resolve(t, it) } ?: return
        val index = targetKey.lastIndexOf('|')
        if (index <= 0) return
        jumpToOpposite(source, mapEntry(targetKey.substring(index + 1), targetKey.substring(0, index)))
    }

    fun dismissLinkTargets() {
        state.linkFocusTargets = null
        state.linkFocusSourceKey = null
    }

    private fun mapEntry(pinId: String, actionId: String): MutableMap.MutableEntry<String, String> =
        object : MutableMap.MutableEntry<String, String> {
            override val key: String = pinId
            override val value: String = actionId
            override fun setValue(newValue: String): String = value
        }

    private fun jumpToOpposite(source: Pin, entry: Map.Entry<String, String>) {
        val t = task ?: return
        val targetPin = PinSnapshot.resolve(t, PinSnapshot.key(entry.value, entry.key)) ?: return
        val action = targetPin.ownerId?.let { t.getAction(it) } ?: return
        // 只保存第一次跳转前的相机，连续跳转后「跳回」仍回最初位置（与经典一致）
        if (state.jumpBack == null) {
            state.jumpBack = JumpBackState(state.camera, PinSnapshot.key(source).orEmpty())
        }
        focusCardCenter(action.id, select = true, gridPx = gridPxFallback(), density = densityFallback())
    }

    fun jumpBack(gridPx: Float, density: Float) {
        val jump = state.jumpBack ?: return
        state.jumpBack = null
        requestCamera(jump.camera)
    }

    // 顶栏按钮没有密度参数时用最近一次记录的值；未记录过则维持 1f
    private var lastGridPx: Float = 12f
    private var lastDensity: Float = 1f

    fun updateMetrics(gridPx: Float, density: Float) {
        lastGridPx = gridPx
        lastDensity = density
    }

    private fun gridPxFallback(): Float = lastGridPx

    private fun densityFallback(): Float = lastDensity

    // ===== 选择 =====

    fun select(actionIds: Set<String>) {
        if (state.selection == actionIds) return
        state.selection = actionIds
    }

    fun toggleSelect(actionId: String) {
        val selection = HashSet(state.selection)
        if (!selection.add(actionId)) selection.remove(actionId)
        state.selection = selection
    }

    fun clearSelection() {
        if (state.selection.isNotEmpty()) state.selection = emptySet()
    }

    // ===== 卡片增删复制 =====

    fun addAction(action: Action, at: Point? = null) {
        val t = task ?: return
        if (at != null) action.setPos(at.x, at.y)
        if (t.getAction(action.id) != null) return
        t.addAction(action)
        state.updatePosition(action.id, action.pos.x, action.pos.y)
        record(AddActionsCommand(t, listOf(action)))
        state.selection = setOf(action.id)
        bump(save = true)
    }

    fun addActionAtViewportCenter(action: Action, gridPx: Float, density: Float) {
        val t = task
        val viewport = state.viewport
        if (t == null || viewport.width <= 0 || viewport.height <= 0) {
            addAction(action)
            return
        }
        val center = state.camera.screenToContent(
            Offset(viewport.width / 2f, viewport.height / 2f)
        )
        // 按估算卡片尺寸居中摆放，避免新卡大半截落在屏幕外（宽卡在窄屏上也能完整落位）
        val widthPx = CardGeometry.cardWidthDp(t, action) * density
        val heightPx = CardGeometry.estimateSize(t, action, density).height.toFloat()
        val start = Point(
            ((center.x - widthPx / 2f) / gridPx).roundToInt().coerceAtLeast(1),
            ((center.y - heightPx / 2f) / gridPx).roundToInt().coerceAtLeast(1),
        )
        val free = findFreePosition(t, start, widthPx, heightPx, gridPx, density)
        // 阶梯搜索可能把卡推到屏幕外：夹回可见区域（实在放不下时允许重叠）
        val bottomRight = state.camera.screenToContent(
            Offset(viewport.width.toFloat(), viewport.height.toFloat())
        )
        val maxX = ((bottomRight.x - widthPx) / gridPx).roundToInt().coerceAtLeast(1)
        val maxY = ((bottomRight.y - heightPx) / gridPx).roundToInt().coerceAtLeast(1)
        addAction(
            action,
            Point(
                free.x.coerceIn(1, maxX),
                free.y.coerceIn(1, maxY),
            ),
        )
    }

    // 新卡按阶梯偏移找空位，避免连续加卡完全重叠（找不到时返回最后一个候选）
    private fun findFreePosition(
        task: Task,
        start: Point,
        widthPx: Float,
        heightPx: Float,
        gridPx: Float,
        density: Float,
    ): Point {
        var x = start.x
        var y = start.y
        repeat(24) {
            val candidate = RectF(
                x * gridPx,
                y * gridPx,
                x * gridPx + widthPx,
                y * gridPx + heightPx,
            )
            val conflict = task.getActions().any { other ->
                if (other == null) return@any false
                val size = state.cardSizes[other.id]
                    ?: CardGeometry.estimateSize(task, other, density)
                val pos = state.positionOf(other)
                RectF.intersects(
                    candidate,
                    RectF(
                        pos.x * gridPx,
                        pos.y * gridPx,
                        pos.x * gridPx + size.width,
                        pos.y * gridPx + size.height,
                    ),
                )
            }
            if (!conflict) return Point(x, y)
            x += 2
            y += 2
        }
        return Point(x, y)
    }

    fun removeActions(actions: Collection<Action>) {
        val t = task ?: return
        val list = actions.filter { t.getAction(it.id) != null }
        if (list.isEmpty()) return
        val links = PinSnapshot.captureAround(t, list)
        PinSnapshot.clear(t, links.keys)
        list.forEach { t.removeAction(it.id) }
        val ids = list.map { it.id }.toSet()
        if (state.selection.any { it in ids }) {
            state.selection = state.selection - ids
        }
        // 卡片删除后把 id 从暂存组里剔除，空了整组移除（与经典 pruneSavedGroupsOnCardRemoved 一致）
        pruneSavedGroups(ids)
        state.syncPositions(t)
        record(RemoveActionsCommand(t, list, links))
        bump(save = true)
    }

    fun duplicateActions(actions: Collection<Action>, gridPx: Float) {
        val t = task ?: return
        if (actions.isEmpty()) return
        val copies = actions.map { action ->
            val copy = action.newCopy()
            copy.getPos().offset(2, 1)
            t.addAction(copy)
            copy
        }
        state.syncPositions(t)
        record(AddActionsCommand(t, copies, "复制卡片"))
        state.selection = copies.map { it.id }.toSet()
        bump(save = true)
    }

    // ===== 复制组（方案阶段 1.5）=====

    // 复制选中卡到新的命名复制组：保动作/值/组内连线，不保外部连线
    fun copySelection(): Int {
        val t = task ?: return state.copyGroups.size
        val selected = t.getActions().filter { it.id in state.selection }
        if (selected.isEmpty()) return state.copyGroups.size
        val group = buildCopyGroup(selected, defaultGroupName(selected))
        state.copyGroups = state.copyGroups + group
        return state.copyGroups.size
    }

    fun removeCopyGroup(index: Int) {
        if (index < 0 || index >= state.copyGroups.size) return
        state.copyGroups = state.copyGroups.filterIndexed { i, _ -> i != index }
    }

    fun renameCopyGroup(index: Int, name: String) {
        val group = state.copyGroups.getOrNull(index) ?: return
        state.copyGroups = state.copyGroups.toMutableList().also {
            it[index] = group.copy(name = name.trim())
        }
    }

    fun clearCopyGroups() {
        state.copyGroups = emptyList()
        state.copyGroupPanelOpen = false
    }

    fun toggleCopyGroupPanel() {
        if (state.copyGroups.isEmpty()) return
        state.copyGroupPanelOpen = !state.copyGroupPanelOpen
    }

    fun closeCopyGroupPanel() {
        state.copyGroupPanelOpen = false
    }

    // 粘贴指定复制组到视口中心：整组按包围盒居中，一条 AddActions 命令撤销
    fun pasteCopyGroup(index: Int, gridPx: Float, density: Float): Int {
        val t = task ?: return 0
        val group = state.copyGroups.getOrNull(index) ?: return 0
        if (group.actions.isEmpty()) return 0
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return 0
        val copies = group.actions.map { it.newCopy() }
        val bounds = copiedBounds(t, copies, gridPx, density) ?: return 0
        val center = state.camera.screenToContent(
            Offset(viewport.width / 2f, viewport.height / 2f)
        )
        val dx = ((center.x - bounds.width() / 2f - bounds.left) / gridPx).roundToInt()
        val dy = ((center.y - bounds.height() / 2f - bounds.top) / gridPx).roundToInt()
        for (copy in copies) {
            copy.getPos().offset(dx, dy)
            t.addAction(copy)
        }
        // 先全部入任务，再按记录重建组内连线
        for ((from, to) in group.links) {
            val fromPin = copies.getOrNull(from.first)?.getPins()?.getOrNull(from.second) ?: continue
            val toPin = copies.getOrNull(to.first)?.getPins()?.getOrNull(to.second) ?: continue
            fromPin.mutualAddLink(t, toPin)
        }
        state.syncPositions(t)
        record(AddActionsCommand(t, copies, "粘贴卡片"))
        state.selection = copies.map { it.id }.toSet()
        bump(save = true)
        return copies.size
    }

    private fun buildCopyGroup(selected: List<Action>, name: String): CopyGroup {
        val pinsByAction = selected.map { it.getPins() }
        val links = ClipboardLinks.collect(pinsByAction).map { (from, to) ->
            (from.actionIndex to from.pinIndex) to (to.actionIndex to to.pinIndex)
        }
        return CopyGroup(
            name = name,
            actions = selected.map { it.newCopy() },
            links = links,
        )
    }

    // 组名默认取第一张卡（按 y/x 排序）的备注，没有备注用标题；超长截断
    private fun defaultGroupName(selected: List<Action>): String {
        val sorted = selected.sortedWith(compareBy({ it.pos.y }, { it.pos.x }))
        for (action in sorted) {
            val description = action.description
            if (!description.isNullOrBlank()) return trimGroupName(description)
        }
        return trimGroupName(sorted.firstOrNull()?.title.orEmpty())
    }

    private fun trimGroupName(name: String): String {
        val result = name.trim().replace('\n', ' ')
        return if (result.length > 16) result.substring(0, 16) + "…" else result
    }

    // ===== 暂存组（方案阶段 1.5，SavedGroupSaver 持久化）=====

    private fun loadSavedGroups() {
        val t = task ?: return
        val groups = SavedGroupSaver.getInstance().getGroups(t.id)
        // 只保留仍存在于任务里的卡片
        val alive = groups.mapNotNull { group ->
            val ids = group.ids.filter { t.getAction(it) != null }.toHashSet()
            if (ids.isEmpty()) null else SavedCardGroup(group.name, ids)
        }
        state.savedGroups = alive
        state.highlightedGroup = -1
        state.savedGroupHighlight.clear()
        state.savedGroupPanelOpen = false
        if (alive.size != groups.size) persistSavedGroups()
    }

    private fun persistSavedGroups() {
        val t = task ?: return
        SavedGroupSaver.getInstance().saveGroups(t.id, state.savedGroups)
    }

    // 选中卡片保存成暂存组；选中集合已在某个组里时返回 false（按钮改为打开面板）
    fun saveSelectionAsGroup(): Boolean {
        val t = task ?: return false
        val ids = state.selection.filter { t.getAction(it) != null }.toHashSet()
        if (ids.isEmpty()) return false
        if (isSelectionCovered(ids)) return false
        val group = SavedCardGroup(buildSavedGroupName(ids), ids)
        state.savedGroups = state.savedGroups + group
        state.highlightedGroup = state.savedGroups.size - 1
        state.savedGroupPanelOpen = true
        persistSavedGroups()
        applySavedGroupHighlight(ids)
        return true
    }

    fun isSelectionCovered(ids: Set<String> = state.selection): Boolean {
        if (ids.isEmpty()) return false
        return state.savedGroups.any { it.ids.containsAll(ids) }
    }

    fun toggleSavedGroupPanel() {
        if (state.savedGroups.isEmpty()) return
        state.savedGroupPanelOpen = !state.savedGroupPanelOpen
        if (state.savedGroupPanelOpen) state.copyGroupPanelOpen = false
    }

    fun closeSavedGroupPanel() {
        state.savedGroupPanelOpen = false
    }

    // 辅助工具（缩放条/方向盘）开关：顶栏、溢出栏、更多菜单三处共用
    fun toggleEditTools() {
        state.showEditTools = !state.showEditTools
    }

    // 聚焦暂存组：选中组内卡片并把相机居中到组的包围盒
    fun focusSavedGroup(index: Int, gridPx: Float, density: Float) {
        val t = task ?: return
        val group = state.savedGroups.getOrNull(index) ?: return
        val actions = group.ids.mapNotNull { t.getAction(it) }
        if (actions.isEmpty()) return
        state.highlightedGroup = index
        state.selection = group.ids
        applySavedGroupHighlight(group.ids)
        val bounds = actionsBounds(t, actions, gridPx, density) ?: return
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return
        requestCamera(
            state.camera.copy(
                offset = Offset(
                    viewport.width / 2f - (bounds.left + bounds.right) / 2f * state.camera.scale,
                    viewport.height / 2f - (bounds.top + bounds.bottom) / 2f * state.camera.scale,
                )
            )
        )
    }

    // 把暂存组移到视口中心（与经典 moveSavedGroupToViewCenter 一致）
    fun moveSavedGroupToViewCenter(index: Int, gridPx: Float, density: Float): Boolean {
        val t = task ?: return false
        val group = state.savedGroups.getOrNull(index) ?: return false
        val actions = group.ids.mapNotNull { t.getAction(it) }
        if (actions.isEmpty()) return false
        state.highlightedGroup = index
        val moved = moveActionsToViewCenter(actions, gridPx, density)
        applySavedGroupHighlight(group.ids)
        return moved
    }

    private fun moveActionsToViewCenter(actions: List<Action>, gridPx: Float, density: Float): Boolean {
        val t = task ?: return false
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return false
        val movable = actions.filter { !it.isLocked }
        if (movable.isEmpty()) return false
        val bounds = actionsBounds(t, movable, gridPx, density) ?: return false
        val center = state.camera.screenToContent(
            Offset(viewport.width / 2f, viewport.height / 2f)
        )
        val dx = ((center.x - (bounds.left + bounds.right) / 2f) / gridPx).roundToInt()
        val dy = ((center.y - (bounds.top + bounds.bottom) / 2f) / gridPx).roundToInt()
        if (dx == 0 && dy == 0) return false
        val before = LinkedHashMap<String, Point>()
        val after = LinkedHashMap<String, Point>()
        for (action in movable) {
            before[action.id] = Point(action.pos)
            action.getPos().offset(dx, dy)
            after[action.id] = Point(action.pos)
            state.updatePosition(action.id, action.pos.x, action.pos.y)
        }
        record(MoveActionsCommand(t, before, after, "移动暂存组"))
        bump(save = true)
        return true
    }

    fun renameSavedGroup(index: Int, name: String) {
        val group = state.savedGroups.getOrNull(index) ?: return
        state.savedGroups = state.savedGroups.toMutableList().also {
            it[index] = SavedCardGroup(name.trim(), group.ids)
        }
        persistSavedGroups()
    }

    fun removeSavedGroup(index: Int) {
        if (index < 0 || index >= state.savedGroups.size) return
        state.savedGroups = state.savedGroups.filterIndexed { i, _ -> i != index }
        when {
            state.savedGroups.isEmpty() -> {
                state.highlightedGroup = -1
                state.savedGroupPanelOpen = false
                clearSavedGroupHighlight()
            }

            state.highlightedGroup == index -> {
                state.highlightedGroup = -1
                clearSavedGroupHighlight()
            }

            state.highlightedGroup > index -> state.highlightedGroup--
        }
        persistSavedGroups()
    }

    fun clearSavedGroups() {
        if (state.savedGroups.isEmpty()) return
        state.savedGroups = emptyList()
        state.highlightedGroup = -1
        state.savedGroupPanelOpen = false
        clearSavedGroupHighlight()
        persistSavedGroups()
    }

    private fun applySavedGroupHighlight(ids: Set<String>) {
        state.savedGroupHighlight.clear()
        state.savedGroupHighlight.addAll(ids)
    }

    private fun clearSavedGroupHighlight() {
        state.savedGroupHighlight.clear()
    }

    // 删除卡片后剔除暂存组里的失效 id
    private fun pruneSavedGroups(removedIds: Set<String>) {
        if (state.savedGroups.isEmpty()) return
        var changed = false
        var clearHighlight = false
        val kept = ArrayList<SavedCardGroup>()
        for (group in state.savedGroups) {
            val ids = group.ids.filter { it !in removedIds }.toHashSet()
            if (ids.isEmpty()) {
                changed = true
                continue
            }
            if (ids.size != group.ids.size) {
                changed = true
                kept.add(SavedCardGroup(group.name, ids))
            } else {
                kept.add(group)
            }
        }
        if (!changed) return
        state.savedGroups = kept
        if (state.savedGroups.isEmpty()) {
            state.highlightedGroup = -1
            state.savedGroupPanelOpen = false
            clearHighlight = true
        } else if (state.highlightedGroup >= state.savedGroups.size) {
            state.highlightedGroup = state.savedGroups.size - 1
        }
        val highlight = state.savedGroupHighlight.filter { it !in removedIds }
        state.savedGroupHighlight.clear()
        state.savedGroupHighlight.addAll(highlight)
        if (clearHighlight) clearSavedGroupHighlight()
        persistSavedGroups()
    }

    // 暂存组默认名：第一张卡的备注，其次标题（按位置排序保证每次取到同一张）
    private fun buildSavedGroupName(ids: Set<String>): String {
        val t = task ?: return ""
        val actions = ids.mapNotNull { t.getAction(it) }
            .sortedWith(compareBy({ it.pos.y }, { it.pos.x }))
        for (action in actions) {
            val description = action.description
            if (!description.isNullOrBlank()) return trimGroupName(description)
        }
        return trimGroupName(actions.firstOrNull()?.title.orEmpty())
    }

    // ===== 整理 / 转自定义任务（方案阶段 1.4）=====

    // 自动整理：经典 ActionArea 的 arrange+compact，一条 Arrange 命令撤销
    fun arrangeAll(gridPx: Float, density: Float): Int {
        val t = task ?: return 0
        val startActions = ArrayList<Action>()
        startActions.addAll(t.getActions(StartAction::class.java))
        startActions.addAll(t.getActions(CustomStartAction::class.java))
        if (startActions.isEmpty()) return 0
        val padding = SettingSaver.BLUEPRINT_CARD_ARRANGE_PADDING.get()
        val nodes = ArrangePlanner.nodes(t) { action -> cardSize(t, action, density) }
        val positions = ArrangeAlgorithm.compute(startActions.map { it.id }, nodes, gridPx, padding)
        if (positions.isEmpty()) return 0
        val before = capturePositions(t)
        var changed = false
        for ((id, pos) in positions) {
            val action = t.getAction(id) ?: continue
            if (action.isLocked) continue
            if (action.pos.x == pos.x && action.pos.y == pos.y) continue
            action.setPos(pos.x, pos.y)
            state.updatePosition(id, pos.x, pos.y)
            changed = true
        }
        if (!changed) return 0
        val after = capturePositions(t)
        record(ArrangeCommand(t, before, after))
        bump(save = true)
        return positions.size
    }

    // 转自定义任务：选中卡复制进新子任务（内部连线保留），插入自定义开始/结束卡
    fun exchangeSelectionToCustomTask(name: String): Task? {
        val t = task ?: return null
        val title = name.trim()
        if (title.isEmpty()) return null
        val selected = t.getActions().filter { it.id in state.selection }
        if (selected.isEmpty()) return null
        val group = buildCopyGroup(selected, title)
        val copies = group.actions
        if (copies.isEmpty()) return null

        var offsetX = Int.MAX_VALUE
        var offsetY = Int.MAX_VALUE
        for (action in copies) {
            offsetX = min(offsetX, action.pos.x)
            offsetY = min(offsetY, action.pos.y)
        }
        for (action in copies) {
            action.getPos().offset(-offsetX, -offsetY)
            // 避免与已有的 action 重叠
            action.getPos().offset(20, 0)
        }

        val innerTask = Task()
        copies.forEach { innerTask.addAction(it) }
        // 组内连线在新任务里重建
        for ((from, to) in group.links) {
            val fromPin = copies.getOrNull(from.first)?.getPins()?.getOrNull(from.second) ?: continue
            val toPin = copies.getOrNull(to.first)?.getPins()?.getOrNull(to.second) ?: continue
            fromPin.mutualAddLink(innerTask, toPin)
        }
        innerTask.addAction(CustomStartAction())
        innerTask.addAction(CustomEndAction())
        innerTask.title = title
        t.addTask(innerTask)
        t.save()
        pushTask(innerTask)
        // pushTask 切任务会清空历史，因此命令在进入子任务之后再记录
        record(
            ExchangeCommand(
                t, innerTask,
                undoUi = { if (task === innerTask) popTask() },
                redoUi = { if (task !== innerTask) pushTask(innerTask) },
            )
        )
        return innerTask
    }

    private fun capturePositions(t: Task): LinkedHashMap<String, Point> {
        val positions = LinkedHashMap<String, Point>()
        for (action in t.getActions()) {
            if (action == null) continue
            positions[action.id] = Point(action.pos)
        }
        return positions
    }

    // ===== 尺寸与包围盒 =====

    fun cardSize(t: Task, action: Action, density: Float): androidx.compose.ui.unit.IntSize =
        state.cardSizes[action.id] ?: CardGeometry.estimateSize(t, action, density)

    private fun copiedBounds(
        t: Task,
        actions: List<Action>,
        gridPx: Float,
        density: Float,
    ): RectF? {
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (action in actions) {
            val size = CardGeometry.estimateSize(t, action, density)
            val x = action.pos.x * gridPx
            val y = action.pos.y * gridPx
            left = min(left, x)
            top = min(top, y)
            right = max(right, x + size.width)
            bottom = max(bottom, y + size.height)
        }
        if (left == Float.MAX_VALUE) return null
        return RectF(left, top, right, bottom)
    }

    private fun actionsBounds(
        t: Task,
        actions: List<Action>,
        gridPx: Float,
        density: Float,
    ): RectF? = copiedBounds(t, actions, gridPx, density)

    // 全部卡片内容包围盒（不含连线弯曲部分；适配/长截图用）
    fun contentBounds(t: Task, gridPx: Float, density: Float): RectF? {
        val actions = t.getActions().filterNotNull()
        if (actions.isEmpty()) return null
        return actionsBounds(t, actions, gridPx, density)
    }

    // ===== 动态针脚 =====

    // 点「＋ 添加针脚」：按 PinAdd 里的模板复制一组新针脚，插到 PinAdd 之前
    fun addDynamicPins(action: Action, addPin: Pin): Int {
        val t = task ?: return 0
        val add = addPin.pinValue() as? PinAdd ?: return 0
        val templates = add.getPins()
        if (templates.isEmpty()) return 0
        var index = action.getPins().indexOf(addPin)
        if (index < 0) return 0
        val beforePins = action.getPins().toList()
        val beforeLinks = PinSnapshot.captureAround(t, listOf(action))
        val added = ArrayList<Pin>()
        for (template in templates) {
            val copy = template.newCopy()
            copy.uid = UUID.randomUUID().toString()
            copy.titleId = template.titleId
            copy.isDynamic = true
            action.addPin(index, copy)
            if (action.getPins().contains(copy)) {
                added.add(copy)
                index++
            }
        }
        if (added.isEmpty()) return 0
        val afterPins = action.getPins().toList()
        val afterLinks = PinSnapshot.captureAround(t, listOf(action))
        record(PinListChangeCommand(t, action.id, beforePins, afterPins, beforeLinks, afterLinks, "添加针脚"))
        state.bumpGeometry()
        bump(save = true)
        return added.size
    }

    // 整理卡里的「添加针脚」：按动作声明的动态模板追加（动态参数卡/自定义卡/输入配置卡）
    fun addPinFromTemplate(action: Action, template: Pin): Pin? {
        val t = task ?: return null
        val beforePins = action.getPins().toList()
        val beforeLinks = PinSnapshot.captureAround(t, listOf(action))
        val copy = template.newCopy()
        copy.uid = UUID.randomUUID().toString()
        copy.isDynamic = true
        action.addPin(copy)
        if (!action.getPins().contains(copy)) return null
        val afterPins = action.getPins().toList()
        val afterLinks = PinSnapshot.captureAround(t, listOf(action))
        record(PinListChangeCommand(t, action.id, beforePins, afterPins, beforeLinks, afterLinks, "添加针脚"))
        state.bumpGeometry()
        bump(save = true)
        return copy
    }

    // 创建列表/字典卡的类型切换（方案阶段 1.2 CreateList 渲染器）：
    // 复用经典 ListActionLinkEventHandler/MapActionLinkEventHandler 的语义，
    // 类型切换可能增删动态类型针脚，所以整份针脚+连线一起进撤销命令。
    fun changeCollectionType(action: Action, pinInfo: top.bogey.touch_tool.bean.pin.PinInfo, key: Boolean): Boolean {
        val t = task ?: return false
        val beforePins = action.getPins().toList()
        val beforeLinks = PinSnapshot.captureAround(t, listOf(action))
        val newPin = top.bogey.touch_tool.bean.pin.Pin(pinInfo.newInstance())
        var handled = false
        when (action) {
            is top.bogey.touch_tool.bean.action.list.MakeListAction -> {
                val listPin = action.listPin
                val pinList = listPin.getValue() as? top.bogey.touch_tool.bean.pin.pin_objects.pin_list.PinList
                if (pinList != null && !pinList.isDynamic) {
                    action.dynamicTypePins.forEach { it.clearLinks(t) }
                }
                top.bogey.touch_tool.bean.action.list.ListActionLinkEventHandler.onLinkedTo(
                    action.dynamicTypePins, t, listPin, newPin, true,
                )
                handled = true
            }

            is top.bogey.touch_tool.bean.action.map.MakeMapAction -> {
                val mapPin = action.mapPin
                val pinMap = mapPin.getValue() as? top.bogey.touch_tool.bean.pin.pin_objects.PinMap
                if (pinMap == null) return false
                if (key) {
                    if (!pinMap.isDynamicKey) {
                        action.dynamicKeyTypePins.forEach { it.clearLinks(t) }
                        mapPin.clearLinks(t)
                    }
                    val mapValue = top.bogey.touch_tool.bean.pin.pin_objects.PinMap(
                        pinInfo.newInstance() as top.bogey.touch_tool.bean.pin.pin_objects.PinObject,
                        top.bogey.touch_tool.bean.pin.pin_objects.PinObject(
                            top.bogey.touch_tool.bean.pin.pin_objects.PinSubType.DYNAMIC
                        ),
                    )
                    top.bogey.touch_tool.bean.action.map.MapActionLinkEventHandler.onLinkedTo(
                        action.dynamicTypePins,
                        action.dynamicKeyTypePins,
                        action.dynamicValueTypePins,
                        t,
                        mapPin,
                        top.bogey.touch_tool.bean.pin.Pin(mapValue),
                        true,
                    )
                } else {
                    if (!pinMap.isDynamicValue) {
                        action.dynamicValueTypePins.forEach { it.clearLinks(t) }
                        mapPin.clearLinks(t)
                    }
                    val mapValue = top.bogey.touch_tool.bean.pin.pin_objects.PinMap(
                        top.bogey.touch_tool.bean.pin.pin_objects.PinObject(
                            top.bogey.touch_tool.bean.pin.pin_objects.PinSubType.DYNAMIC
                        ),
                        pinInfo.newInstance() as top.bogey.touch_tool.bean.pin.pin_objects.PinObject,
                    )
                    top.bogey.touch_tool.bean.action.map.MapActionLinkEventHandler.onLinkedTo(
                        action.dynamicTypePins,
                        action.dynamicKeyTypePins,
                        action.dynamicValueTypePins,
                        t,
                        mapPin,
                        top.bogey.touch_tool.bean.pin.Pin(mapValue),
                        true,
                    )
                }
                handled = true
            }
        }
        if (!handled) return false
        val afterPins = action.getPins().toList()
        val afterLinks = PinSnapshot.captureAround(t, listOf(action))
        record(PinListChangeCommand(t, action.id, beforePins, afterPins, beforeLinks, afterLinks, "修改集合类型"))
        state.bumpGeometry()
        bump(save = true)
        return true
    }

    // 输入配置卡：一次加一对同 uid 的输入/输出针脚
    fun addInputPair(action: Action): Int {
        val t = task ?: return 0
        val beforePins = action.getPins().toList()
        val beforeLinks = PinSnapshot.captureAround(t, listOf(action))
        val uid = UUID.randomUUID().toString()
        val inPin = Pin(top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString(), 0, false, true)
        val outPin = Pin(top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString(), 0, true, false)
        inPin.uid = uid
        outPin.uid = uid
        action.addPin(inPin)
        action.addPin(outPin)
        val afterPins = action.getPins().toList()
        if (afterPins.size == beforePins.size) return 0
        val afterLinks = PinSnapshot.captureAround(t, listOf(action))
        record(PinListChangeCommand(t, action.id, beforePins, afterPins, beforeLinks, afterLinks, "添加输入针脚"))
        state.bumpGeometry()
        bump(save = true)
        return 2
    }

    // 长按进入针脚拖动；相邻目标在第一次移动后确定
    fun startPinDrag(action: Action, pin: Pin) {
        state.draggingPinId = pin.id
        state.draggingTargetPinId = null
        state.draggingTargetOffsetDp = 0f
        state.draggingPreviewShifts = emptyMap()
    }

    // 当前针脚所在方位的成组行（方案阶段 1.2/2.5）
    private fun pinRows(action: Action, pin: Pin): List<top.bogey.touch_tool.ui.blueprint.compose.util.PinRowReorder.PinRow> =
        PinRowReorder.rows(
            action.getPins(), pin.isVertical, pin.isOut, CardGeometry.effectiveGroupSize(action),
        )

    // 拖动中给其它行做让位预览：只改绘制偏移，松手后才真正换位
    fun updatePinDragTarget(action: Action, pin: Pin, offsetPx: Float, unitPx: Float) {
        if (state.draggingPinId != pin.id) return
        val rows = pinRows(action, pin)
        val from = PinRowReorder.rowIndexOf(rows, pin)
        if (from < 0) {
            state.draggingTargetPinId = null
            state.draggingTargetOffsetDp = 0f
            state.draggingPreviewShifts = emptyMap()
            return
        }
        val unit = if (unitPx <= 0f) 1f else unitPx
        val steps = (offsetPx / unit).roundToInt()
        val rowPins = rows[from].pins.size.coerceAtLeast(1)
        val shiftDp = if (pin.isVertical) {
            CardGeometry.EXECUTE_PILL_DP
        } else {
            CardGeometry.ROW_DP * rowPins
        }
        state.draggingPreviewShifts = PinRowReorder.previewShifts(rows, from, steps, shiftDp)
        // 未跨过半行时用 3dp 反向让位提示；跨行后由整行让位预览接管
        val targetRow = if (steps == 0) {
            rows.getOrNull(from + if (offsetPx > 0f) 1 else -1)?.takeIf { it.dynamic }
        } else {
            null
        }
        state.draggingTargetPinId = targetRow?.pins?.firstOrNull()?.id
        state.draggingTargetOffsetDp =
            if (targetRow != null) PinReorder.neighborOffsetDp(offsetPx) else 0f
    }

    fun stopPinDrag(pin: Pin) {
        if (state.draggingPinId != pin.id) return
        state.draggingPinId = null
        state.draggingTargetPinId = null
        state.draggingTargetOffsetDp = 0f
        state.draggingPreviewShifts = emptyMap()
    }

    // 动态针脚向前/后移动一位；整份顺序与连线由命令恢复
    fun moveDynamicPin(action: Action, pin: Pin, delta: Int): Boolean {
        val t = task ?: return false
        val pins = action.getPins()
        if (!PinReorder.canMove(pins, pin, delta)) return false
        val beforePins = pins.toList()
        val beforeLinks = PinSnapshot.captureAround(t, listOf(action))
        if (!PinReorder.move(pins, pin, delta)) return false
        val afterPins = pins.toList()
        val afterLinks = PinSnapshot.captureAround(t, listOf(action))
        record(
            PinListChangeCommand(
                t, action.id, beforePins, afterPins, beforeLinks, afterLinks,
                if (delta > 0) "向后移动针脚" else "向前移动针脚",
            ),
        )
        state.bumpGeometry()
        bump(save = true)
        return true
    }

    /**
     * 整行换位（方案阶段 2.5）：一次拖动可能跨多行，整次只记一条撤销命令。
     * 成组行按组整体移动；夹着默认针脚时在边界处停下（与经典 getMovementFlags 一致）。
     */
    fun moveDynamicPinRows(action: Action, pin: Pin, steps: Int) {
        if (steps == 0) return
        val t = task ?: return
        val pins = action.getPins()
        val rows = pinRows(action, pin).toMutableList()
        val from = PinRowReorder.rowIndexOf(rows, pin)
        if (from < 0) return
        val beforePins = pins.toList()
        val beforeLinks = PinSnapshot.captureAround(t, listOf(action))
        var current = from
        var moved = false
        val sign = if (steps > 0) 1 else -1
        repeat(abs(steps)) {
            val next = current + sign
            if (!PinRowReorder.canMove(rows, current, next)) return@repeat
            if (PinRowReorder.move(pins, rows, current, next)) {
                rows.add(next, rows.removeAt(current))
                current = next
                moved = true
            }
        }
        if (!moved) return
        val afterPins = pins.toList()
        val afterLinks = PinSnapshot.captureAround(t, listOf(action))
        record(
            PinListChangeCommand(t, action.id, beforePins, afterPins, beforeLinks, afterLinks, "排序针脚"),
        )
        state.bumpGeometry()
        bump(save = true)
    }

    // 删除动态针脚；整份顺序/连线快照由命令恢复
    fun removeDynamicPin(action: Action, pin: Pin) {
        val t = task ?: return
        if (!pin.isDynamic || !action.getPins().contains(pin)) return
        val beforePins = action.getPins().toList()
        val beforeLinks = PinSnapshot.captureAround(t, listOf(action))
        action.removePin(t, pin)
        val afterPins = action.getPins().toList()
        if (afterPins.size == beforePins.size) return
        val afterLinks = PinSnapshot.captureAround(t, listOf(action))
        record(PinListChangeCommand(t, action.id, beforePins, afterPins, beforeLinks, afterLinks, "删除针脚"))
        state.bumpGeometry()
        bump(save = true)
    }

    // ===== 搜索/定位 =====

    fun openSearch() {
        state.search = SearchState(active = true)
    }

    fun closeSearch() {
        state.search = SearchState()
    }

    fun updateSearch(query: String) {
        state.search = state.search.copy(query = query)
        refreshSearchHits()
    }

    fun toggleSearchCaseSensitive() {
        state.search = state.search.copy(caseSensitive = !state.search.caseSensitive)
        refreshSearchHits()
    }

    fun toggleSearchRegex() {
        state.search = state.search.copy(regex = !state.search.regex)
        refreshSearchHits()
    }

    fun toggleSearchPinyin() {
        state.search = state.search.copy(pinyin = !state.search.pinyin)
        refreshSearchHits()
    }

    fun toggleSearchPosition() {
        state.search = state.search.copy(position = !state.search.position)
        refreshSearchHits()
    }

    private fun matchesSearch(text: String, query: String): Boolean {
        val search = state.search
        if (SearchMatcher.matches(text, query, search.caseSensitive, search.regex)) return true
        return search.pinyin && !search.regex && AppUtil.isStringContainsWithPinyin(text, query)
    }

    private fun refreshSearchHits() {
        val search = state.search
        val hits = if (search.query.isBlank()) {
            emptyList()
        } else {
            collectSearchHits(search.query, search.kind)
        }
        state.search = search.copy(
            hits = hits,
            index = 0,
            // 查询非空就保留面板，避免过滤到 0 条后无法切回其它档
            resultsVisible = search.query.isNotBlank(),
        )
    }

    // 全部/卡片/针脚过滤；切换后用当前 query 立即重扫
    fun setSearchKind(kind: SearchKind) {
        state.search = state.search.copy(kind = kind)
        refreshSearchHits()
    }

    fun showSearchResults() {
        if (state.search.hits.isEmpty()) return
        state.search = state.search.copy(resultsVisible = true)
    }

    fun selectSearchHit(index: Int, gridPx: Float = 0f, density: Float = 1f) {
        val search = state.search
        val hit = search.hits.getOrNull(index) ?: return
        state.search = search.copy(index = index, resultsVisible = false)
        state.selection = setOf(hit.actionId)
        if (gridPx > 0f) focusCardCenter(hit.actionId, select = false, gridPx = gridPx, density = density)
        else focusAction(hit.actionId)
    }

    fun stepSearch(delta: Int, gridPx: Float = 0f, density: Float = 1f) {
        val search = state.search
        if (search.hits.isEmpty()) return
        selectSearchHit((search.index + delta).coerceIn(0, search.hits.lastIndex), gridPx, density)
    }

    fun focusAction(actionId: String) {
        state.focusActionId = actionId
        state.focusToken++
    }

    private fun collectSearchHits(query: String, kind: SearchKind): List<SearchHit> {
        val t = task ?: return emptyList()
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val result = ArrayList<SearchHit>()
        for (action in t.getActions()) {
            if (action == null) continue
            val actionTitle = action.title.orEmpty()
            val desc = action.description.orEmpty()
            val posText = "${action.pos.x},${action.pos.y}"
            val posMatch = state.search.position && matchesSearch(posText, q)
            if (kind != SearchKind.PIN &&
                (matchesSearch(actionTitle, q) || matchesSearch(desc, q) || posMatch)
            ) {
                result.add(
                    SearchHit(
                        action.id, null, actionTitle,
                        if (posMatch) "位置 $posText" else desc,
                    ),
                )
            }
            if (kind != SearchKind.CARD) {
                for (pin in action.getPins()) {
                    val pinTitle = pin.title.orEmpty()
                    val value = pin.pinValue()?.toString().orEmpty().take(120)
                    if (matchesSearch(pinTitle, q) || matchesSearch(value, q)) {
                        result.add(
                            SearchHit(
                                actionId = action.id,
                                pinId = pin.id,
                                title = "$actionTitle · $pinTitle",
                                detail = value,
                            )
                        )
                    }
                }
            }
            if (result.size >= 300) break
        }
        return result
    }

    // ===== 拖动 =====

    fun beginDrag(actionIds: Set<String>, actionList: List<Action>) {
        val positions = LinkedHashMap<String, Point>()
        actionList.filter { it.id in actionIds }.forEach { positions[it.id] = Point(it.pos) }
        if (positions.isEmpty()) return
        state.drag = DragSession(actionIds = positions.keys, startPositions = positions)
    }

    fun updateDrag(delta: Offset) {
        val drag = state.drag ?: return
        state.drag = drag.copy(
            pendingOffset = drag.pendingOffset + delta,
            moved = drag.moved || delta != Offset.Zero,
        )
    }

    fun commitDrag(gridPx: Float) {
        val t = task ?: return
        val drag = state.drag
        state.drag = null
        if (drag == null || !drag.moved) return
        val after = LinkedHashMap<String, Point>()
        var changed = false
        for ((id, start) in drag.startPositions) {
            val action = t.getAction(id) ?: continue
            val dx = (drag.pendingOffset.x / gridPx).roundToInt()
            val dy = (drag.pendingOffset.y / gridPx).roundToInt()
            val target = Point(start.x + dx, start.y + dy)
            if (target != action.pos) {
                action.setPos(target.x, target.y)
                state.updatePosition(id, target.x, target.y)
                changed = true
            }
            after[id] = target
        }
        if (!changed) return
        record(MoveActionsCommand(t, drag.startPositions, after))
        bump(save = true)
    }

    fun cancelDrag() {
        state.drag = null
    }

    // ===== 连线 =====

    fun beginLink(pin: Pin, startContent: Offset) {
        val owner = pin.ownerId ?: return
        state.linkPreview = LinkPreview(
            sourcePinId = pin.id,
            sourceActionId = owner,
            fromOut = pin.isOut,
            vertical = pin.isVertical,
            startContent = startContent,
            pointerContent = startContent,
        )
    }

    fun updateLink(pointerContent: Offset, targetPinId: String?) {
        val preview = state.linkPreview ?: return
        // 命中目标时线头吸附到槽心，手指略偏也能确认连接
        val snapped = targetPinId?.let { id ->
            state.pinSlots[id]?.let { Offset(it.centerX(), it.centerY()) }
        } ?: pointerContent
        state.linkPreview = preview.copy(pointerContent = snapped, targetPinId = targetPinId)
    }

    fun cancelLink() {
        state.linkPreview = null
    }

    // 结束拖线：命中目标针脚即建连；目标不合法则只取消预览
    fun finishLink(targetPinId: String?) {
        val preview = state.linkPreview ?: return
        state.linkPreview = null
        val t = task ?: return
        val targetId = targetPinId ?: return
        val sourcePin = PinSnapshot.resolve(t, PinSnapshot.key(preview.sourceActionId, preview.sourcePinId))
            ?: return
        val targetPin = findPinById(targetId) ?: return
        connect(sourcePin, targetPin)
    }

    fun connect(sourcePin: Pin, targetPin: Pin) {
        val t = task ?: return
        if (sourcePin.isOut == targetPin.isOut) return
        if (!sourcePin.linkAble(targetPin)) return
        val before = PinSnapshot.capture(listOf(sourcePin, targetPin))
        sourcePin.mutualAddLink(t, targetPin)
        val after = PinSnapshot.capture(listOf(sourcePin, targetPin))
        record(LinkChangeCommand(t, before, after, "连接针脚"))
        state.bumpGeometry()
        bump(save = true)
    }

    fun disconnect(pin: Pin) {
        val t = task ?: return
        if (!pin.isLinked) return
        val before = capturePinAndLinked(t, pin)
        pin.clearLinks(t)
        val after = capturePinAndLinked(t, pin)
        record(LinkChangeCommand(t, before, after, "断开针脚"))
        state.bumpGeometry()
        bump(save = true)
    }

    // 点按已连接针脚两次：断开前给一个确认菜单，避免误触
    fun showPinMenu(pin: Pin) {
        if (!pin.isLinked) return
        state.pinMenuKey = PinSnapshot.key(pin)
    }

    fun dismissPinMenu() {
        state.pinMenuKey = null
    }

    fun disconnectFromMenu() {
        val key = state.pinMenuKey ?: return
        state.pinMenuKey = null
        val t = task ?: return
        val pin = PinSnapshot.resolve(t, key) ?: return
        disconnect(pin)
    }

    private fun capturePinAndLinked(t: Task, pin: Pin): LinkedHashMap<String, HashMap<String, String>> {
        val pins = LinkedHashSet<Pin>()
        pins.add(pin)
        for ((pinId, actionId) in pin.links) {
            PinSnapshot.resolve(t, PinSnapshot.key(actionId, pinId))?.let { pins.add(it) }
        }
        return PinSnapshot.capture(pins)
    }

    fun findPinById(pinId: String): Pin? {
        val t = task ?: return null
        for (action in t.getActions()) {
            if (action == null) continue
            action.getPinById(pinId)?.let { return it }
        }
        return null
    }

    fun findAction(actionId: String): Action? = task?.getAction(actionId)

    // ===== 属性：展开/锁定/描述/大小 =====

    fun cycleExpand(action: Action) {
        val before = action.expandType
        val after = when (before) {
            Action.ExpandType.NONE -> if (action.canExpand()) Action.ExpandType.HALF else Action.ExpandType.FULL
            Action.ExpandType.HALF -> Action.ExpandType.FULL
            Action.ExpandType.FULL -> Action.ExpandType.NONE
        }
        action.expandType = after
        record(PropertyCommand(task ?: return, action.id, PropertyKind.EXPAND, before, after, "展开状态"))
        state.bumpGeometry()
        bump(save = true)
    }

    fun toggleLock(action: Action) {
        val before = action.isLocked
        action.isLocked = !before
        record(PropertyCommand(task ?: return, action.id, PropertyKind.LOCK, before, !before, "锁定卡片"))
        bump(save = true)
    }

    fun setDescription(action: Action, description: String?, save: Boolean = true) {
        val before = action.description
        if (before == description) return
        action.description = description
        record(PropertyCommand(task ?: return, action.id, PropertyKind.DESCRIPTION, before, description, "卡片描述"))
        state.bumpGeometry()
        bump(save = save)
    }

    // ShowText 卡的网格尺寸（方案阶段 1.2 透明文本卡）：拖动右下角改尺寸，一次拖动一条命令
    fun setShowTextSize(action: Action, size: Point, save: Boolean = true) {
        val showText = action as? ShowTextAction ?: return
        val before = Point(showText.size)
        val after = Point(size)
        if (before == after) return
        showText.size = after
        record(PropertyCommand(task ?: return, action.id, PropertyKind.SHOW_TEXT_SIZE, before, after, "文本卡尺寸"))
        state.bumpGeometry()
        bump(save = save)
    }

    // ===== 针脚值编辑 =====

    fun beginValueEdit(pin: Pin) {
        val key = PinSnapshot.key(pin) ?: return
        if (editingKey != null && editingKey != key) commitValueEdit()
        if (editingKey == key) return
        editingKey = key
        editingBefore = pin.pinValue()?.copy()
        state.editingPinId = pin.id
    }

    fun commitValueEdit() {
        val key = editingKey ?: return
        val before = editingBefore
        editingKey = null
        editingBefore = null
        state.editingPinId = null
        val t = task ?: return
        val pin = PinSnapshot.resolve(t, key) ?: return
        val after = pin.pinValue()?.copy()
        if (sameValue(before, after)) return
        record(PinValueCommand(t, key, before, after))
        bump(save = true)
    }

    fun cancelValueEdit() {
        editingKey = null
        editingBefore = null
        state.editingPinId = null
    }

    // 值控件完成一次修改：通知监听方后提交编辑
    fun onPinValueChanged(pin: Pin) {
        val t = task ?: return
        pin.notifyValueUpdated(t)
        commitValueEdit()
        state.bumpGeometry()
    }

    // 经典 Dialog 桥接返回后统一提交：begin -> 改值 -> onChanged
    fun commitExternalValueEdit(pin: Pin) {
        onPinValueChanged(pin)
    }

    private fun sameValue(left: PinBase?, right: PinBase?): Boolean {
        if (left === right) return true
        if (left == null || right == null) return false
        return try {
            GsonUtil.toJson(left) == GsonUtil.toJson(right)
        } catch (_: Exception) {
            false
        }
    }

    // ===== 长截图（方案 §6.4）：进度/结果都只进 UI 状态，编码在面板层做 =====

    fun startCapture(): Boolean {
        if (state.capture?.running == true) return false
        state.capture = CaptureState(running = true)
        return true
    }

    fun finishCapture(file: File, width: Int, height: Int, preview: android.graphics.Bitmap?) {
        state.capture = CaptureState(file = file, width = width, height = height, preview = preview)
    }

    fun updateCaptureProgress(progress: Float) {
        val capture = state.capture ?: return
        state.capture = capture.copy(progress = progress.coerceIn(0f, 1f))
    }

    // 取消长截图：只清 UI 状态，Panel 的循环据此中止
    fun cancelCapture() {
        state.capture = null
    }

    fun failCapture() {
        state.capture = CaptureState(failed = true)
    }

    fun dismissCapture() {
        state.capture = null
    }

    // ===== 外部变化：任务/变量监听统一 bump =====

    override fun onCreate(task: Task) {
        if (task.id == this.task?.id) {
            state.syncPositions(this.task)
            bump(save = false)
        }
    }

    override fun onUpdate(task: Task) {
        if (task.id == this.task?.id) {
            state.syncPositions(this.task)
            bump(save = false)
        }
    }

    override fun onRemove(task: Task) {
        if (task.id == this.task?.id) {
            state.syncPositions(this.task)
            bump(save = false)
        }
    }

    override fun onCreate(variable: Variable) {
        // 变量变化与任务无关，只刷新画布上的摘要（不落盘）
        state.syncPositions(task)
        bump(save = false)
    }

    override fun onUpdate(variable: Variable) {
        bump(save = false)
    }

    override fun onRemove(variable: Variable) {
        bump(save = false)
    }
}
