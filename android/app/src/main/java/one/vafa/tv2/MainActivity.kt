package one.vafa.tv2

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.InputDevice
import android.view.MotionEvent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import kotlinx.coroutines.flow.first
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

val Lime = Color(0xFF39ED98)
val Ink = Color(0xFF070808)
val Panel = Color(0xFF222526)
val Muted = Color(0xFFACB1B3)
val Tile = RoundedCornerShape(5.dp)

class MainActivity : ComponentActivity() {
    private val library by viewModels<Library>()
    private var controller by mutableStateOf<MediaController?>(null)
    private val connection by lazy {
        MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }
    private var lookup: kotlinx.coroutines.Job? = null
    private var returnChannel: String? = null
    private var active by mutableStateOf<Channel?>(null)
    private var settings by mutableStateOf(false)
    private var digits by mutableStateOf("")
    private var editing by mutableStateOf(false)
    private var channelList by mutableStateOf(false)
    private var testKey by mutableStateOf<String?>(null)
    private var controlsHidden by mutableStateOf(false)
    private var interaction by mutableLongStateOf(0L)
    private val remoteKeys = RemoteKeys()
    private var keyDowns = 0
    private var keyUps = 0
    private var compatibility by mutableStateOf(false)
    private var wakingTouch = false
    private var pip by mutableStateOf(false)
    private var second by mutableStateOf<Channel?>(null)
    private var adding by mutableStateOf(false)
    private var message by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        compatibility = getPreferences(MODE_PRIVATE).getBoolean("remoteCompatibility", false)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { library.refreshWhileVisible() }
        }
        connection.addListener({
            if (!isDestroyed) runCatching { connection.get() }.onSuccess { player ->
                controller = player
                active?.let { play(it) }
            }.onFailure { message = "Player unavailable" }
        }, ContextCompat.getMainExecutor(this))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Lime, background = Ink,
                surface = Panel, onPrimary = Ink, onSurface = Color.White)) {
                // Keep the video viewport independent of overlay visibility and system bar insets.
                val edgeToEdge = watchingVideo() || pip
                Box(Modifier.fillMaxSize().background(Ink)
                    .then(if (edgeToEdge) Modifier else Modifier.safeDrawingPadding())) {
                    val screens = rememberSaveableStateHolder()
                    val current = active
                    val player = controller
                    when {
                        testKey != null -> {
                            BackHandler { testKey = null }
                            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                                Text("Remote test", fontSize = 24.sp, color = Color.White)
                                Text(testKey.orEmpty(), color = Lime, fontSize = 18.sp)
                                Text("Press the same button several times. Back exits. Only keys delivered to TV2 appear here.",
                                    color = Muted)
                                Action("Close") { testKey = null }
                            }
                        }
                        settings -> ServerSettings(library, {
                            keyDowns = 0
                            keyUps = 0
                            testKey = "Waiting for a key…"
                        }, compatibility, {
                            compatibility = !compatibility
                            getPreferences(MODE_PRIVATE).edit().putBoolean("remoteCompatibility", compatibility).apply()
                        }) { settings = false }
                        current != null && !adding -> {
                            BackHandler {
                                when {
                                    channelList -> toggleChannels()
                                    controlsHidden -> revealControls()
                                    else -> closePlayer()
                                }
                            }
                            LaunchedEffect(current.id, second?.id, interaction, controlsHidden, channelList, pip, player) {
                                if (!current.radio && !pip && !channelList && !controlsHidden && player != null) {
                                    delay(5000)
                                    controlsHidden = true
                                }
                            }
                            DisposableEffect(edgeToEdge, pip) {
                                val bars = WindowCompat.getInsetsController(window, window.decorView)
                                val types = WindowInsetsCompat.Type.systemBars()
                                val hideBars = edgeToEdge && !pip
                                if (hideBars) {
                                    bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                                    bars.hide(types)
                                }
                                onDispose { if (hideBars) bars.show(types) }
                            }
                            if (player != null) Watch(current, second, player, library, pip,
                                controlsHidden = controlsHidden, hideControls = { controlsHidden = true }, channelList = channelList, toggleChannels = ::toggleChannels, next = ::step, replay = ::select,
                                multi = { if (second != null) second = null else adding = true },
                                picture = if (canPip() && !current.radio && second == null) ::enterPip else null)
                            else CircularProgressIndicator(Modifier.align(Alignment.Center))
                        }
                        else -> {
                            BackHandler(adding) { adding = false }
                            screens.SaveableStateProvider(if (adding) "secondary" else library.server) {
                                Browse(library, adding, current?.id, returnChannel, { returnChannel = null }, { editing = it },
                                    { digits = ""; if (adding) adding = false else settings = true }, ::select, ::openExternal) { message = "Channels synced" }
                            }
                        }
                    }
                    val notice = digits.ifEmpty { message.orEmpty() }
                    if (notice.isNotEmpty()) {
                        Text(notice, Modifier.align(Alignment.Center).background(Lime, Tile).padding(18.dp),
                            color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    LaunchedEffect(digits) {
                        if (digits.isNotEmpty()) { delay(1600); tune() }
                    }
                    LaunchedEffect(message) { if (message != null) { delay(2400); message = null } }
                    LaunchedEffect(controller, library.channels) {
                        if (active == null && controller?.isPlaying == true) {
                            active = library.channels.find { it.id == controller?.currentMediaItem?.mediaId }
                        }
                    }
                }
            }
        }
    }

    private fun play(c: Channel) {
        controller?.apply {
            setMediaItem(c.mediaItem())
            prepare()
            play()
        }
    }

    private fun openExternal(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            message = "Unable to open link"
        }
    }

    private fun lookupAndPlay(match: (Catalog) -> Channel?) {
        lookup?.cancel()
        val previous = active
        val wasAdding = adding
        lookup = lifecycleScope.launch {
            val channel = library.findChannel(match)
            if (settings || previous != active || wasAdding != adding || digits.isNotEmpty()) return@launch
            if (channel != null) select(channel)
            else message = library.error ?: "Channel not found"
        }
    }

    private fun select(c: Channel) {
        if (!c.playable) {
            if (c.kind == "iframe") message = "Web-only channel"
            else lookupAndPlay { it.byId[c.id]?.takeIf(Channel::playable) }
            return
        }
        lookup?.cancel()
        digits = ""
        editing = false
        if (adding) {
            if (c.id == active?.id || c.radio) { message = "Choose another TV channel"; return }
            second = c
            adding = false
        } else {
            if (c.radio || second == c) second = null
            controlsHidden = false
            channelList = false
            active = c
            play(c)
        }
        library.watched(c)
    }

    private fun closePlayer() {
        channelList = false
        controlsHidden = false
        returnChannel = active?.id
        digits = ""
        second = null
        active = null
        controller?.apply { stop(); clearMediaItems() }
    }

    private fun step(delta: Int) {
        val current = active ?: return
        val candidate = library.playbackSection(current).neighbor(current, delta, second)
        if (candidate != null) select(candidate)
        else message = "No other playable channels in this list"
    }

    private fun tune() {
        val number = digits.toIntOrNull()
        digits = ""
        if (number == null || number <= 0) { message = "Unknown channel"; return }
        lookupAndPlay { it.channels.getOrNull(number - 1)?.takeIf { c -> c.url != null } }
    }

    private fun seekBy(deltaMs: Long) {
        val p = controller ?: return
        val duration = p.duration
        val currentPos = p.currentPosition.coerceAtLeast(0L)
        val target = if (duration > 0L && duration != androidx.media3.common.C.TIME_UNSET) {
            (currentPos + deltaMs).coerceIn(0L, duration)
        } else {
            (currentPos + deltaMs).coerceAtLeast(0L)
        }
        p.seekTo(target)
        revealControls()
    }

    private fun toggleChannels() {
        channelList = !channelList
        revealControls()
    }

    private fun revealControls() {
        controlsHidden = false
        interaction++
    }

    private fun watchingVideo() = active?.radio == false && !adding && !pip && !settings

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) wakingTouch = watchingVideo() && controlsHidden
        if (watchingVideo() && (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP))
            revealControls()
        if (wakingTouch) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                wakingTouch = false
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) remoteKeys.clear()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val raw = event
        val hdmi = raw.isFromSource(InputDevice.SOURCE_HDMI)
        if (testKey != null && raw.keyCode != KeyEvent.KEYCODE_BACK && raw.keyCode != KeyEvent.KEYCODE_BUTTON_B) {
            when (raw.action) {
                KeyEvent.ACTION_DOWN -> keyDowns++
                KeyEvent.ACTION_UP -> keyUps++
            }
            val source = if (hdmi) "HDMI" else "0x${raw.source.toString(16)}"
            testKey = "${KeyEvent.keyCodeToString(raw.keyCode)}  (${raw.keyCode})\n" +
                "Down $keyDowns   Up $keyUps   Repeat ${raw.repeatCount}\nDevice ${raw.deviceId}   Source $source"
            return true
        }
        // Normalize both halves of a remote press. Leave text input and media keys to Android.
        val code = when (raw.keyCode) {
            KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BACK
            KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                if (!editing && !settings) KeyEvent.KEYCODE_DPAD_CENTER else raw.keyCode
            else -> raw.keyCode
        }
        // A CEC bridge can omit releases. Deliver a complete D-pad stroke on the
        // down event, swallowing its hardware release to avoid a second activation.
        val stroke = (hdmi || compatibility) && !editing &&
            code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER
        if (stroke && (raw.action == KeyEvent.ACTION_UP ||
                (code == KeyEvent.KEYCODE_DPAD_CENTER && raw.repeatCount > 0))) return true
        val mapped = if (code == raw.keyCode && !stroke) raw else KeyEvent(raw.downTime, raw.eventTime,
            raw.action, code, raw.repeatCount, raw.metaState, raw.deviceId, raw.scanCode, raw.flags,
            if (stroke) InputDevice.SOURCE_DPAD else raw.source)
        if (!stroke || raw.action != KeyEvent.ACTION_DOWN) return dispatchRemote(mapped)
        dispatchRemote(mapped)
        dispatchRemote(KeyEvent.changeAction(mapped, KeyEvent.ACTION_UP))
        return true
    }

    private fun dispatchRemote(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (remoteKeys.isContinuation(event.deviceId, code, event.downTime,
                event.action == KeyEvent.ACTION_UP, event.repeatCount)) return true
        val isVod = active?.id?.startsWith("vod:") == true
        if (active != null && !adding && !pip && !settings && event.action == KeyEvent.ACTION_DOWN) {
            if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || (isVod && controlsHidden && code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                remoteKeys.consumePress(event.deviceId, code, event.downTime)
                seekBy(10_000L)
                return true
            }
            if (code == KeyEvent.KEYCODE_MEDIA_REWIND || (isVod && controlsHidden && code == KeyEvent.KEYCODE_DPAD_LEFT)) {
                remoteKeys.consumePress(event.deviceId, code, event.downTime)
                seekBy(-10_000L)
                return true
            }
        }
        if (active != null && !isVod && !adding && !pip && !settings && event.action == KeyEvent.ACTION_DOWN &&
            (code == KeyEvent.KEYCODE_GUIDE || code == KeyEvent.KEYCODE_MENU ||
                (controlsHidden && code == KeyEvent.KEYCODE_DPAD_RIGHT) ||
                (channelList && code == KeyEvent.KEYCODE_DPAD_LEFT))) {
            remoteKeys.consumePress(event.deviceId, code, event.downTime)
            toggleChannels()
            return true
        }
        if (watchingVideo() && event.action == KeyEvent.ACTION_DOWN && code != KeyEvent.KEYCODE_BACK) {
            val hidden = controlsHidden
            revealControls()
            // Consume the wake gesture so the focused button cannot fire on key-up.
            if (hidden && (code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER ||
                    code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                    code == KeyEvent.KEYCODE_SPACE)) {
                remoteKeys.consumePress(event.deviceId, code, event.downTime)
                return true
            }
        }
        if (!settings && !editing && event.action == KeyEvent.ACTION_DOWN) {
            val key = event.keyCode
            when {
                key in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> digits = (digits + (key - KeyEvent.KEYCODE_0)).takeLast(4)
                key in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 ->
                    digits = (digits + (key - KeyEvent.KEYCODE_NUMPAD_0)).takeLast(4)
                digits.isNotEmpty() && key == KeyEvent.KEYCODE_BACK -> digits = ""
                digits.isNotEmpty() && key in listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER) -> tune()
                active != null && !adding && (key == KeyEvent.KEYCODE_CHANNEL_UP || key == KeyEvent.KEYCODE_PAGE_UP) -> step(1)
                active != null && !adding && (key == KeyEvent.KEYCODE_CHANNEL_DOWN || key == KeyEvent.KEYCODE_PAGE_DOWN) -> step(-1)
                else -> return super.dispatchKeyEvent(event)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun canPip() = Build.VERSION.SDK_INT >= 26 &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= 26 && canPip()) {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip = isInPictureInPictureMode
    }

    override fun onStop() {
        if (active?.radio != true) controller?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        MediaController.releaseFuture(connection)
        super.onDestroy()
    }
}

