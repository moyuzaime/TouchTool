package top.bogey.touch_tool.ui.blueprint.compose

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test
import top.bogey.touch_tool.ui.blueprint.compose.util.edgeScrollFactor

class EdgeScrollTest {

    private val width = 1000f
    private val height = 2000f
    private val edge = 100f

    @Test
    fun centerAndOutsideDoNotScroll() {
        assertEquals(Offset.Zero, edgeScrollFactor(Offset(500f, 1000f), width, height, edge))
        assertEquals(Offset.Zero, edgeScrollFactor(Offset(200f, 300f), 0f, height, edge))
        assertEquals(Offset.Zero, edgeScrollFactor(Offset(200f, 300f), width, height, 0f))
    }

    @Test
    fun edgesGiveFullOrPartialDirection() {
        assertEquals(Offset(1f, 0f), edgeScrollFactor(Offset(0f, 1000f), width, height, edge))
        assertEquals(Offset(-1f, 0f), edgeScrollFactor(Offset(1000f, 1000f), width, height, edge))
        assertEquals(Offset(0f, 1f), edgeScrollFactor(Offset(500f, 0f), width, height, edge))
        assertEquals(Offset(0f, -1f), edgeScrollFactor(Offset(500f, 2000f), width, height, edge))
        assertEquals(0.5f, edgeScrollFactor(Offset(50f, 1000f), width, height, edge).x, 0.0001f)
    }

    @Test
    fun cornersCombineBothAxes() {
        assertEquals(Offset(1f, 1f), edgeScrollFactor(Offset.Zero, width, height, edge))
        assertEquals(Offset(-1f, -1f), edgeScrollFactor(Offset(width, height), width, height, edge))
    }
}
