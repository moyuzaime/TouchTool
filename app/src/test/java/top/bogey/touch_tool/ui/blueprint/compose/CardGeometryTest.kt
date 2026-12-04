package top.bogey.touch_tool.ui.blueprint.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.bogey.touch_tool.bean.action.Action
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.pin_execute.PinExecute
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString
import top.bogey.touch_tool.ui.blueprint.compose.util.CardGeometry
import kotlin.math.abs

class CardGeometryTest {

    private fun pin(value: top.bogey.touch_tool.bean.pin.pin_objects.PinBase, out: Boolean, hide: Boolean = false) =
        Pin(value, 0, out, false, hide)

    private val left = pin(PinString(), false)
    private val right = pin(PinString(), true)
    private val topIn = pin(PinExecute(), false)
    private val bottomOut = pin(PinExecute(), true)
    private val hidden = pin(PinString(), false, hide = true)

    @Test
    fun sectionsSplitByDirection() {
        val sections = CardGeometry.sections(Action.ExpandType.FULL, listOf(left, right, topIn, bottomOut), null)
        assertEquals(listOf(topIn), sections.top)
        assertEquals(listOf(left), sections.left)
        assertEquals(listOf(right), sections.right)
        assertEquals(listOf(bottomOut), sections.bottom)
    }

    @Test
    fun halfHidesHiddenPinsButKeepsLinkedOnes() {
        val half = CardGeometry.sections(Action.ExpandType.HALF, listOf(left, hidden), null)
        assertFalse(half.left.contains(hidden))
        assertEquals(1, half.left.size)

        // 连线优先：隐藏针脚一旦已连接必须显示
        hidden.directAddLink(left)
        val linked = CardGeometry.sections(Action.ExpandType.HALF, listOf(left, hidden), null)
        assertTrue(linked.left.contains(hidden))
    }

    @Test
    fun noneOnlyKeepsLinkedPins() {
        val unlinked = CardGeometry.sections(Action.ExpandType.NONE, listOf(left, right), null)
        assertTrue(unlinked.left.isEmpty())
        assertTrue(unlinked.right.isEmpty())

        left.directAddLink(right)
        right.directAddLink(left)
        val linked = CardGeometry.sections(Action.ExpandType.NONE, listOf(left, right), null)
        assertEquals(listOf(left), linked.left)
        assertEquals(listOf(right), linked.right)
    }

    @Test
    fun slotCenterSitsOnCardEdges() {
        val width = 300f
        val leftCenter = CardGeometry.slotCenter(
            null, null, Action.ExpandType.FULL, listOf(left, right), left, width, 1f,
        )
        val rightCenter = CardGeometry.slotCenter(
            null, null, Action.ExpandType.FULL, listOf(left, right), right, width, 1f,
        )
        assertTrue(abs(leftCenter.x) < 0.01f)
        assertTrue(abs(rightCenter.x - width) < 0.01f)
        assertEquals(leftCenter.y, rightCenter.y, 0.01f)
    }
}
