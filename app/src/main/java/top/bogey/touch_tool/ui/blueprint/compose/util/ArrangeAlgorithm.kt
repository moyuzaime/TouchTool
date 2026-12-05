package top.bogey.touch_tool.ui.blueprint.compose.util

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 整理算法（方案 §6.3）：把经典 `CardLayoutHelper.ActionArea` 的 arrange/compact 抽成纯几何。
 *
 * 输入是与模型无关的节点图（尺寸/锁定/子节点顺序），输出 `actionId -> 网格坐标`，
 * 不读也不写 Action/Pin，便于 JVM 单测；尺寸由调用方按实测或估算传入。
 *
 * 布局约定与经典一致：
 * - 执行链（输出执行针脚）向下排列，第一个子执行共用父级的「公共参数列」；
 * - 参数卡（输入值针脚）排在左侧列，逐行向下堆叠；
 * - `compact` 按前一分支的真实占位把后续分支向右让开，避免执行树互相重叠。
 *
 * 与经典实现的差异：经典根节点遇到重复的开始卡时用 `return` 直接结束整轮循环，
 * 会漏排后面的开始卡；这里恢复成 `continue`，只跳过重复项。
 */
object ArrangeAlgorithm {

    // 一次布局的矩形，纯 Kotlin 实现：单测里 android.graphics.RectF 的方法不可用
    class FloatRect(
        var left: Float = 0f,
        var top: Float = 0f,
        var right: Float = 0f,
        var bottom: Float = 0f,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top

        fun offset(dx: Float, dy: Float) {
            left += dx
            right += dx
            top += dy
            bottom += dy
        }
    }

    data class CardSizePx(val width: Int, val height: Int)

    data class GridPos(val x: Int, val y: Int)

    // 子节点：按针脚在动作里的顺序排列，execute=true 表示输出执行针脚连出去的执行链
    data class Child(val id: String, val execute: Boolean)

    data class Node(
        val id: String,
        val size: CardSizePx,
        val locked: Boolean = false,
        val children: List<Child> = emptyList(),
    )

    /**
     * @param roots 开始卡（StartAction + CustomStartAction）的 id，按任务里的顺序
     * @param nodes 全量节点图（键为 actionId）
     * @param gridPx 网格像素
     * @param paddingGrid 整理间距（网格数），与经典 `BLUEPRINT_CARD_ARRANGE_PADDING` 一致
     * @return 参与整理的卡片目标网格坐标；锁定卡不返回（保持原位置）
     */
    fun compute(
        roots: List<String>,
        nodes: Map<String, Node>,
        gridPx: Float,
        paddingGrid: Int = DEFAULT_PADDING_GRID,
    ): Map<String, GridPos> {
        if (gridPx <= 0f) return emptyMap()
        val handled = HashSet<String>()
        val offsetGrid = max(0, paddingGrid) * 2
        val executes = ArrayList<Area>()
        for (id in roots) {
            // 重复的开始卡只跳过自己，继续处理后一个（经典实现在这里是 return）
            if (!handled.add(id)) continue
            val node = nodes[id] ?: continue
            executes.add(Area(node, nodes, gridPx, offsetGrid, FloatRect(), true, handled))
        }
        if (executes.isEmpty()) return emptyMap()
        val root = Area(null, nodes, gridPx, offsetGrid, FloatRect(), true, handled).apply {
            this.executes += executes
        }
        root.arrange(0f, 0f, 0f)
        root.compact()
        return root.collectPositions()
    }

    private const val DEFAULT_PADDING_GRID = 2

