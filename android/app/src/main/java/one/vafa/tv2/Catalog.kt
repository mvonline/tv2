package one.vafa.tv2

import org.json.JSONObject
import org.json.JSONArray
import java.net.URI
import java.text.Collator

const val DEFAULT_SERVER = "https://tv2.vafa.one"

fun serverUrl(raw: String): String {
    val value = raw.trim().trimEnd('/')
    val uri = runCatching { URI(value) }.getOrNull()
    require(uri != null && uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank() &&
        uri.userInfo == null && uri.query == null && uri.fragment == null &&
        (uri.port == -1 || uri.port in 1..65535) && !uri.rawAuthority.endsWith(":")) {
        "Enter an HTTP or HTTPS address, including the port if needed."
    }
    return value
}

data class Channel(
    val id: String, val name: String, val slug: String, val category: String,
    val logo: String?, val url: String?, val kind: String, val radio: Boolean, val number: Int = 0
) {
    val playable get() = url != null && kind != "iframe"
    val tokens = normalized("$name $slug")
}

fun normalized(text: String) = text.lowercase().mapNotNull { c ->
    when {
        c.isWhitespace() || c == '-' || c == '_' || c == '\u200c' -> null
        c == 'ي' -> 'ی'
        c == 'ك' -> 'ک'
        else -> c.digitToIntOrNull()?.digitToChar() ?: c
    }
}.joinToString("")

private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key).trim()

// Older cached catalogs may still contain temporary GLWiZ URLs. Unsigned
// masters let NativeStreams request a fresh session whenever playback starts.
private val pinnedHls = mapOf(
    "https://www.aparatchii.com/irib-live-tv/irib3-live" to "https://gg.hls2.xyz/live2/tv33/playlist.m3u8",
    "https://www.aparatchii.com/irib-live-tv/irib-varzesh-live-tv" to "https://gg.hls2.xyz/live2/irib-varzesh/playlist.m3u8"
)

fun parseChannels(server: String, body: String, rules: JSONObject = JSONObject(), overrides: JSONObject? = null,
                  localLogo: (String) -> String? = { it }): List<Channel> {
    val rows = JSONObject(body).getJSONArray("channels")
    val production = server == DEFAULT_SERVER
    val assets = if (production) "https://raw.githubusercontent.com/mvonline/tv2/refs/heads/main" else server
    val channels = buildList {
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val id = row.text("page_url").ifBlank { row.text("slug") }
            if (id.isEmpty()) continue
            val name = row.text("name").ifBlank { row.text("slug") }
            val master = pinnedHls[id.trimEnd('/')]
            val kind = if (master != null) "hls" else row.text("stream_type")
            val radio = row.text("media_type") == "radio" || kind == "mp3"
            val logo = row.text("logo").takeIf { it.isNotBlank() }?.let {
                if (it.startsWith("https://") || it.startsWith("http://")) it else "$assets/${it.trimStart('/')}"
            }
            val url = master ?: row.text("stream_url").takeIf { it.isNotEmpty() }?.let {
                // requires_proxy only describes the web player. Native streams use the provider URL.
                if (it.startsWith("https://") || it.startsWith("http://")) it else "$server/${it.trimStart('/')}"
            }
            val slug = row.text("slug")
            val topic = (overrides?.text(slug).orEmpty().ifBlank { sourceTopic(row, rules) }).lowercase()
            add(Channel(id, name, slug, topic, logo?.let(localLogo), url, kind, radio))
        }
    }.distinctBy { it.id }
    require(channels.any { it.playable }) { "No playable channels found." }
    val (extra, regular) = channels.partition { it.id.startsWith("https://iptv-org.github.io/iptv/") }
    val order = Collator.getInstance().apply { strength = Collator.PRIMARY }
    return (regular.sortedWith { a,b -> order.compare(a.name, b.name) } + extra)
        .mapIndexed { i, c -> c.copy(number = i + 1) }
}

private fun sourceTopic(row: JSONObject, rules: JSONObject): String {
    val slug = row.text("slug").lowercase()
    val path = row.text("category_path").trim('/').lowercase()
    if (row.text("media_type") == "radio" || "radio" in path ||
        row.text("stream_type") in listOf("audio", "aac", "mp3")) return "radio"
    rules.optJSONObject("stations")?.text(slug)?.takeIf { it.isNotBlank() }?.let { return it }
    if (path == "irib-ostani-live-tv") return "regional"
    if (path == "irib-live-tv") return if (slug.startsWith("ifilm")) "movie" else "national"
    if ("radio" in slug) return "radio"
    val label = row.text("ai_category").lowercase()
    if (label.isNotEmpty() && label != "other") return label
    if (listOf("sport", "varzesh", "varzish", "football").any { it in slug }) return "sport"
    if (listOf("documentary", "national-geographic", "gem-nature").any { it in slug }) return "documentary"
    if (listOf("movie", "cinema", "ifilm").any { it in slug }) return "movie"
    val topics = rules.optJSONObject("topics")
    for (token in path.split('-')) topics?.text(token)?.takeIf { it.isNotBlank() }?.let { return it }
    return "other"
}

