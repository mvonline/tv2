package one.vafa.tv2

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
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
import kotlinx.coroutines.flow.drop

val Lime = Color(0xFFB7FA58)
val Ink = Color(0xFF090D14)
val Panel = Color(0xFF18212E)
val Muted = Color(0xFFA9B6C8)
val Tile = RoundedCornerShape(14.dp)

class MainActivity : ComponentActivity() {
    private val library by viewModels<Library>()
    private var controller by mutableStateOf<MediaController?>(null)
    private val connection by lazy {
        MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
    }
    private var active by mutableStateOf<Channel?>(null)
    private var settings by mutableStateOf(false)
    private var digits by mutableStateOf("")
    private var editing by mutableStateOf(false)
    private var pip by mutableStateOf(false)
    private var second by mutableStateOf<Channel?>(null)
    private var adding by mutableStateOf(false)
    private var message by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        connection.addListener({
            if (!isDestroyed) runCatching { connection.get() }.onSuccess { player ->
                controller = player
                active?.let { play(it) }
            }.onFailure { message = "Player unavailable" }
        }, ContextCompat.getMainExecutor(this))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Lime, background = Ink,
                surface = Panel, onPrimary = Ink, onSurface = Color.White)) {
                Box(Modifier.fillMaxSize().background(Ink).safeDrawingPadding()) {
                    val screens = rememberSaveableStateHolder()
                    val current = active
                    val player = controller
                    when {
                        settings -> ServerSettings(library) { settings = false }
                        current != null && !adding -> {
                            BackHandler { closePlayer() }
                            if (player != null) Watch(current, second, player, library, pip,
                                back = ::closePlayer, next = ::step,
                                multi = { if (second != null) second = null else adding = true },
                                picture = if (canPip() && !current.radio && second == null) ::enterPip else null)
                            else CircularProgressIndicator(Modifier.align(Alignment.Center))
                        }
                        else -> {
                            BackHandler(adding) { adding = false }
                            screens.SaveableStateProvider(if (adding) "secondary" else library.server) {
                                Browse(library, adding, current?.id, { editing = it },
                                    { digits = ""; if (adding) adding = false else settings = true }, ::select)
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

    private fun select(c: Channel) {
        if (!c.playable) {
            message = if (c.kind == "iframe") "Web-only channel" else "No live stream"
            return
        }
        digits = ""
        editing = false
        if (adding) {
            if (c.id == active?.id || c.radio) { message = "Choose another TV channel"; return }
            second = c
            adding = false
        } else {
            if (c.radio || second == c) second = null
            active = c
            play(c)
        }
        library.watched(c)
    }

    private fun closePlayer() {
        digits = ""
        second = null
        active = null
        controller?.apply { stop(); clearMediaItems() }
    }

    private fun step(delta: Int) {
        val list = library.channels
        val index = list.indexOf(active)
        for (i in 1..list.size) {
            val c = list[Math.floorMod(index + i * delta, list.size)]
            if (c.playable && c.radio == active?.radio && c != second) { select(c); return }
        }
    }

    private fun tune() {
        val number = digits.toIntOrNull()
        digits = ""
        library.channels.find { it.number == number }?.let(::select) ?: run { message = "Unknown channel" }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!settings && !editing && event.action == KeyEvent.ACTION_DOWN) {
            val key = event.keyCode
            when {
                key in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> digits = (digits + (key - KeyEvent.KEYCODE_0)).takeLast(4)
                key in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 ->
                    digits = (digits + (key - KeyEvent.KEYCODE_NUMPAD_0)).takeLast(4)
                digits.isNotEmpty() && key == KeyEvent.KEYCODE_BACK -> digits = ""
                digits.isNotEmpty() && key in listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER) -> tune()
                active != null && !adding && key == KeyEvent.KEYCODE_CHANNEL_UP -> step(1)
                active != null && !adding && key == KeyEvent.KEYCODE_CHANNEL_DOWN -> step(-1)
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
    val bg = if (selected) Lime else Panel
    Surface(onClick = click, shape = Tile, color = bg, contentColor = if (selected) Ink else Color.White,
        modifier = modifier.onFocusChanged { focus = it.isFocused }
            .border(2.dp, if (focus) Color.White else Color.Transparent, Tile)) {
        Text(label, Modifier.padding(horizontal = 15.dp, vertical = 13.dp), fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun ServerSettings(library: Library, exit: () -> Unit) {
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
                Action("Test & save", true) { library.load(address, exit) }
                Action("Default") { address = DEFAULT_SERVER; library.error = null }
            }
            Action("Cancel") { library.error = null; exit() }
        }
    }
}

@Composable
private fun Browse(library: Library, adding: Boolean, current: String?, edit: (Boolean) -> Unit,
                   settings: () -> Unit, select: (Channel) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf("All") }
    val channels = library.channels
    val groups = remember(channels) {
        val topics = channels.map { it.category }.toSet()
        val preferred = listOf("sport", "movie", "radio")
        listOf("All", "Favorites", "Recent") + preferred.filter { it in topics } + (topics - preferred).sorted()
    }
    val visible = remember(channels, query, tab, library.recent, library.favorites) {
        val term = normalized(query)
        val rows = when (tab) {
            "All" -> channels
            "Recent" -> library.recent.mapNotNull { id -> channels.find { it.id == id } }
            "Favorites" -> channels.filter { it.id in library.favorites }
            "sport" -> channels.filter { it.category == tab || it.slug == "irib3-live" }
            else -> channels.filter { it.category == tab }
        }
        rows.filter { c ->
            (!adding || (c.playable && !c.radio && c.id != current)) &&
                (term.isEmpty() || (term.toIntOrNull()?.let { it == c.number } ?: c.tokens.contains(term)))
        }
    }
    val focusManager = LocalFocusManager.current
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) { snapshotFlow { query to tab }.drop(1).collect { grid.scrollToItem(0) } }
    DisposableEffect(Unit) { onDispose { edit(false) } }
    val initial = remember { FocusRequester() }
    LaunchedEffect(Unit) { initial.requestFocus() }
    BackHandler(query.isNotEmpty() || tab != "All") { query = ""; tab = "All" }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("TV", color = Color.White, fontWeight = FontWeight.Black, fontSize = 30.sp)
            Text("2", color = Lime, fontWeight = FontWeight.Black, fontSize = 30.sp)
            Text(if (adding) "  Add screen" else "  ${visible.size} channels", color = Muted,
                fontSize = 13.sp, modifier = Modifier.weight(1f))
            Action(if (adding) "Cancel" else "Settings", modifier = Modifier.focusRequester(initial), click = settings)
        }
        OutlinedTextField(query, { query = it }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                focusManager.clearFocus()
                if (query.isNotBlank()) visible.firstOrNull()?.let(select)
            }),
            placeholder = { Text("Channel name or number") }, shape = Tile,
            modifier = Modifier.fillMaxWidth().onFocusChanged { edit(it.isFocused) },
            trailingIcon = if (query.isEmpty()) null else {{ TextButton(onClick = { query = "" }) { Text("Clear") } }})
        LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(groups, key = { it }) { key ->
                Action(key.replaceFirstChar { it.uppercase() }, tab == key) { tab = key }
            }
        }
        if (library.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        library.error?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(it, color = Muted, modifier = Modifier.weight(1f))
                Action("Retry") { library.load(library.server) }
            }
        }
        if (!library.busy && visible.isEmpty()) Text(when (tab) {
            "Favorites" -> "Use the star in the player to save a channel."
            "Recent" -> "Channels you play will appear here."
            else -> "No channels found."
        }, color = Muted)
        LazyVerticalGrid(GridCells.Adaptive(140.dp), state = grid,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(visible, key = { it.id }) { channel ->
                StationCard(channel, channel.id in library.favorites) { select(channel) }
            }
        }
    }
}

@Composable
private fun StationCard(c: Channel, favorite: Boolean, select: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    var failed by remember(c.logo) { mutableStateOf(false) }
    Surface(onClick = select, shape = Tile, color = if (focused) Color(0xFF253432) else Panel,
        modifier = Modifier.onFocusChanged { focused = it.isFocused }
            .border(2.dp, if (focused) Lime else Color.Transparent, Tile)) {
        Column(Modifier.padding(10.dp)) {
            Box(Modifier.fillMaxWidth().height(78.dp), contentAlignment = Alignment.Center) {
                if (failed || c.logo == null) Text(c.name.take(3), fontSize = 26.sp,
                    fontWeight = FontWeight.Black, color = Lime)
                else AsyncImage(model = c.logo, contentDescription = null, modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit, onError = { failed = true })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(c.number.toString(), color = Muted, fontSize = 12.sp)
                Text(c.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (favorite) Text("★", color = Lime)
            }
        }
    }
}
