package one.vafa.tv2

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val PROVIDER = "https://www.aparatchii.com"
private const val CDN = "gg.hls2.xyz"
private val http by lazy {
    OkHttpClient.Builder().followRedirects(false).callTimeout(12, TimeUnit.SECONDS).build()
}

// The fragment carries the catalog page locally to the loader thread. It never goes to the CDN.
fun Channel.playbackUri(): Uri {
    val source = Uri.parse(requireNotNull(url))
    return if (source.scheme == "https" && source.encodedAuthority == CDN &&
        source.lastPathSegment == "playlist.m3u8" && source.query == null && id.startsWith("$PROVIDER/"))
        source.buildUpon().fragment(id).build() else source
}

private fun resolvePlayback(source: Uri, page: String): Uri {
    val original = source.buildUpon().fragment(null).build()
    val request = Request.Builder().url("$PROVIDER/token.php")
        .header("Origin", PROVIDER).header("Referer", page)
        .post(FormBody.Builder().add("video_url", original.toString()).build()).build()
    val body = http.newCall(request).execute().use {
        if (!it.isSuccessful) throw IOException("Playback request failed (HTTP ${it.code})")
        it.body?.string()?.trim().orEmpty()
    }
    val raw = if (body.startsWith("{")) {
        val data = runCatching { JSONObject(body) }.getOrNull() ?: throw IOException("Invalid playback response")
        data.optString("url").ifEmpty { data.optString("signed_url") }
    } else body.trim('"')
    val signed = raw.toHttpUrlOrNull() ?: throw IOException("Missing playback URL")
    val uri = Uri.parse(signed.toString())
    if (uri.scheme != "https" || uri.encodedAuthority != CDN || uri.path != original.path)
        throw IOException("Unexpected playback URL")
    return uri
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun resolve(spec: DataSpec): DataSpec {
    val uri = spec.uri
    val page = uri.fragment.orEmpty()
    val resolved = if (uri.scheme == "https" && uri.encodedAuthority == CDN &&
        uri.lastPathSegment == "playlist.m3u8" && page.startsWith("$PROVIDER/")) {
        spec.withUri(resolvePlayback(uri, page))
    } else spec
    val host = resolved.uri.host.orEmpty()
    val origin = when {
        host.endsWith(".hls2.xyz") || host.endsWith(".presstv.ir") -> PROVIDER
        host == "telewebion.ir" || host.endsWith(".telewebion.ir") -> "https://www.telewebion.com"
        else -> return resolved
    }
    return resolved.withAdditionalHeaders(mapOf("Origin" to origin, "Referer" to "$origin/"))
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun nativePlayer(context: Context): ExoPlayer {
    val upstream = DefaultHttpDataSource.Factory().setUserAgent("TV2/1.0 (Android)")
    val direct = ResolvingDataSource.Factory(upstream, ::resolve)
    return ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(direct)).build()
}