@Composable
fun Action(label: String, selected: Boolean = false, modifier: Modifier = Modifier, click: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    val bg = if (focus) Color.White else if (selected) Lime else Panel
    Surface(onClick = click, shape = Tile, color = bg, contentColor = if (focus || selected) Ink else Color.White,
        modifier = modifier.onFocusChanged { focus = it.isFocused }
            .border(2.dp, if (focus) Color.White else Color.Transparent, Tile)) {
        Text(label, Modifier.padding(horizontal = 15.dp, vertical = 13.dp), fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun ServerSettings(library: Library, testRemote: () -> Unit, compatibility: Boolean, toggleCompatibility: () -> Unit, exit: () -> Unit) {
    var address by rememberSaveable { mutableStateOf(library.server) }
    BackHandler { if (!library.busy) { library.error = null; exit() } }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Server settings", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Base server URL", color = Lime)
        OutlinedTextField(address, { address = it; library.error = null }, enabled = !library.busy,
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth())
        Text("Use the server root, for example http://192.168.1.20:8080 on your Wi-Fi network. HTTP is unencrypted.",
            color = Muted)
        Text("Current  ·  ${library.server}", color = Color.White)
        library.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (library.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Test & save", true) { library.load(address, onSaved = exit) }
                Action("Default") { address = DEFAULT_SERVER; library.error = null }
            }
            Action("Remote test", click = testRemote)
            Action("Remote compatibility · " + if (compatibility) "On" else "Auto",
                selected = compatibility, click = toggleCompatibility)
            Action("Cancel") { library.error = null; exit() }
        }
    }
}

