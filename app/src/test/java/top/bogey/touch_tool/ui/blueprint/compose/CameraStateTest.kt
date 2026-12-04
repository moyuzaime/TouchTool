package top.bogey.touch_tool.ui.blueprint.compose

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.bogey.touch_tool.ui.blueprint.compose.canvas.CameraState

class CameraStateTest {

    @Test
    fun screenContentRoundTrip() {
        val camera = CameraState(Offset(120f, -40f), 1.75f)
        val content = Offset(321f, 654f)
        val screen = camera.contentToScreen(content)
        val back = camera.screenToContent(screen)
        assertEquals(content.x, back.x, 0.001f)
        assertEquals(content.y, back.y, 0.001f)
    }

    @Test
    fun zoomAtKeepsAnchorContentStill() {
        val camera = CameraState(Offset(10f, 20f), 1f)
        val focus = Offset(200f, 300f)
        val before = camera.screenToContent(focus)
        val zoomed = camera.zoomAt(focus, 1.5f)
        val after = zoomed.screenToContent(focus)
        assertEquals(before.x, after.x, 0.01f)
        assertEquals(before.y, after.y, 0.01f)
        assertEquals(1.5f, zoomed.scale, 0.0001f)
    }

    @Test
    fun zoomClampsToBlueprintCameraRange() {
        val camera = CameraState()
        val zoomedIn = camera.zoomAt(Offset.Zero, 10f)
        assertEquals(2f, zoomedIn.scale, 0.0001f)
        val zoomedOut = zoomedIn.zoomAt(Offset.Zero, 0.01f)
        assertEquals(0.2f, zoomedOut.scale, 0.0001f)
    }

    @Test
    fun panMovesViewportInContentSpace() {
        val camera = CameraState(Offset(100f, 50f), 2f)
        val panned = camera.panBy(Offset(-100f, -50f))
        assertEquals(Offset.Zero, panned.offset)
        assertTrue(panned.screenToContent(Offset.Zero) == Offset.Zero)
    }
}
