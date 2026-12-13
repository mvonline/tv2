package one.vafa.tv2

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit

class TVApp : Application(), ImageLoaderFactory {
    override fun newImageLoader() = ImageLoader.Builder(this)
        .components { add(SvgDecoder.Factory()) }.build()
}

class Library(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("library", 0)
    private val cache = File(app.cacheDir, "catalog.json")
    private val http = OkHttpClient.Builder().callTimeout(18, TimeUnit.SECONDS).build()
    var server by mutableStateOf(prefs.getString("server", null) ?: DEFAULT_SERVER)
        private set
    var channels by mutableStateOf(emptyList<Channel>())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var favorites by mutableStateOf(prefs.getStringSet("favorites", emptySet()).orEmpty().toSet())
        private set
    var recent by mutableStateOf(JSONArray(prefs.getString("recent", "[]")).let { a ->
        List(a.length()) { a.getString(it) }
    })
        private set

    init { load(server) }

    fun toggle(c: Channel) {
        favorites = if (c.id in favorites) favorites - c.id else favorites + c.id
        prefs.edit().putStringSet("favorites", favorites).apply()
    }

    fun watched(c: Channel) {
        recent = (listOf(c.id) + (recent - c.id)).take(24)
        prefs.edit().putString("recent", JSONArray(recent).toString()).apply()
    }

    fun load(address: String, onSaved: () -> Unit = {}) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val base = serverUrl(address)
                if (channels.isEmpty() && base == server) {
                    channels = withContext(Dispatchers.IO) {
                        runCatching {
                            cache.bufferedReader().use {
                                require(it.readLine() == base)
                                parseChannels(base, it.readText())
                            }
                        }.getOrDefault(emptyList())
                    }
                }
                val fresh = withContext(Dispatchers.IO) {
                    val request = Request.Builder().url("$base/data/channels.json").build()
                    val data = http.newCall(request).execute().use {
                        check(it.isSuccessful) { "Server returned HTTP ${it.code}" }
                        it.body!!.string()
                    }
                    val result = parseChannels(base, data)
                    runCatching {
                        val temp = File(cache.parent, "catalog.tmp")
                        temp.writeText("$base\n$data")
                        temp.renameTo(cache)
                    }
                    result
                }
                channels = fresh
                server = base
                prefs.edit().putString("server", base).apply()
                onSaved()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = when (e) {
                    is IllegalArgumentException, is IllegalStateException -> e.message
                    is org.json.JSONException -> "Invalid catalog at /data/channels.json"
                    else -> "Can't reach server. Check your address and connection."
                }
            } finally { busy = false }
        }
    }
}
