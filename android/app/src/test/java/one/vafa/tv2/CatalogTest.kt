package one.vafa.tv2

import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    private val catalog = """{"channels":[
        {"slug":"radio","name":"Radio","stream_type":"mp3","stream_url":"https://radio.example/live"},
        {"slug":"alpha","name":"Alpha","logo":"logo/a.svg","stream_type":"hls",
         "stream_url":"https://cdn.example/channel.m3u8?a=1&b=2","requires_proxy":true},
        {"slug":"web","name":"Web","stream_type":"iframe","stream_url":"https://example.org"},
        {"slug":"beta","name":"Beta","stream_type":"hls","stream_url":"/live/b.m3u8"}
    ]}"""

    @Test fun cachedGlwizSessionsUseRenewableIribMasters() {
        for ((slug, path) in listOf("irib3-live" to "tv33", "irib-varzesh-live-tv" to "irib-varzesh")) {
            val page = "https://www.aparatchii.com/irib-live-tv/$slug"
            val stale = """{"channels":[{"page_url":"$page","slug":"$slug","stream_type":"iframe",
                "stream_url":"https://example.glwiz.com/live.m3u8?session=expired"}]}"""
            val channel = parseChannels(DEFAULT_SERVER, stale).single()
            assertEquals(page, channel.id)
            assertEquals("hls", channel.kind)
            assertEquals("https://gg.hls2.xyz/live2/$path/playlist.m3u8", channel.url)
            assertTrue(channel.playable)
        }
    }

    @Test fun productionRouting() {
        assertEquals("https://tv2.vafa.one", DEFAULT_SERVER)
        val rows = parseChannels(DEFAULT_SERVER, catalog)
        assertEquals(1, rows.first().number)
        assertEquals("https://cdn.example/channel.m3u8?a=1&b=2", rows.first().url)
        assertTrue(rows.first().logo!!.endsWith("/logo/a.svg"))
        assertTrue(rows[2].radio)
        assertFalse(rows.last().playable)
    }

    @Test fun localServerKeepsPortAndPath() {
        val root = serverUrl("  http://10.0.2.2:8080/tv/ ")
        assertEquals("http://10.0.2.2:8080/tv", root)
        val rows = parseChannels(root, catalog)
        assertEquals("$root/logo/a.svg", rows.first().logo)
        assertEquals("https://cdn.example/channel.m3u8?a=1&b=2", rows.first().url)
        assertEquals("$root/live/b.m3u8", rows[1].url)
        assertEquals("https://radio.example/live", rows[2].url)
    }

    @Test fun invalidSettingsAndCatalogs() {
        for (bad in listOf("", "file:///etc", "https://u@host", "http://host:99999", "https://x?q=1", "http://x/#test")) {
            assertThrows(IllegalArgumentException::class.java) { serverUrl(bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { parseChannels(DEFAULT_SERVER, """{"channels":[]}""") }
    }

    @Test fun persianSearch() {
        assertEquals("شبکه3", normalized("شبكه ۳"))
        assertEquals("svt2", normalized("SVT-2"))
    }
}
