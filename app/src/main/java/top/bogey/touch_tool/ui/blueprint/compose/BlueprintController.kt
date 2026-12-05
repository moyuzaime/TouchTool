package top.bogey.touch_tool.ui.blueprint.compose

import android.graphics.Point
import android.graphics.RectF
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.PinAdd
import top.bogey.touch_tool.bean.pin.pin_objects.PinBase
import top.bogey.touch_tool.bean.save.task.TaskSaveListener
import top.bogey.touch_tool.bean.save.task.TaskSaver
import top.bogey.touch_tool.bean.save.variable.VariableSaveListener
import top.bogey.touch_tool.bean.save.variable.VariableSaver
import top.bogey.touch_tool.bean.task.Task
import top.bogey.touch_tool.bean.task.Variable
import top.bogey.touch_tool.ui.blueprint.compose.undo.ComposeUndoManager
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.AddActionsCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.LinkChangeCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.MoveActionsCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PinListChangeCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PinSnapshot
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PinValueCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.TaskCodeApplyCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PropertyCommand
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.PropertyKind
import top.bogey.touch_tool.ui.blueprint.compose.undo.commands.RemoveActionsCommand
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import top.bogey.touch_tool.ui.blueprint.compose.util.ClipboardLinks
import top.bogey.touch_tool.ui.blueprint.compose.util.PinReorder
import top.bogey.touch_tool.ui.blueprint.compose.util.SearchMatcher
import top.bogey.touch_tool.ui.blueprint.compose.util.pinValue
import top.bogey.touch_tool.utils.AppUtil
import top.bogey.touch_tool.utils.GsonUtil
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 所有写操作的唯一入口：改模型 -> 记录撤销 -> bump revision -> 按需 task.save()。
 * 拖动、连线预览、值编辑的中间态留在 BlueprintUiState，结束时才写模型并记一条命令。
 */
