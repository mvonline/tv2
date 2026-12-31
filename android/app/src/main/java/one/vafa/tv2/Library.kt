package one.vafa.tv2

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.io.File
import java.util.concurrent.TimeUnit

class TVApp : Application(), ImageLoaderFactory {
    val viewingTime = ViewingTime { id, elapsed ->
        val server = getSharedPreferences("library", 0).getString("server", DEFAULT_SERVER) ?: DEFAULT_SERVER
        val totals = viewingPrefs(server)
        totals.edit().putLong(id, totals.getLong(id, 0L) + elapsed).apply()
    }

    fun viewingPrefs(server: String) = getSharedPreferences("viewing-" + Uri.encode(server), 0)

    override fun newImageLoader() = ImageLoader.Builder(this)
        .components { add(SvgDecoder.Factory()) }.build()
}

class Library(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("library", 0)
    private val rules by lazy {
        JSONObject(app.assets.open("topic_rules.json").bufferedReader().use { it.readText() })
    }
    private val nativeChannels by lazy {
        JSONArray(app.assets.open("native_channels.json").bufferedReader().use { it.readText() })
    }
    private val bundledLogos by lazy { app.assets.list("logo").orEmpty().toSet() }
    private var logoJob: Job? = null

    private fun cache(base: String): File {
        val key = MessageDigest.getInstance("SHA-256").digest(base.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(getApplication<Application>().filesDir, "catalog-$key.json")
    }
    private fun vodCache(base: String): File {
        val key = MessageDigest.getInstance("SHA-256").digest(base.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(getApplication<Application>().filesDir, "vod-$key.json")
    }
    private val http = OkHttpClient.Builder().callTimeout(18, TimeUnit.SECONDS).build()
    var server by mutableStateOf(prefs.getString("server", null) ?: DEFAULT_SERVER)
        private set
    var directory by mutableStateOf(Catalog(emptyList(), emptyList()))
        private set
    var vod by mutableStateOf(VodCatalog())
        private set
    val channels get() = directory.channels
    var browsingSection: Section? = null

    fun viewingSnapshot(): Map<String, Long> =
        getApplication<TVApp>().viewingPrefs(server).all.mapValues { it.value as Long }

    fun playbackSection(channel: Channel): Section =
        browsingSection?.takeIf { section -> section.rows.any { it.id == channel.id } }
            ?: Section("All", "All channels", channels)
    var lastSync by mutableLongStateOf(0L)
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

    init { load(server, force = false) }

    suspend fun refreshWhileVisible() {
        while (currentCoroutineContext().isActive) {
            val remaining = remainingFreshness(lastSync, System.currentTimeMillis())
            when {
                busy -> delay(1000)
                remaining > 0 -> delay(remaining)
                else -> {
                    load(server, force = false)
                    delay(60_000)
                }
            }
        }
    }

    // A confirmed miss may refresh the directory once. Never send search text to the API.
    suspend fun findChannel(match: (Catalog) -> Channel?): Channel? {
        match(directory)?.let { return it }
        if (!busy) load(server)
        snapshotFlow { busy }.first { !it }
        return match(directory)
    }

    fun toggle(c: Channel) {
        favorites = if (c.id in favorites) favorites - c.id else favorites + c.id
        prefs.edit().putStringSet("favorites", favorites).apply()
    }

    fun watched(c: Channel) {
        recent = (listOf(c.id) + (recent - c.id)).take(24)
        prefs.edit().putString("recent", JSONArray(recent).toString()).apply()
    }

    private fun decode(base: String, snapshot: JSONObject, missing: MutableMap<String, File>? = null): Catalog {
        require(snapshot.getString("server") == base)
        val app = getApplication<Application>()
        return catalog(base, snapshot.getString("data"), rules, snapshot.getJSONArray("categories"),
            snapshot.getJSONObject("config"), nativeChannels) { url ->
            val uri = Uri.parse(url)
            val name = uri.lastPathSegment
            val asset = if (name != null && uri.path?.endsWith("/logo/$name") == true) {
                when {
                    "$name.webp" in bundledLogos -> "$name.webp"
                    name in bundledLogos -> name
                    else -> null
                }
            } else null
            if (asset != null) {
                "file:///android_asset/logo/$asset"
            } else {
                val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                val file = File(app.cacheDir, "art-$key." + if (name?.endsWith(".svg") == true) "svg" else "img")
                if (file.isFile) Uri.fromFile(file).toString()
                else { missing?.put(url, file); null }
            }
        }
    }

    // Only sync can fetch new artwork. The grid receives local URIs or initials.
    private fun syncLogos(base: String, snapshot: JSONObject, missing: Map<String, File>) {
        logoJob?.cancel()
        if (missing.isEmpty()) return
        logoJob = viewModelScope.launch {
            withContext(Dispatchers.IO) {
                for ((url, file) in missing) {
                    ensureActive()
                    val temp = File(file.parentFile, file.name + ".tmp")
                    try {
                        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                            if (!response.isSuccessful) return@use
                            val source = response.body!!.source()
                            if (source.request(3_000_001)) return@use
                            temp.writeBytes(source.readByteArray())
                            temp.renameTo(file)
                        }
                    } catch (_: java.io.IOException) {
                        // A missing image must never prevent browsing the catalog.
                    } catch (_: IllegalArgumentException) {
                        // Ignore malformed artwork URLs.
                    } finally { temp.delete() }
                }
            }
            directory = withContext(Dispatchers.IO) { decode(base, snapshot) }
        }
    }

    private fun download(base: String, prior: JSONObject?): JSONObject {
        val request = Request.Builder().url("$base/data/channels.json").build()
        val data = http.newCall(request).execute().use {
            check(it.isSuccessful) { "Server returned HTTP ${it.code}" }
            it.body!!.string()
        }
        val payload = JSONObject(data)
        return JSONObject().put("server", base).put("data", data)
            .put("categories", payload.optJSONArray("categories") ?: prior?.optJSONArray("categories") ?: JSONArray())
            .put("config", payload.optJSONObject("channel_config") ?: prior?.optJSONObject("config") ?: JSONObject())
            .put("syncedAt", System.currentTimeMillis())
    }

    private fun downloadVod(base: String): String? = runCatching {
        val request = Request.Builder().url("$base/data/ispane_catalog.json").build()
        http.newCall(request).execute().use {
            if (!it.isSuccessful) return@use null
            it.body?.string()
        }
    }.getOrNull()

    private fun loadVodLocal(base: String): VodCatalog? {
        val file = vodCache(base)
        runCatching {
            if (file.isFile) return parseVodCatalog(file.readText())
        }
        if (base == DEFAULT_SERVER) {
            return runCatching {
                val seed = getApplication<Application>().assets.open("ispane_catalog.json")
                    .bufferedReader().use { it.readText() }
                parseVodCatalog(seed)
            }.getOrNull()
        }
        return null
    }

    private fun syncVod(base: String) {
        viewModelScope.launch {
            val fresh = withContext(Dispatchers.IO) {
                val raw = downloadVod(base) ?: return@withContext null
                val parsed = runCatching { parseVodCatalog(raw) }.getOrNull() ?: return@withContext null
                runCatching {
                    val file = vodCache(base)
                    val temp = File(file.parentFile, file.name + ".tmp")
                    temp.writeText(raw)
                    temp.renameTo(file)
                }
                parsed
            }
            if (fresh != null && !fresh.isEmpty) vod = fresh
        }
    }

    fun load(address: String, force: Boolean = true, onSaved: () -> Unit = {}) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val base = serverUrl(address)
                if (vod.isEmpty) {
                    withContext(Dispatchers.IO) { loadVodLocal(base) }?.let { vod = it }
                }
                val file = cache(base)
                val previous = withContext(Dispatchers.IO) {
                    val legacy = File(getApplication<Application>().cacheDir, file.name)
                    if (!file.exists() && legacy.exists()) legacy.renameTo(file)
                    runCatching { JSONObject(file.readText()) }.getOrNull()
                }
                if (!force && channels.isEmpty()) {
                    val cached = withContext(Dispatchers.IO) {
                        previous?.let { runCatching { decode(base, it) }.getOrNull() }
                    }
                    if (cached != null) {
                        directory = cached
                        lastSync = previous!!.optLong("syncedAt")
                        if (remainingFreshness(lastSync, System.currentTimeMillis()) > 0) return@launch
                    } else if (base == DEFAULT_SERVER) {
                        directory = withContext(Dispatchers.IO) {
                            val seed = getApplication<Application>().assets.open("channels.json")
                                .bufferedReader().use { it.readText() }
                            decode(base, JSONObject().put("server", base).put("data", seed)
                                .put("categories", JSONArray()).put("config", JSONObject()))
                        }
                    }
                }
                val missing = mutableMapOf<String, File>()
                val (fresh, snapshot) = withContext(Dispatchers.IO) {
                    val data = download(base, previous)
                    val result = decode(base, data, missing)
                    val temp = File(file.parentFile, file.name + ".tmp")
                    temp.writeText(data.toString())
                    check(temp.renameTo(file)) { "Unable to save the catalog" }
                    result to data
                }
                directory = fresh
                lastSync = snapshot.getLong("syncedAt")
                syncLogos(base, snapshot, missing)
                syncVod(base)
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