@Composable
private fun Browse(library: Library, adding: Boolean, current: String?,
                   returnChannel: String?, restored: () -> Unit, edit: (Boolean) -> Unit,
                   settings: () -> Unit, select: (Channel) -> Unit, openExternal: (String) -> Unit, messageSynced: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf("All") }
    val directory = library.directory
    // Take one snapshot per browse session so playback never moves the next channel.
    val viewing = remember(library.server) { library.viewingSnapshot() }
    val menu = remember(directory, library.favorites, library.recent, current, adding, viewing) {
        val sections = listOf(
            Section("All", "All channels", directory.channels),
            Section("Favorites", "Favorites", directory.channels.filter { it.id in library.favorites }),
            Section("Recent", "Last viewed", library.recent.mapNotNull(directory.byId::get))
        ) + directory.sections
        val ranked = sections.map { it.rankedByViewingTime(viewing) }
        if (!adding) ranked else ranked.map { section ->
            section.copy(rows = section.rows.filter { it.playable && !it.radio && it.id != current })
        }
    }
    val history = menu.first { it.key == "Recent" }
    val isVodTab = !adding && tab == "Vod"
    val selected = menu.find { it.key == tab } ?: menu.first()
    var searching by rememberSaveable { mutableStateOf(false) }
    val home = !adding && !isVodTab && selected.key == "All" && !searching && query.isEmpty()
    // Multi View's picker must not replace the primary player's category.
    SideEffect { if (!adding) library.browsingSection = selected }
    val resume = remember(selected, library.recent) { selected.lastViewed(library.recent) }
    val featured = if (home) resume ?: selected.rows.firstOrNull { it.playable } else null
    val visible = remember(selected, query, featured) {
        if (featured != null) listOf(featured) + selected.rows
        else localSearch(selected.rows, query)
    }
    val focusManager = LocalFocusManager.current
    val grid = rememberLazyGridState()
    fun updateQuery(value: String) {
        query = value
        grid.requestScrollToItem(0)
    }
    DisposableEffect(Unit) { onDispose { edit(false) } }
    val searchField = remember { FocusRequester() }
    var focusSearch by remember { mutableStateOf(false) }
    val rail = androidx.compose.foundation.lazy.rememberLazyListState()
    val categoryFocus = remember { FocusRequester() }
    val vodFocus = remember { FocusRequester() }
    var lastCard by rememberSaveable { mutableStateOf<String?>(null) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    // A non-null target keeps focus in the grid until its lazy item is on screen.
    // The empty string selects the first card when opening a category.
    // Give the feature its own grid key so the channel keeps its numbered position.
    fun cellKey(index: Int, channel: Channel) =
        if (featured != null && index == 0) "tv2:feature" else channel.id
    var fromHistory by rememberSaveable { mutableStateOf(false) }
    val restoreHistory = home && fromHistory && history.rows.isNotEmpty()
    var pending by remember {
        mutableStateOf<String?>(if (restoreHistory) "tv2:feature" else if (home && lastCard == "tv2:feature" && featured?.id == returnChannel)
            lastCard else returnChannel ?: lastCard ?: "")
    }
    val target = remember(pending, visible) {
        pending?.takeIf { visible.isNotEmpty() }?.let { id ->
            if (id.isEmpty()) 0 else visible.indexOfLast { it.id == id }.coerceAtLeast(0)
        }
    }
    fun closeSearch() {
        searching = false
        query = ""
        focusSearch = false
        edit(false)
        pending = lastCard ?: ""
    }
    LaunchedEffect(wide, target, visible) {
        if (pending == null) return@LaunchedEffect
        if (target == null) {
            if (returnChannel != null && directory.channels.isNotEmpty()) { query = ""; tab = "All" }
            return@LaunchedEffect
        }
        if (grid.layoutInfo.visibleItemsInfo.none { it.index == target && it.key == cellKey(target, visible[target]) }) {
            grid.scrollToItem(target)
        }
    }
    BackHandler(searching || tab != "All") {
        if (searching) closeSearch() else { tab = "All"; pending = lastCard ?: "" }
    }
    val sidebar: @Composable () -> Unit = {
        val shape = RoundedCornerShape(22.dp)
        val lens = remember { Brush.linearGradient(listOf(Color(0xCB36484A), Color(0xEC13191F), Color(0xDF202533))) }
        val edge = remember { Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x15FFFFFF), Color(0x36FFFFFF))) }
        Column(Modifier.width(206.dp).fillMaxHeight().padding(end = 8.dp, top = 8.dp, bottom = 8.dp)
            .background(lens, shape).border(1.dp, edge, shape).padding(horizontal = 9.dp, vertical = 13.dp)) {
            Text("Categories", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 19.sp,
                modifier = Modifier.padding(start = 10.dp, bottom = 10.dp))
            LazyColumn(Modifier.weight(1f).onPreviewKeyEvent { event ->
                val key = event.nativeKeyEvent
                if (wide && key.action == KeyEvent.ACTION_DOWN && key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (isVodTab) {
                        scope.launch {
                            withFrameNanos { }
                            runCatching { vodFocus.requestFocus() }
                        }
                        true
                    } else if (visible.isNotEmpty()) {
                        pending = lastCard ?: ""
                        true
                    } else false
                } else false
            }, state = rail, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (!adding) {
                    item(key = "Vod") {
                        MenuItem(
                            Section("Vod", "Movies & Series", emptyList()),
                            isVodTab,
                            categoryFocus,
                            countOverride = library.vod.totalCount
                        ) {
                            tab = "Vod"
                            query = ""
                            searching = false
                            focusSearch = false
                            pending = null
                            if (!wide) scope.launch { drawer.close() }
                            else scope.launch {
                                withFrameNanos { }
                                runCatching { vodFocus.requestFocus() }
                            }
                        }
                    }
                }
                items(menu, key = { it.key }) { section ->
                    MenuItem(section, !isVodTab && selected.key == section.key, categoryFocus) {
                        // Reset in the same measure pass as the new list.
                        grid.requestScrollToItem(0)
                        tab = section.key
                        query = ""
                        searching = false
                        focusSearch = false
                        pending = ""
                        if (!wide) scope.launch { drawer.close() }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = Color.White.copy(alpha = .16f))
            val stamp = library.lastSync
            val time = remember(stamp) {
                if (stamp == 0L) "Not synced yet" else "Synced " +
                    java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(stamp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (wide) Text(time, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(start = 4.dp))
                else {
                    HeaderIcon("Sync", Icons.Default.Refresh, library.busy) {
                        if (!library.busy) library.load(library.server) { messageSynced() }
                    }
                    Spacer(Modifier.weight(1f))
                }
                HeaderIcon(if (adding) "Cancel" else "Settings", if (adding) Icons.Default.Close else Icons.Default.Settings, click = settings)
            }
            if (!wide) Text(time, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
        }
    }
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.width(104.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("tv2", color = Color.White, fontSize = 25.sp, letterSpacing = (-1).sp, fontWeight = FontWeight.Black)
                    Icon(Icons.Default.PlayArrow, null, tint = Lime, modifier = Modifier.size(22.dp))
                }
                Text(if (adding) "Add screen" else if (isVodTab) "Movies & Series" else if (home) "Home" else selected.label,
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (wide) HeaderIcon("Sync", Icons.Default.Refresh, library.busy) {
                    if (!library.busy) library.load(library.server) { messageSynced() }
                }
                HeaderIcon(if (searching) "Close search" else "Search",
                    if (searching) Icons.Default.Close else Icons.Default.Search) {
                    if (searching) closeSearch() else {
                        pending = null
                        searching = true
                        focusSearch = true
                    }
                }
                if (!wide) HeaderIcon("Categories", Icons.Default.Menu) {
                    focusManager.clearFocus()
                    scope.launch { drawer.open() }
                }
            }
            if (searching) {
                LaunchedEffect(focusSearch) {
                    if (focusSearch) { searchField.requestFocus(); focusSearch = false }
                }
                OutlinedTextField(query, ::updateQuery, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        focusManager.clearFocus()
                        val submitted = query
                        if (normalized(submitted).isNotBlank()) {
                            val hit = visible.firstOrNull()
                            if (hit != null) select(hit)
                            else scope.launch {
                                val originalTab = tab
                                val found = library.findChannel { catalog ->
                                    localSearch(catalog.channels, submitted).firstOrNull {
                                        it.url != null && (!adding || (it.playable && !it.radio && it.id != current))
                                    }
                                }
                                if (submitted == query && originalTab == tab && found != null) {
                                    tab = "All"
                                    select(found)
                                }
                            }
                        }
                    }),
                    placeholder = { Text("Channel name or number") }, shape = Tile,
                    modifier = Modifier.fillMaxWidth().focusRequester(searchField).onFocusChanged { edit(it.isFocused) },
                    trailingIcon = if (query.isEmpty()) null else {{ TextButton(onClick = { updateQuery("") }) { Text("Clear") } }})
            }
            if (isVodTab) {
                VodBrowser(
                    vod = library.vod,
                    query = query,
                    wide = wide,
                    contentFocus = vodFocus,
                    onFocusSidebar = {
                        scope.launch {
                            if (rail.layoutInfo.visibleItemsInfo.none { it.key == "Vod" }) {
                                rail.scrollToItem(0)
                            }
                            withFrameNanos { }
                            runCatching { categoryFocus.requestFocus() }
                        }
                    },
                    onPlay = select,
                    onOpenExternal = openExternal
                )
            } else {
            if (library.busy && directory.channels.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            library.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            if (!library.busy && visible.isEmpty()) Text(when {
                query.isNotEmpty() -> "No channels found."
                tab == "Favorites" -> "Use the star in the player to save a channel."
                tab == "Recent" -> "Channels you play will appear here."
                else -> "No channels found."
            }, color = Muted)
            LazyVerticalGrid(if (wide) GridCells.Adaptive(156.dp) else GridCells.Fixed(2), state = grid,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                itemsIndexed(visible, key = ::cellKey,
                    span = if (home) { index, _ -> GridItemSpan(if (index == 0) maxLineSpan else 1) } else null,
                    contentType = { index, _ -> if (home && index == 0) "feature" else "station" }) { index, channel ->
                    val cellId = cellKey(index, channel)
                    val requester = remember { FocusRequester() }
                    val card = Modifier.focusRequester(requester).onFocusChanged {
                        if (it.isFocused) lastCard = cellId
                    }.onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        if (!wide || key.action != KeyEvent.ACTION_DOWN || key.keyCode != KeyEvent.KEYCODE_DPAD_RIGHT)
                            return@onPreviewKeyEvent false
                        val cells = grid.layoutInfo.visibleItemsInfo
                        val cell = cells.firstOrNull { it.key == cellId } ?: return@onPreviewKeyEvent false
                        if (cells.any { it.row == cell.row && it.column > cell.column }) return@onPreviewKeyEvent false
                        scope.launch {
                            if (rail.layoutInfo.visibleItemsInfo.none { it.key == selected.key })
                                rail.scrollToItem(menu.indexOf(selected))
                            withFrameNanos { }
                            categoryFocus.requestFocus()
                        }
                        true
                    }
                    if (home && index == 0) {
                        Column {
                            StationCard(channel, channel.id in library.favorites, card,
                                true, resume?.id == channel.id, wide) { select(channel) }
                            if (history.rows.isNotEmpty()) {
                                ShelfTitle("Last viewed")
                                val shelf = androidx.compose.foundation.lazy.rememberLazyListState()
                                val firstRecent = remember { FocusRequester() }
                                LazyRow(state = shelf, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(history.rows, key = { it.id }) { recent ->
                                        val slot = Modifier.width(if (wide) 158.dp else 132.dp)
                                        val modifier = if (recent.id == history.rows.first().id)
                                            slot.focusRequester(firstRecent) else slot
                                        StationCard(recent, recent.id in library.favorites, modifier,
                                            false, false, wide) {
                                            fromHistory = true
                                            library.browsingSection = history
                                            select(recent)
                                        }
                                    }
                                }
                                if (restoreHistory && target == 0) LaunchedEffect(history.rows) {
                                    shelf.scrollToItem(0)
                                    withFrameNanos { }
                                    firstRecent.requestFocus()
                                    fromHistory = false
                                    pending = null
                                    restored()
                                }
                            }
                            ShelfTitle("All channels")
                        }
                    } else StationCard(channel, channel.id in library.favorites, card,
                        false, !home && resume?.id == channel.id, wide) { select(channel) }
                    if (target == index && !restoreHistory) {
                        LaunchedEffect(cellId, pending) {
                            snapshotFlow { grid.layoutInfo.visibleItemsInfo.any { it.key == cellId } }.first { it }
                            if (pending != null) {
                                requester.requestFocus()
                                pending = null
                                restored()
                            }
                        }
                    }
                }
            }
            }
        }
    }
    BackHandler(!wide && drawer.isOpen) { scope.launch { drawer.close() } }
    CompositionLocalProvider(LocalLayoutDirection provides if (wide) LayoutDirection.Ltr else LayoutDirection.Rtl) {
        if (wide) Row { Box(Modifier.weight(1f)) { content() }; sidebar() }
        else ModalNavigationDrawer(drawerState = drawer, drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Color.Transparent, modifier = Modifier.width(206.dp)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { sidebar() }
            }
        }) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { content() }
        }
    }
}

