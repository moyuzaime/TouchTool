package top.bogey.touch_tool.ui.blueprint.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import top.bogey.touch_tool.ui.blueprint.compose.gesture.CanvasHitTester
import top.bogey.touch_tool.ui.blueprint.compose.gesture.HitCard
import top.bogey.touch_tool.ui.blueprint.compose.gesture.HitPin

class CanvasHitTesterTest {

    private val cards = listOf(
        HitCard("a", Rect(0f, 0f, 100f, 100f)),
        HitCard("b", Rect(50f, 50f, 150f, 150f)),
    )

    @Test
    fun hitCardReturnsTopMost() {
        assertEquals("b", CanvasHitTester.hitCard(cards, Offset(75f, 75f))?.actionId)
        assertEquals("b", CanvasHitTester.hitCard(cards, Offset(120f, 120f))?.actionId)
    }

    @Test
    fun hitCardMissesOutside() {
        assertNull(CanvasHitTester.hitCard(cards, Offset(200f, 200f)))
    }

    @Test
    fun hitPinChoosesContainingSlot() {
        val pins = listOf(
            HitPin("p1", "a", false, false, Rect(0f, 0f, 20f, 20f)),
            HitPin("p2", "a", true, false, Rect(100f, 100f, 120f, 120f)),
        )
        assertEquals("p2", CanvasHitTester.hitPin(pins, Offset(110f, 110f))?.pinId)
        assertNull(CanvasHitTester.hitPin(pins, Offset(50f, 50f)))
    }

    @Test
    fun hitPinChoosesNearestWhenTouchAreasOverlap() {
        val pins = listOf(
            HitPin("p1", "a", false, false, Rect(0f, 0f, 32f, 32f)),
            HitPin("p2", "a", false, false, Rect(16f, 16f, 48f, 48f)),
        )
        assertEquals("p1", CanvasHitTester.hitPin(pins, Offset(18f, 18f))?.pinId)
        assertEquals("p2", CanvasHitTester.hitPin(pins, Offset(30f, 30f))?.pinId)
    }

    @Test
    fun marqueeSelectsIntersectingCards() {
        val selected = CanvasHitTester.marqueeSelect(cards, Rect(40f, 40f, 60f, 60f))
        assertEquals(setOf("a", "b"), selected.toSet())
    }
}
