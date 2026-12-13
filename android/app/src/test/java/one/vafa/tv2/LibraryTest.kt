package one.vafa.tv2

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LibraryTest {
    private val rules = JSONObject(File("../../backend/topic_rules.json").readText())
    private val body = """{"channels":[
        {"slug":"irib3-live","name":"Three","category_path":"/irib-live-tv","ai_category":"news","stream_url":"https://example.org/a"},
        {"slug":"irib-varzesh-live-tv","name":"Varzesh","category_path":"/irib-live-tv"},
        {"slug":"ifilm-hd","name":"iFilm","category_path":"/irib-live-tv"},
        {"slug":"tehran","name":"Tehran","category_path":"/irib-ostani-live-tv"},
        {"slug":"old","name":"Cafe","category_path":"/farsi-film-tv","ai_category":"other"}
    ]}"""

    @Test fun categoriesMatchWeb() {
        val result = catalog(DEFAULT_SERVER, body, rules, JSONArray(), JSONObject())
        assertEquals(listOf("sport","movie","national","regional"), result.sections.map { it.key })
        val groups = result.sections.associateBy { it.key }
        assertSame(groups.getValue("national").rows.single(), groups.getValue("sport").rows.first())
        assertEquals(2, groups.getValue("movie").rows.size)
    }

    @Test fun adminSettings() {
        val db = JSONArray("""[{"slug":"movie","label":"Cinema","active":true,"sort_order":1},
            {"slug":"sport","label":"Sport","active":false,"sort_order":2}]""")
        val overrides = JSONObject("""{"category_overrides":{"tehran":"news"},
            "channel_order":{"movie":["ifilm-hd"]}}""")
        val result = catalog(DEFAULT_SERVER, body, rules, db, overrides)
        assertEquals("Cinema", result.sections.first().label)
        assertEquals("ifilm-hd", result.sections.first().rows.first().slug)
        assertFalse(result.sections.any { it.key == "sport" })
        assertEquals("tehran", result.sections.single { it.key == "news" }.rows.single().slug)
        assertEquals("irib-varzesh-live-tv", result.sections.single { it.key == "other" }.rows.single().slug)
    }

    @Test fun freshnessBoundary() {
        assertEquals(1L, remainingFreshness(1L, 1_800_000L))
        assertEquals(0L, remainingFreshness(1L, 1_800_001L))
        assertEquals(0L, remainingFreshness(0L, 1L))
        assertEquals(0L, remainingFreshness(100L, 1L))
    }

    @Test fun searchUsesLocalNumbersAndNames() {
        val rows = parseChannels(DEFAULT_SERVER, body, rules)
        assertEquals("old", localSearch(rows, "۱").single().slug)
        assertEquals("irib3-live", localSearch(rows, "IRIB 3").single().slug)
        assertSame(rows, localSearch(rows, ""))
    }

    @Test fun bundledChannelsStayLocalAndDoNotRenumberServerRows() {
        val native = JSONArray(File("src/main/assets/native_channels.json").readText())
        val seed = File("../../backend/data/channels.json").readText()
        val primary = parseChannels(DEFAULT_SERVER, seed, rules)
        val result = catalog(DEFAULT_SERVER, seed, rules, JSONArray(), JSONObject(), native) { null }
        assertEquals(primary.map { it.id }, result.channels.take(primary.size).map { it.id })
        assertTrue(result.channels.all { it.logo == null })
        assertTrue(result.channels.any { it.slug == "dazn-darts" })
        assertEquals(result.channels.size, result.byId.size)
        val repeated = JSONObject(seed).apply { getJSONArray("channels").put(native.getJSONObject(0)) }
        val again = catalog(DEFAULT_SERVER, repeated.toString(), rules, JSONArray(), JSONObject(), native)
        assertEquals(1, again.channels.count { it.slug == native.getJSONObject(0).getString("slug") })
    }
}