@Composable
private fun MenuItem(section: Section, active: Boolean, requester: FocusRequester, countOverride: Int? = null, choose: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(13.dp)
    Surface(onClick = choose, shape = shape, color = if (focus) Color.White else if (active) Lime.copy(alpha = .13f) else Color.Transparent,
        modifier = Modifier.fillMaxWidth().then(if (active) Modifier.focusRequester(requester) else Modifier).onFocusChanged { focus = it.isFocused }
            .border(1.dp, if (focus) Lime else if (active) Lime.copy(alpha = .45f) else Color.Transparent, shape)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(section.label, color = if (focus) Ink else if (active) Lime else Color.White, modifier = Modifier.weight(1f),
                fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text((countOverride ?: section.rows.size).toString(), color = if (focus) Ink else Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun HeaderIcon(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
                       busy: Boolean = false, click: () -> Unit) {
    GlassButton(label, click) { tint ->
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = tint, strokeWidth = 2.dp)
        else Icon(icon, null, tint = tint)
    }
}

private val backdrops = listOf(0xFF203954, 0xFF452435, 0xFF184741, 0xFF353255, 0xFF483424).map { Color(it) }

@Composable
private fun StationCard(c: Channel, favorite: Boolean, card: Modifier, feature: Boolean,
                        resume: Boolean, wide: Boolean, select: () -> Unit) {
    var hasFocus by remember { mutableStateOf(false) }
    val focused = hasFocus && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    var failed by remember(c.logo) { mutableStateOf(false) }
    val tint = backdrops[c.id.hashCode().mod(backdrops.size)]
    val paint = remember(tint, feature) {
        Brush.linearGradient(if (feature) listOf(Panel, tint) else listOf(tint, Panel))
    }
    Column(card.onFocusChanged { hasFocus = it.isFocused }.clickable(onClick = select)) {
        val frame = if (feature) Modifier.height(if (wide) 182.dp else 150.dp) else Modifier.aspectRatio(1.86f)
        Box(Modifier.fillMaxWidth().then(frame).background(paint, Tile)
            .then(if (focused) Modifier.border(3.dp, Color.White, Tile) else Modifier)) {
            Box(Modifier.align(if (feature) Alignment.CenterEnd else Alignment.Center)
                .fillMaxWidth(if (feature) .44f else .88f).fillMaxHeight(.76f).padding(4.dp),
                contentAlignment = Alignment.Center) {
                if (failed || c.logo == null) Text(c.name.take(3), fontSize = 26.sp,
                    fontWeight = FontWeight.Black, color = Color.White)
                else AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit, onError = { failed = true })
            }
            if (feature) Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.56f)
                .padding(start = if (wide) 26.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(if (resume) "LAST VIEWED" else if (c.radio) "RADIO" else "LIVE TV",
                    color = Lime, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                Text(c.name, fontSize = if (wide) 30.sp else 21.sp, lineHeight = if (wide) 33.sp else 23.sp,
                    color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.background(if (focused) Lime else Color.White, Tile)
                        .padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PlayArrow, null, tint = Ink, modifier = Modifier.size(19.dp))
                        Text(if (c.radio) "Listen" else "Watch live", color = Ink, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Text("   ${c.number}", color = Muted, fontSize = 12.sp)
                }
            }
            if (resume && !feature) Text("Last viewed", color = Lime, fontSize = 10.sp,
                lineHeight = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomStart).padding(5.dp)
                    .background(Ink.copy(alpha = .92f), Tile).padding(horizontal = 5.dp, vertical = 2.dp))
            if (favorite) Text("★", color = Lime, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        if (!feature) Row(Modifier.padding(top = 5.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(c.number.toString(), color = Muted, fontSize = 12.sp)
            Text(c.name, color = if (focused) Lime else Color.White, fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun ShelfTitle(label: String) {
    Text(label, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
}
