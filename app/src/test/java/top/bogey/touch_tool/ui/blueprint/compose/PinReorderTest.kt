package top.bogey.touch_tool.ui.blueprint.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString
import top.bogey.touch_tool.ui.blueprint.compose.util.PinReorder

class PinReorderTest {

    private fun pin(dynamic: Boolean, out: Boolean = false) =
        Pin(PinString(), 0, out, dynamic)

    @Test
    fun movesAdjacentDynamicPins() {
        val a = pin(true)
        val b = pin(true)
        val pins = mutableListOf(a, b)
        assertTrue(PinReorder.canMove(pins, b, -1))
        assertTrue(PinReorder.move(pins, b, -1))
        assertEquals(listOf(b, a), pins)
    }

    @Test
    fun blocksMoveAcrossDefaultPin() {
        val a = pin(true)
        val fixed = pin(false)
        val b = pin(true)
        val pins = mutableListOf(a, fixed, b)
        assertFalse(PinReorder.canMove(pins, b, -1))
        assertFalse(PinReorder.move(pins, b, -1))
        assertEquals(listOf(a, fixed, b), pins)
    }

    @Test
    fun blocksMoveAtEitherEnd() {
        val a = pin(true)
        val b = pin(true)
        val pins = mutableListOf(a, b)
        assertFalse(PinReorder.canMove(pins, a, -1))
        assertFalse(PinReorder.canMove(pins, b, 1))
    }

    @Test
    fun groupStopsAtDefaultPin() {
        val a = pin(true)
        val b = pin(true)
        val fixed = pin(false)
        val c = pin(true)
        val d = pin(true)
        val pins = listOf(a, b, fixed, c, d)
        assertEquals(listOf(a, b), PinReorder.group(pins, a))
        assertEquals(listOf(a, b), PinReorder.group(pins, b))
        assertEquals(listOf(c, d), PinReorder.group(pins, c))
        assertEquals(listOf(c, d), PinReorder.group(pins, d))
    }

    @Test
    fun groupSeparatesByDirection() {
        val input = pin(true, out = false)
        val output = pin(true, out = true)
        val anotherInput = pin(true, out = false)
        val pins = listOf(input, output, anotherInput)
        assertEquals(listOf(input), PinReorder.group(pins, input))
        assertEquals(listOf(output), PinReorder.group(pins, output))
        assertEquals(listOf(anotherInput), PinReorder.group(pins, anotherInput))
    }

    @Test
    fun neighborOffsetIsOppositeToDragDirection() {
        assertEquals(3f, PinReorder.neighborOffsetDp(-10f), 0.01f)
        assertEquals(-3f, PinReorder.neighborOffsetDp(10f), 0.01f)
        assertEquals(0f, PinReorder.neighborOffsetDp(0f), 0.01f)
    }

    @Test
    fun targetIsOnlyTheAdjacentPinInDragDirection() {
        val a = pin(true)
        val b = pin(true)
        val c = pin(true)
        val pins = listOf(a, b, c)
        assertEquals(a, PinReorder.target(pins, b, -1))
        assertEquals(c, PinReorder.target(pins, b, 1))
        assertEquals(null, PinReorder.target(pins, a, -1))
        assertEquals(null, PinReorder.target(pins, c, 1))
    }

    @Test
    fun previewShiftsOtherRowsOnly() {
        val a = pin(true)
        val b = pin(true)
        val c = pin(true)
        val pins = listOf(a, b, c)
        assertEquals(mapOf(c.id to -36f), PinReorder.previewShifts(pins, b, 1, 36f))
        assertEquals(mapOf(a.id to 36f), PinReorder.previewShifts(pins, b, -1, 36f))
        assertEquals(emptyMap<String, Float>(), PinReorder.previewShifts(pins, a, -1, 36f))
    }

    @Test
    fun ignoresDifferentDirectionOrNonDynamicPins() {
        val a = pin(true, out = false)
        val b = pin(true, out = true)
        val fixed = pin(false)
        val pins = mutableListOf(a, b, fixed)
        assertFalse(PinReorder.canMove(pins, b, -1))
        assertFalse(PinReorder.canMove(pins, fixed, 1))
    }
}
