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
    fun ignoresDifferentDirectionOrNonDynamicPins() {
        val a = pin(true, out = false)
        val b = pin(true, out = true)
        val fixed = pin(false)
        val pins = mutableListOf(a, b, fixed)
        assertFalse(PinReorder.canMove(pins, b, -1))
        assertFalse(PinReorder.canMove(pins, fixed, 1))
    }
}
