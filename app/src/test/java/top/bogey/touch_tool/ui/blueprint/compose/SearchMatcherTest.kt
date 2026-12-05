package top.bogey.touch_tool.ui.blueprint.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.bogey.touch_tool.ui.blueprint.compose.util.SearchMatcher

class SearchMatcherTest {

    @Test
    fun literalIsCaseInsensitiveByDefault() {
        assertEquals(0..2, SearchMatcher.find("Delay", "del", false, false))
        assertNull(SearchMatcher.find("Delay", "del", true, false))
    }

    @Test
    fun regexMatchesAndHighlightsFirstRange() {
        assertEquals(3..5, SearchMatcher.find("时长 300ms", "\\d{3}", false, true))
        assertFalse(SearchMatcher.matches("时长 abc", "\\d{3}", false, true))
    }

    @Test
    fun regexRespectsCaseSensitivity() {
        assertNull(SearchMatcher.find("Delay", "delay", true, true))
        assertEquals(0..4, SearchMatcher.find("Delay", "delay", false, true))
    }

    @Test
    fun invalidRegexDoesNotMatch() {
        assertNull(SearchMatcher.find("anything", "[", false, true))
        assertFalse(SearchMatcher.matches("anything", "[", false, true))
    }

    @Test
    fun emptyQueryNeverMatches() {
        assertNull(SearchMatcher.find("abc", "", false, false))
        assertFalse(SearchMatcher.matches("abc", "", false, true))
    }

    @Test
    fun noResultReturnsNull() {
        assertTrue(SearchMatcher.find("abc", "z", false, false) == null)
    }
}
