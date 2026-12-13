package one.vafa.tv2

import org.json.JSONObject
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

fun parseChannels(server: String, body: String): List<Channel> {
    val rows = JSONObject(body).getJSONArray("channels")
    val production = server == DEFAULT_SERVER
    val assets = if (production) "https://raw.githubusercontent.com/mvonline/tv2/refs/heads/main" else server
    val channels = buildList {
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val id = row.text("page_url").ifBlank { row.text("slug") }
            if (id.isEmpty()) continue
            val name = row.text("name").ifBlank { row.text("slug") }
            val kind = row.text("stream_type")
            val radio = row.text("media_type") == "radio" || kind == "mp3"
            val logo = row.text("logo").takeIf { it.isNotBlank() }?.let {
                if (it.startsWith("https://") || it.startsWith("http://")) it else "$assets/${it.trimStart('/')}"
            }
            val url = row.text("stream_url").takeIf { it.isNotEmpty() }?.let {
                // requires_proxy only describes the web player. Native streams use the provider URL.
                if (it.startsWith("https://") || it.startsWith("http://")) it else "$server/${it.trimStart('/')}"
            }
            val topic = if (radio) "radio" else row.text("ai_category").ifBlank {
                when {
                    "sport" in row.text("category_path") -> "sport"
                    "film" in row.text("category_path") -> "movie"
                    else -> "other"
                }
            }
            add(Channel(id, name, row.text("slug"), topic, logo, url, kind, radio))
        }
    }.distinctBy { it.id }
    require(channels.any { it.playable }) { "No playable channels found." }
    val (extra, regular) = channels.partition { it.id.startsWith("https://iptv-org.github.io/iptv/") }
    val order = Collator.getInstance().apply { strength = Collator.PRIMARY }
    return (regular.sortedWith { a,b -> order.compare(a.name, b.name) } + extra)
        .mapIndexed { i, c -> c.copy(number = i + 1) }
}