    private class Area(
        val node: Node?,
        nodes: Map<String, Node>,
        val gridPx: Float,
        val offsetGrid: Int,
        val commonParamsArea: FloatRect,
        val execute: Boolean,
        handled: MutableSet<String>,
    ) {
        val pos = intArrayOf(0, 0)

        val actionArea: FloatRect =
            if (node == null) FloatRect()
            else FloatRect(
                0f,
                0f,
                formatToGridPx(node.size.width),
                formatToGridPx(node.size.height),
            )

        val allArea = FloatRect()
        val paramsArea = FloatRect()
        val occupiedArea = FloatRect()
        val executes = ArrayList<Area>()
        val params = ArrayList<Area>()

        init {
            val children = node?.children.orEmpty()
            // 先按针脚顺序完成去重（与经典的 handledActions 时机一致），再分参数/执行两条链
            val newChildren = ArrayList<Child>(children.size)
            for (child in children) {
                if (!handled.add(child.id)) continue
                newChildren.add(child)
            }
            val executeChildren = newChildren.filter { it.execute }
            val paramChildren = newChildren.filter { !it.execute }

            for ((index, child) in paramChildren.withIndex()) {
                val childNode = nodes[child.id] ?: continue
                val area = Area(childNode, nodes, gridPx, offsetGrid, FloatRect(), false, handled)
                params.add(area)
                paramsArea.right = max(paramsArea.right, area.allArea.right)
                paramsArea.bottom += area.allArea.height +
                    (if (index == paramChildren.lastIndex) 0f else gridPx)
            }

            commonParamsArea.right = max(commonParamsArea.right, paramsArea.right)
            commonParamsArea.bottom += max(actionArea.height, paramsArea.height)

            allArea.right = paramsArea.width + gridPx * offsetGrid + actionArea.width
            allArea.bottom = max(actionArea.height, paramsArea.height)

            for ((index, child) in executeChildren.withIndex()) {
                val childNode = nodes[child.id] ?: continue
                // 第一个执行共用父级的公共参数列，后续执行各用新列
                executes.add(
                    Area(
                        childNode, nodes, gridPx, offsetGrid,
                        if (index == 0) commonParamsArea else FloatRect(), true, handled,
                    )
                )
            }
        }

        fun arrange(startX: Float, startY: Float, offset: Float): FloatRect {
            val gridOffset = gridPx * offsetGrid
            if (node != null) {
                pos[0] = formatToGrid(startX + offset)
                pos[1] = formatToGrid(startY)
            }

            var areaTotalWidth = 0f
            var areaTotalHeight = 0f

            var executeStartX = startX
            val executeStartY = startY + allArea.height + (if (node == null) 0f else gridOffset)
            for ((index, area) in executes.withIndex()) {
                val occupied = area.arrange(executeStartX, executeStartY, area.commonParamsArea.width)
                val realExecuteWidth = area.commonParamsArea.width + occupied.width + gridOffset
                executeStartX += realExecuteWidth
                areaTotalWidth += if (index == 0) occupied.width else realExecuteWidth
                areaTotalHeight = max(areaTotalHeight, occupied.height)
            }

            var paramStartX = startX
            var paramStartY = startY
            for (area in params) {
                var paramOffset = commonParamsArea.width - area.actionArea.width - gridOffset
                if (!execute) paramOffset = offset - area.actionArea.width - gridOffset
                area.arrange(paramStartX, paramStartY, paramOffset)
                paramStartY += area.allArea.height + gridPx
            }

            areaTotalHeight += allArea.height + gridOffset

            occupiedArea.right = max(actionArea.width, areaTotalWidth)
            occupiedArea.bottom = max(allArea.height, areaTotalHeight)
            return occupiedArea
        }

        // 后续分支按前一支的真实占位向右让开，避免执行树互相压住
        fun compact() {
            val gridOffset = gridPx * offsetGrid
            val rectList = ArrayList<FloatRect>()
            for ((index, area) in executes.withIndex()) {
                area.compact()
                if (index == 0) continue
                val prevArea = executes[index - 1]
                getAllActionArea(rectList, prevArea)
                val rectF = calculateRealActionArea(area)
                val left = rectF.left - area.commonParamsArea.width
                val right = rectF.left + area.occupiedArea.width
                val bottom = max(rectF.bottom, rectF.top + area.occupiedArea.height)
                val blockArea = FloatRect(left, rectF.top, right, bottom)
                val minLeft = findMinLeft(rectList, blockArea)
                val targetLeft = minLeft + gridOffset + area.commonParamsArea.width
                offsetActionArea(area, formatToGrid(targetLeft - rectF.left))
            }
        }

        fun collectPositions(into: MutableMap<String, GridPos> = LinkedHashMap()): Map<String, GridPos> {
            val current = node
            if (current != null && !current.locked) {
                into[current.id] = GridPos(pos[0], pos[1])
            }
            for (area in executes) area.collectPositions(into)
            for (area in params) area.collectPositions(into)
            return into
        }

        private fun offsetActionArea(area: Area, grid: Int) {
            if (grid == 0) return
            area.pos[0] += grid
            for (item in area.executes) offsetActionArea(item, grid)
            for (item in area.params) offsetActionArea(item, grid)
        }

        private fun getAllActionArea(rectList: MutableList<FloatRect>, area: Area) {
            rectList.add(calculateRealActionArea(area))
            for (item in area.executes) getAllActionArea(rectList, item)
            for (item in area.params) getAllActionArea(rectList, item)
        }

        private fun calculateRealActionArea(area: Area): FloatRect {
            val x = area.pos[0] * area.gridPx
            val y = area.pos[1] * area.gridPx
            return FloatRect(
                x + area.actionArea.left,
                y + area.actionArea.top,
                x + area.actionArea.right,
                y + area.actionArea.bottom,
            )
        }

        private fun findMinLeft(rectList: List<FloatRect>, blockArea: FloatRect): Float {
            var minLeft = 0f
            for (rect in rectList) {
                // 跳过不在同一行的
                if (rect.bottom < blockArea.top || rect.top > blockArea.bottom) continue
                minLeft = max(rect.right, minLeft)
            }
            return minLeft
        }

        private fun formatToGridPx(size: Int): Float =
            (kotlin.math.round(size / gridPx) * gridPx)

        private fun formatToGrid(size: Float): Int = (size / gridPx).roundToInt()
    }
}
