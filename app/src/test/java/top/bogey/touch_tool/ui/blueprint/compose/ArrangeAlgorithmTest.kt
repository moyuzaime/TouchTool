package top.bogey.touch_tool.ui.blueprint.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangeAlgorithm
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangeAlgorithm.CardSizePx
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangeAlgorithm.Child
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangeAlgorithm.GridPos
import top.bogey.touch_tool.ui.blueprint.compose.util.ArrangeAlgorithm.Node

/**
 * 整理算法（方案 §6.3）的纯几何约束：
 * 执行链向下、参数卡在左侧列、锁定卡不参与、重复开始卡不重复排。
 */
class ArrangeAlgorithmTest {

    private val grid = 10f
    private val card = CardSizePx(100, 50)

    private fun chainNodes(locked: Boolean = false) = mapOf(
        "start" to Node("start", card, children = listOf(Child("delay", true))),
        "delay" to Node("delay", card, locked = locked),
    )

    @Test
    fun chainMovesDownByCardHeightAndGap() {
        val positions = ArrangeAlgorithm.compute(listOf("start"), chainNodes(), grid, 2)
        assertEquals(GridPos(0, 0), positions["start"])
        // 卡片高 50px = 5 格，间距 offsetGrid*2 = 4 格
        assertEquals(GridPos(0, 9), positions["delay"])
    }

    @Test
    fun lockedCardKeepsItsPosition() {
        val positions = ArrangeAlgorithm.compute(listOf("start"), chainNodes(locked = true), grid, 2)
        assertTrue(positions.containsKey("start"))
        assertFalse(positions.containsKey("delay"))
    }

    @Test
    fun duplicateRootsAreSkippedButOthersStillArranged() {
        val nodes = mapOf(
            "a" to Node("a", card),
            "b" to Node("b", card),
        )
        val positions = ArrangeAlgorithm.compute(listOf("a", "a", "b"), nodes, grid, 2)
        assertTrue(positions.containsKey("a"))
        assertTrue(positions.containsKey("b"))
    }

    @Test
    fun paramCardSitsLeftOfParent() {
        val nodes = mapOf(
            "start" to Node("start", card, children = listOf(Child("delay", true))),
            "delay" to Node("delay", card, children = listOf(Child("value", false))),
            "value" to Node("value", card),
        )
        val positions = ArrangeAlgorithm.compute(listOf("start"), nodes, grid, 2)
        // 第一个执行链子节点共用父级的公共参数列：开始卡被参数列宽（14 格）推右
        assertEquals(GridPos(14, 0), positions["start"])
        assertEquals(GridPos(14, 9), positions["delay"])
        // 参数卡：公共列宽 14 - 自身宽 10 - 间距 4 = 0 格，与父卡同列起算
        assertEquals(GridPos(0, 9), positions["value"])
    }

    @Test
    fun paddingZeroRemovesExtraGap() {
        val nodes = mapOf(
            "start" to Node("start", card, children = listOf(Child("delay", true))),
            "delay" to Node("delay", card),
        )
        val positions = ArrangeAlgorithm.compute(listOf("start"), nodes, grid, 0)
        assertEquals(GridPos(0, 5), positions["delay"])
    }

    @Test
    fun emptyRootsReturnEmpty() {
        assertTrue(ArrangeAlgorithm.compute(emptyList(), chainNodes(), grid, 2).isEmpty())
    }
}
