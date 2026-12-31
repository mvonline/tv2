package one.vafa.tv2

import org.json.JSONArray
import org.json.JSONObject

data class VodLink(
    val url: String,
    val type: String,
    val source: String
) {
    val isDirectStream: Boolean
        get() = type.lowercase() in setOf("mp4", "hls", "mkv") ||
            url.lowercase().let { ".mp4" in it || ".m3u8" in it || ".mkv" in it }
}

private val deadLegacyHosts = listOf(
    "soltaan.com", "mediascatter.com", "cdn.farsiland.com",
    "stackpathstorage.com", "filebase.com", "cdn.farsiii.fun", "dl.logoworld.me"
)

private fun VodLink.priority(): Int {
    val low = url.lowercase()
    return when {
        deadLegacyHosts.any { it in low } -> 100
        low.startsWith("http://") -> 90
        "stream.farsicdn.co" in low -> 1
        "oraclecloud.com" in low -> 2
        isDirectStream -> 5
        else -> 20
    }
}

data class VodMovie(
    val title: String,
    val slug: String,
    val url: String,
    val poster: String?,
    val genres: List<String>,
    val description: String?,
    val movieLink: String?,
    val links: List<VodLink>
) {
    val tokens = normalized("$title $slug ${genres.joinToString(" ")}")

    fun primaryDirectLink(): VodLink? =
        links.filter { it.isDirectStream }.minByOrNull { it.priority() }
            ?: movieLink?.takeIf { it.isNotBlank() }?.let {
                val t = if (".m3u8" in it.lowercase()) "hls" else if (".mp4" in it.lowercase()) "mp4" else "embed"
                VodLink(it, t, "primary").takeIf { l -> l.isDirectStream }
            }

    fun fallbackUrl(): String? = links.firstOrNull()?.url ?: movieLink

    fun toPlayableChannel(): Channel? {
        val direct = primaryDirectLink() ?: return null
        val kind = if (direct.type == "hls" || ".m3u8" in direct.url.lowercase()) "hls" else "mp4"
        return Channel(
            id = "vod:movie:$slug",
            name = title,
            slug = slug,
            category = "vod-movie",
            logo = poster,
            url = direct.url,
            kind = kind,
            radio = false
        )
    }
}

data class VodEpisode(
    val season: String,
    val episodeNumber: String?,
    val title: String,
    val url: String,
    val poster: String?,
    val movieLink: String?,
    val links: List<VodLink>
) {
    fun primaryDirectLink(): VodLink? =
        links.filter { it.isDirectStream }.minByOrNull { it.priority() }
            ?: movieLink?.takeIf { it.isNotBlank() }?.let {
                val t = if (".m3u8" in it.lowercase()) "hls" else if (".mp4" in it.lowercase()) "mp4" else "embed"
                VodLink(it, t, "primary").takeIf { l -> l.isDirectStream }
            }

    fun fallbackUrl(): String? = links.firstOrNull()?.url ?: movieLink

    fun toPlayableChannel(series: VodSeries): Channel? {
        val direct = primaryDirectLink() ?: return null
        val kind = if (direct.type == "hls" || ".m3u8" in direct.url.lowercase()) "hls" else "mp4"
        return Channel(
            id = "vod:ep:$url",
            name = "${series.title} — $title",
            slug = series.slug,
            category = "vod-series",
            logo = poster ?: series.poster,
            url = direct.url,
            kind = kind,
            radio = false
        )
    }
}

data class VodSeries(
    val title: String,
    val slug: String,
    val url: String,
    val poster: String?,
    val genres: List<String>,
    val description: String?,
    val episodes: List<VodEpisode>
) {
    val tokens = normalized("$title $slug ${genres.joinToString(" ")}")
}

data class VodCatalog(
    val movies: List<VodMovie> = emptyList(),
    val series: List<VodSeries> = emptyList()
) {
    val totalCount: Int get() = movies.size + series.size
    val isEmpty: Boolean get() = movies.isEmpty() && series.isEmpty()
}

private fun JSONObject.vodText(key: String): String = if (isNull(key)) "" else optString(key).trim()

private fun parseLinks(arr: JSONArray?): List<VodLink> {
    if (arr == null) return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val u = obj.vodText("url")
            if (u.isNotEmpty()) {
                add(VodLink(u, obj.vodText("type").ifBlank { "embed" }, obj.vodText("source")))
            }
        }
    }
}

private fun parseStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) add(s)
        }
    }
}

fun parseVodCatalog(body: String): VodCatalog {
    val root = JSONObject(body)
    val moviesArr = root.optJSONArray("movies")
    val seriesArr = root.optJSONArray("series")

    val movies = buildList {
        if (moviesArr != null) {
            for (i in 0 until moviesArr.length()) {
                val obj = moviesArr.optJSONObject(i) ?: continue
                val title = obj.vodText("title")
                val url = obj.vodText("url")
                if (title.isEmpty() || url.isEmpty()) continue
                add(
                    VodMovie(
                        title = title,
                        slug = obj.vodText("slug").ifBlank { url },
                        url = url,
                        poster = obj.vodText("poster").ifBlank { null },
                        genres = parseStringList(obj.optJSONArray("genres")),
                        description = obj.vodText("description").ifBlank { null },
                        movieLink = obj.vodText("movie_link").ifBlank { null },
                        links = parseLinks(obj.optJSONArray("links"))
                    )
                )
            }
        }
    }

    val series = buildList {
        if (seriesArr != null) {
            for (i in 0 until seriesArr.length()) {
                val obj = seriesArr.optJSONObject(i) ?: continue
                val title = obj.vodText("title")
                val url = obj.vodText("url")
                if (title.isEmpty() || url.isEmpty()) continue
                val epArr = obj.optJSONArray("episodes")
                val episodes = buildList {
                    if (epArr != null) {
                        for (j in 0 until epArr.length()) {
                            val ep = epArr.optJSONObject(j) ?: continue
                            val epUrl = ep.vodText("url")
                            if (epUrl.isEmpty()) continue
                            add(
                                VodEpisode(
                                    season = ep.vodText("season").ifBlank { "Season 1" },
                                    episodeNumber = ep.vodText("episode_number").ifBlank { null },
                                    title = ep.vodText("title").ifBlank { epUrl },
                                    url = epUrl,
                                    poster = ep.vodText("poster").ifBlank { null },
                                    movieLink = ep.vodText("movie_link").ifBlank { null },
                                    links = parseLinks(ep.optJSONArray("links"))
                                )
                            )
                        }
                    }
                }
                add(
                    VodSeries(
                        title = title,
                        slug = obj.vodText("slug").ifBlank { url },
                        url = url,
                        poster = obj.vodText("poster").ifBlank { null },
                        genres = parseStringList(obj.optJSONArray("genres")),
                        description = obj.vodText("description").ifBlank { null },
                        episodes = episodes
                    )
                )
            }
        }
    }

    return VodCatalog(movies = movies, series = series)
}
