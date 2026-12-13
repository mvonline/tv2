package one.vafa.tv2

import org.junit.Assert.*
import org.junit.Test

class NavigationTest {
    private val a = Channel("a", "A", "a", "national", null, "https://example.org/a", "hls", false)
    private val b = a.copy(id = "b")
    private val c = a.copy(id = "c")
    private val radio = a.copy(id = "radio", radio = true)
    private val sport = Section("sport", "Sport", listOf(c, radio, a.copy(id = "web", kind = "iframe"), a, b))

    @Test fun followsCategoryOrderAndWraps() {
        assertEquals(a, sport.neighbor(c, 1, null))
        assertEquals(c, sport.neighbor(a, -1, null))
        assertEquals(c, sport.neighbor(b, 1, null))
        assertEquals(b, sport.neighbor(c, -1, null))
    }

    @Test fun skipsSecondScreenAndDoesNotRestartOnlyChannel() {
        assertEquals(b, sport.neighbor(c, 1, a))
        assertNull(sport.neighbor(radio, 1, null))
        assertNull(Section("Favorites", "Favorites", listOf(a)).neighbor(a, -1, null))
    }

    @Test fun historyStaysInCategoryAndExcludesActiveScreens() {
        val history = listOf("outside", "web", "b", "radio", "a", "c")
        assertEquals(b, sport.lastViewed(history))
        assertEquals(c, sport.lastViewed(history, b, a))
        assertNull(sport.lastViewed(listOf("outside")))
    }
}
