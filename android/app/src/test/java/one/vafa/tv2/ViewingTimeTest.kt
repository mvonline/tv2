package one.vafa.tv2

import org.junit.Assert.*
import org.junit.Test

class ViewingTimeTest {
    @Test fun excludesZappingAndBufferingAndCreditsOnlyOnce() {
        val totals = mutableMapOf<String, Long>()
        val clock = ViewingTime { id, ms -> totals[id] = totals.getOrDefault(id, 0L) + ms }
        clock.update("quick", true, 0)
        clock.update("main", true, 14_000)
        clock.update("main", false, 24_000)
        clock.update("main", true, 84_000)
        assertTrue(totals.isEmpty())
        clock.update("main", true, 89_000)
        assertEquals(15_000L, totals["main"])
        clock.update(null, false, 94_000)
        assertEquals(mapOf("main" to 20_000L), totals)
    }

    @Test fun ranksWithoutRenumberingOrReorderingHistory() {
        val rows = (1..5).map { Channel("id$it", "TV", "", "sport", null, "url", "hls", false, it) }
        val times = mapOf("id4" to 20_000L, "id3" to 20_000L, "id5" to 60_000L)
        for (key in listOf("All", "sport", "Favorites")) {
            val section = Section(key, key, rows)
            assertEquals(listOf(5, 3, 4, 1, 2), section.rankedByViewingTime(times).rows.map { it.number })
            assertSame(section, section.rankedByViewingTime(emptyMap()))
        }
        val recent = Section("Recent", "Last viewed", rows)
        assertSame(recent, recent.rankedByViewingTime(times))
    }
}
