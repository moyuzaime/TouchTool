package top.bogey.touch_tool.ui.blueprint.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString
import top.bogey.touch_tool.ui.blueprint.compose.util.PinRowReorder

/**
 * 成组行（方案阶段 1.2/2.5）：同组动态针脚并一行、默认针脚自占一行且阻断排序、
 * 松手后只把参与排序的针脚写回原槽位。
 */
class PinRowReorderTest {

    private fun pin(id: String, dynamic: Boolean): Pin {
        val pin = Pin(PinString(), 0, false, dynamic)
        pin.id = id
        return pin
    }

    @Test
    fun groupsDynamicPinsByGroupSize() {
        val p1 = pin("p1", true)
        val p2 = pin("p2", true)
        val p3 = pin("p3", true)
        val rows = PinRowReorder.rows(listOf(p1, p2, p3), vertical = false, out = false, groupSize = 2)
        assertEquals(2, rows.size)
        assertEquals(listOf(p1, p2), rows[0].pins)
        assertTrue(rows[0].dynamic)
        assertEquals(listOf(p3), rows[1].pins)
        assertTrue(rows[1].dynamic)
    }

    @Test
    fun defaultPinTakesOwnRowAndBlocksMove() {
        val p1 = pin("p1", true)
        val p2 = pin("p2", true)
        val def = pin("def", false)
        val pins = mutableListOf(p1, p2, def)
        val rows = PinRowReorder.rows(pins, vertical = false, out = false, groupSize = 2)
        assertEquals(2, rows.size)
        assertFalse(rows[1].dynamic)
        assertFalse(PinRowReorder.canMove(rows, 0, 1))
        assertTrue(PinRowReorder.canMove(rows, 0, 0) == false)
    }

    @Test
    fun moveWritesDraggedPinsBackIntoTheirSlots() {
        val p1 = pin("p1", true)
        val p2 = pin("p2", true)
        val p3 = pin("p3", true)
        val p4 = pin("p4", true)
        val pins = mutableListOf(p1, p2, p3, p4)
        val rows = PinRowReorder.rows(pins, vertical = false, out = false, groupSize = 2)
        assertEquals(2, rows.size)
        assertTrue(PinRowReorder.move(pins, rows, 0, 1))
        // 两行整体交换，槽位数量不变
        assertEquals(listOf(p3, p4, p1, p2), pins)
    }

    @Test
    fun moveRejectsCrossDefaultRows() {
        val p1 = pin("p1", true)
        val def = pin("def", false)
        val p3 = pin("p3", true)
        val pins = mutableListOf(p1, def, p3)
        val rows = PinRowReorder.rows(pins, vertical = false, out = false, groupSize = 1)
        assertEquals(3, rows.size)
        assertFalse(PinRowReorder.move(pins, rows, 0, 2))
        assertEquals(listOf(p1, def, p3), pins)
    }

    @Test
    fun previewShiftsOnlyAffectedRows() {
        val p1 = pin("p1", true)
        val p2 = pin("p2", true)
        val p3 = pin("p3", true)
        val rows = PinRowReorder.rows(listOf(p1, p2, p3), vertical = false, out = false, groupSize = 1)
        val down = PinRowReorder.previewShifts(rows, from = 0, steps = 2, rowHeightDp = 36f)
        assertEquals(-36f, down["p2"])
        assertEquals(-36f, down["p3"])
        assertNull(down["p1"])
        val up = PinRowReorder.previewShifts(rows, from = 2, steps = -1, rowHeightDp = 36f)
        assertEquals(36f, up["p2"])
        assertNull(up["p3"])
    }

    @Test
    fun rowIndexOfFindsOwningRow() {
        val p1 = pin("p1", true)
        val p2 = pin("p2", true)
        val p3 = pin("p3", true)
        val rows = PinRowReorder.rows(listOf(p1, p2, p3), vertical = false, out = false, groupSize = 2)
        assertEquals(0, PinRowReorder.rowIndexOf(rows, p2))
        assertEquals(1, PinRowReorder.rowIndexOf(rows, p3))
        assertEquals(-1, PinRowReorder.rowIndexOf(rows, pin("other", true)))
    }
}