class BlueprintController(
    private val state: BlueprintUiState,
    private val undo: ComposeUndoManager,
) : TaskSaveListener, VariableSaveListener {

    // 页面内复制缓冲：存 newCopy 出来的动作（已断外部连线），粘贴时再 newCopy 取新 id
    private var clipboard: List<Action> = emptyList()
    // 组内连线按 (动作下标, 针脚下标) 记录，粘贴后在新副本上重建
    private var clipboardLinks: List<Pair<Pair<Int, Int>, Pair<Int, Int>>> = emptyList()
    var clipboardSize by mutableStateOf(0)
        private set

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
        this.task = task
        state.taskId = task.id
        state.title = task.title.orEmpty()
        state.loaded = true
        state.loadFailed = false
        state.selection = emptySet()
        state.cardMenuActionId = null
        state.pinMenuKey = null
        clipboard = emptyList()
        clipboardLinks = emptyList()
        clipboardSize = 0
        state.clearLayout()
        state.syncPositions(task)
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

    // 复制选中卡到页面内剪贴板：保动作/值/组内连线，不保外部连线
    fun copySelection(): Int {
        val t = task ?: return 0
        val selected = t.getActions().filter { it.id in state.selection }
        if (selected.isEmpty()) return 0
        val links = ClipboardLinks.collect(selected.map { it.getPins() })
        clipboard = selected.map { it.newCopy() }
        clipboardLinks = links.map { (from, to) ->
            (from.actionIndex to from.pinIndex) to (to.actionIndex to to.pinIndex)
        }
        clipboardSize = clipboard.size
        return clipboardSize
    }

    // 粘贴到视口中心：整组按包围盒居中，一条 AddActions 命令撤销
    fun pasteClipboard(gridPx: Float, density: Float): Int {
        val t = task ?: return 0
        if (clipboard.isEmpty()) return 0
        val viewport = state.viewport
        if (viewport.width <= 0 || viewport.height <= 0) return 0
        val copies = clipboard.map { it.newCopy() }
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (copy in copies) {
            val size = CardGeometry.estimateSize(t, copy, density)
            val x = copy.pos.x * gridPx
            val y = copy.pos.y * gridPx
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + size.width)
            bottom = maxOf(bottom, y + size.height)
        }
        val center = state.camera.screenToContent(
            Offset(viewport.width / 2f, viewport.height / 2f)
        )
        val dx = ((center.x - (right - left) / 2f - left) / gridPx).roundToInt()
        val dy = ((center.y - (bottom - top) / 2f - top) / gridPx).roundToInt()
        for (copy in copies) {
            copy.getPos().offset(dx, dy)
            t.addAction(copy)
        }
        // 先全部入任务，再按记录重建组内连线
        for ((from, to) in clipboardLinks) {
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

    // 长按进入针脚拖动；相邻目标在第一次移动后确定
    fun startPinDrag(action: Action, pin: Pin) {
        state.draggingPinId = pin.id
        state.draggingTargetPinId = null
        state.draggingTargetOffsetDp = 0f
        state.draggingPreviewShifts = emptyMap()
    }

    // 拖动中给其它行做让位预览：只改绘制偏移，松手后才真正换位
    fun updatePinDragTarget(action: Action, pin: Pin, offset: Float, rowHeightPx: Float) {
        if (state.draggingPinId != pin.id) return
        val group = PinReorder.group(action.getPins(), pin)
        val from = group.indexOf(pin)
        if (from < 0) {
            state.draggingTargetPinId = null
            state.draggingTargetOffsetDp = 0f
            state.draggingPreviewShifts = emptyMap()
            return
        }
        val steps = (offset / rowHeightPx).roundToInt()
        state.draggingPreviewShifts =
            PinReorder.previewShifts(action.getPins(), pin, steps, CardGeometry.ROW_DP)
        // 未跨过半行时用 3dp 反向让位提示；跨行后由整行让位预览接管
        val target = if (steps == 0) PinReorder.target(action.getPins(), pin, if (offset > 0f) 1 else -1) else null
        state.draggingTargetPinId = target?.id
        state.draggingTargetOffsetDp =
            if (target != null) PinReorder.neighborOffsetDp(offset) else 0f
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

    // 一次拖动可能跨多行：整次拖动只记一条撤销命令
    fun moveDynamicPins(action: Action, pin: Pin, steps: Int) {
        if (steps == 0) return
        val t = task ?: return
        val pins = action.getPins()
        val beforePins = pins.toList()
        val beforeLinks = PinSnapshot.captureAround(t, listOf(action))
        val sign = if (steps > 0) 1 else -1
        var moved = false
        repeat(if (steps > 0) steps else -steps) {
            if (PinReorder.move(pins, pin, sign)) moved = true
        }
        if (!moved) return
        val afterPins = pins.toList()
        val afterLinks = PinSnapshot.captureAround(t, listOf(action))
        record(
            PinListChangeCommand(
                t, action.id, beforePins, afterPins, beforeLinks, afterLinks, "排序针脚",
            ),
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

    fun selectSearchHit(index: Int) {
        val search = state.search
        val hit = search.hits.getOrNull(index) ?: return
        state.search = search.copy(index = index, resultsVisible = false)
        state.selection = setOf(hit.actionId)
        focusAction(hit.actionId)
    }

    fun stepSearch(delta: Int) {
        val search = state.search
        if (search.hits.isEmpty()) return
        selectSearchHit((search.index + delta).coerceIn(0, search.hits.lastIndex))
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

    // 点按已连接针脚：不立即断线，先给一个确认菜单，避免误触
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

    // ===== 属性：展开/锁定/描述 =====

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

    fun setDescription(action: Action, description: String?) {
        val before = action.description
        if (before == description) return
        action.description = description
        record(PropertyCommand(task ?: return, action.id, PropertyKind.DESCRIPTION, before, description, "卡片描述"))
        state.bumpGeometry()
        bump(save = true)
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

    private fun sameValue(left: PinBase?, right: PinBase?): Boolean {
        if (left === right) return true
        if (left == null || right == null) return false
        return try {
            GsonUtil.toJson(left) == GsonUtil.toJson(right)
        } catch (_: Exception) {
            false
        }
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
