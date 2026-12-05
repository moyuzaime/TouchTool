package top.bogey.touch_tool.ui.blueprint.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.bogey.touch_tool.bean.pin.Pin
import top.bogey.touch_tool.bean.pin.pin_objects.pin_string.PinString
import top.bogey.touch_tool.ui.blueprint.compose.util.ClipboardLinks
import top.bogey.touch_tool.ui.blueprint.compose.util.PinRef

class ClipboardLinksTest {

    private fun pin() = Pin(PinString())

    @Test
    fun collectsOnlyInternalLinksOnce() {
        val a = pin()
        val b = pin()
        val outside = pin()
        a.getLinks()[b.id] = b.id
        b.getLinks()[a.id] = a.id
        a.getLinks()[outside.id] = outside.id

        val links = ClipboardLinks.collect(listOf(listOf(a), listOf(b)))
        assertEquals(1, links.size)
        val refs = setOf(links[0].first, links[0].second)
        assertEquals(setOf(PinRef(0, 0), PinRef(1, 0)), refs)
    }

    @Test
    fun ignoresLinksLeavingSelection() {
        val a = pin()
        val outside = pin()
        a.getLinks()[outside.id] = outside.id
        assertTrue(ClipboardLinks.collect(listOf(listOf(a))).isEmpty())
    }

    @Test
    fun mapsPinIndicesWithinAction() {
        val first = pin()
        val second = pin()
        first.getLinks()[second.id] = second.id
        second.getLinks()[first.id] = first.id
        val links = ClipboardLinks.collect(listOf(listOf(first, second)))
        assertEquals(1, links.size)
        assertEquals(setOf(PinRef(0, 0), PinRef(0, 1)), setOf(links[0].first, links[0].second))
    }
}