data class Section(val key: String, val label: String, val rows: List<Channel>)
data class Catalog(val channels: List<Channel>, val sections: List<Section>) {
    val byId = channels.associateBy { it.id }
}

private val categoryOrder = listOf("sport", "movie", "news", "music", "kids", "documentary",
    "religious", "entertainment", "education", "series", "lifestyle", "international",
    "radio", "national", "regional", "other")

fun catalog(server: String, data: String, rules: JSONObject, categories: JSONArray, config: JSONObject,
            native: JSONArray = JSONArray(),
            localLogo: (String) -> String? = { it }): Catalog {
    val overrides = config.optJSONObject("category_overrides")
    val primary = parseChannels(server, data, rules, overrides, localLogo)
    // Keep server numbers stable and prefer the server when it adds the same feed.
    val channels = if (native.length() == 0) primary else {
        val extra = parseChannels(server, JSONObject().put("channels", native).toString(), rules, overrides, localLogo)
        val slugs = primary.mapTo(hashSetOf()) { it.slug }
        val streams = primary.mapTo(hashSetOf()) { it.url }
        primary + extra.filter { it.slug !in slugs && it.url !in streams }
            .mapIndexed { index, c -> c.copy(number = primary.size + index + 1) }
    }
    val db = (0 until categories.length()).mapNotNull { categories.optJSONObject(it) }
        .filter { it.text("slug").isNotEmpty() && it.text("label").isNotEmpty() }
        .associateBy { it.text("slug").lowercase() }
    val disabled = db.filterValues { !it.optBoolean("active", true) }.keys
    val order = if (db.isEmpty()) categoryOrder else (db.keys - disabled).sortedWith(
        compareBy<String> { db[it]?.optInt("sort_order") }.thenBy { it })
    val groups = mutableMapOf<String, MutableList<Channel>>()
    for (c in channels) {
        val key = if (c.category in disabled) "other" else c.category
        groups.getOrPut(key) { mutableListOf() }.add(c)
        if (c.slug == "irib3-live" && c.category == "national" && "sport" !in disabled)
            groups.getOrPut("sport") { mutableListOf() }.add(c)
    }
    val names = Collator.getInstance().apply { strength = Collator.PRIMARY }
    val sections = (order + (groups.keys - order.toSet()).sorted()).mapNotNull { key ->
        val rows = groups[key] ?: return@mapNotNull null
        val custom = config.optJSONObject("channel_order")?.optJSONArray(key)
        val rank = (0 until (custom?.length() ?: 0)).associateBy { custom!!.optString(it) }
        rows.sortWith { a, b ->
            val priority = (rank[a.slug] ?: Int.MAX_VALUE).compareTo(rank[b.slug] ?: Int.MAX_VALUE)
            if (priority != 0) priority else names.compare(a.name, b.name)
        }
        val label = db[key]?.text("label") ?: when (key) {
            "movie" -> "Movies"
            "series" -> "Series & drama"
            else -> key.split('-').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
        }
        Section(key, label, rows)
    }
    return Catalog(channels, sections)
}

const val SYNC_INTERVAL = 30 * 60 * 1000L
fun remainingFreshness(saved: Long, now: Long): Long {
    val age = now - saved
    return if (saved > 0 && age in 0 until SYNC_INTERVAL) SYNC_INTERVAL - age else 0
}

fun localSearch(rows: List<Channel>, query: String): List<Channel> {
    val term = normalized(query)
    if (term.isEmpty()) return rows
    val number = term.toIntOrNull()
    return rows.filter { if (number == null) term in it.tokens else it.number == number }
}

// Capture the browsing order before playback changes the recent list.
fun Section.neighbor(current: Channel, delta: Int, second: Channel?): Channel? {
    val index = rows.indexOfFirst { it.id == current.id }
    if (index < 0) return null
    for (offset in 1 until rows.size) {
        val candidate = rows[Math.floorMod(index + delta * offset, rows.size)]
        if (candidate.playable && candidate.radio == current.radio && candidate.id != second?.id)
            return candidate
    }
    return null
}

fun Section.lastViewed(history: List<String>, current: Channel? = null, second: Channel? = null): Channel? {
    val channels = rows.associateBy { it.id }
    return history.firstNotNullOfOrNull { id ->
        channels[id]?.takeIf {
            it.playable && it.id != current?.id && it.id != second?.id &&
                (current == null || it.radio == current.radio)
        }
    }
}
