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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.platform.LocalConfiguration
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
    private var lookup: kotlinx.coroutines.Job? = null
    private var returnChannel: String? = null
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
                                Browse(library, adding, current?.id, returnChannel, { returnChannel = null }, { editing = it },
                                    { digits = ""; if (adding) adding = false else settings = true }, ::select) { message = "Channels synced" }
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
            active = c
            play(c)
        }
        library.watched(c)
    }

    private fun closePlayer() {
        returnChannel = active?.id
        digits = ""
        second = null
        active = null
        controller?.apply { stop(); clearMediaItems() }
    }

    private fun step(delta: Int) {
        val list = library.channels
        val index = list.indexOfFirst { it.id == active?.id }
        for (i in 1..list.size) {
            val c = list[Math.floorMod(index + i * delta, list.size)]
            if (c.playable && c.radio == active?.radio && c != second) { select(c); return }
        }
    }

    private fun tune() {
        val number = digits.toIntOrNull()
        digits = ""
        if (number == null || number <= 0) { message = "Unknown channel"; return }
        lookupAndPlay { it.channels.getOrNull(number - 1)?.takeIf { c -> c.url != null } }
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
                Action("Test & save", true) { library.load(address, onSaved = exit) }
                Action("Default") { address = DEFAULT_SERVER; library.error = null }
            }
            Action("Cancel") { library.error = null; exit() }
        }
    }
}

@Composable
private fun Browse(library: Library, adding: Boolean, current: String?,
                   returnChannel: String?, restored: () -> Unit, edit: (Boolean) -> Unit,
                   settings: () -> Unit, select: (Channel) -> Unit, messageSynced: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf("All") }
    val directory = library.directory
    val menu = remember(directory, library.favorites, library.recent, current, adding) {
        val sections = listOf(
            Section("All", "All channels", directory.channels),
            Section("Favorites", "Favorites", directory.channels.filter { it.id in library.favorites }),
            Section("Recent", "Recent", library.recent.mapNotNull(directory.byId::get))
        ) + directory.sections
        if (!adding) sections else sections.map { section ->
            section.copy(rows = section.rows.filter { it.playable && !it.radio && it.id != current })
        }
    }
    val selected = menu.find { it.key == tab } ?: menu.first()
    val visible = remember(selected, query) { localSearch(selected.rows, query) }
    val focusManager = LocalFocusManager.current
    val grid = rememberLazyGridState()
    LaunchedEffect(grid) { snapshotFlow { query to tab }.drop(1).collect { grid.scrollToItem(0) } }
    DisposableEffect(Unit) { onDispose { edit(false) } }
    val searchField = remember { FocusRequester() }
    var searching by rememberSaveable { mutableStateOf(false) }
    var focusSearch by remember { mutableStateOf(false) }
    val rail = androidx.compose.foundation.lazy.rememberLazyListState()
    val categoryFocus = remember { FocusRequester() }
    var lastCard by rememberSaveable { mutableStateOf<String?>(null) }
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    // A non-null target keeps focus in the grid until its lazy item is on screen.
    // The empty string selects the first card when opening a category.
    var pending by remember { mutableStateOf<String?>(returnChannel ?: lastCard ?: "") }
    val target = remember(pending, visible) {
        pending?.let { id -> visible.firstOrNull { it.id == id } ?: visible.firstOrNull() }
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
        if (grid.layoutInfo.visibleItemsInfo.none { it.key == target.id }) {
            grid.scrollToItem(visible.indexOf(target))
        }
    }
    BackHandler(searching || tab != "All") {
        if (searching) closeSearch() else { tab = "All"; pending = lastCard ?: "" }
    }
    val sidebar: @Composable () -> Unit = {
        Column(Modifier.width(196.dp).fillMaxHeight().background(Color(0xFF101722)).padding(10.dp)) {
            Text("TV2", color = Lime, fontWeight = FontWeight.Black, fontSize = 25.sp,
                modifier = Modifier.padding(start = 10.dp, bottom = 10.dp))
            LazyColumn(Modifier.weight(1f).onPreviewKeyEvent { event ->
                val key = event.nativeKeyEvent
                if (wide && key.action == KeyEvent.ACTION_DOWN && key.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && visible.isNotEmpty()) {
                    pending = lastCard ?: ""
                    true
                } else false
            }, state = rail, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(menu, key = { it.key }) { section ->
                    MenuItem(section, selected.key == section.key, categoryFocus) {
                        tab = section.key
                        query = ""
                        searching = false
                        focusSearch = false
                        scope.launch {
                            if (!wide) drawer.close()
                            pending = ""
                        }
                    }
                }
            }
            HorizontalDivider(color = Panel)
            val stamp = library.lastSync
            val time = remember(stamp) {
                if (stamp == 0L) "Not synced yet" else "Synced " +
                    java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(stamp))
            }
            Text(time, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
            Action(if (adding) "Cancel" else "Settings", modifier = Modifier.fillMaxWidth(), click = settings)
        }
    }
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (adding) "Add screen" else selected.label, color = Color.White,
                        fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${visible.size} channels", color = Muted, fontSize = 12.sp)
                }
                Action(if (library.busy) "Syncing…" else "Sync") {
                    if (!library.busy) library.load(library.server) { messageSynced() }
                }
                var iconFocus by remember { mutableStateOf(false) }
                IconButton(onClick = {
                    if (searching) closeSearch() else {
                        pending = null
                        searching = true
                        focusSearch = true
                    }
                }, modifier = Modifier.onFocusChanged { iconFocus = it.isFocused }
                    .background(if (iconFocus) Lime else Panel, Tile)) {
                    Icon(if (searching) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = if (searching) "Close search" else "Search",
                        tint = if (iconFocus) Ink else Color.White)
                }
                if (!wide) Action("☰") {
                    focusManager.clearFocus()
                    scope.launch { drawer.open() }
                }
            }
            if (searching) {
                LaunchedEffect(focusSearch) {
                    if (focusSearch) { searchField.requestFocus(); focusSearch = false }
                }
                OutlinedTextField(query, { query = it }, singleLine = true,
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
                    trailingIcon = if (query.isEmpty()) null else {{ TextButton(onClick = { query = "" }) { Text("Clear") } }})
            }
            if (library.busy && directory.channels.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            library.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            if (!library.busy && visible.isEmpty()) Text(when {
                query.isNotEmpty() -> "No channels found."
                tab == "Favorites" -> "Use the star in the player to save a channel."
                tab == "Recent" -> "Channels you play will appear here."
                else -> "No channels found."
            }, color = Muted)
            LazyVerticalGrid(GridCells.Adaptive(140.dp), state = grid,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(visible, key = { it.id }) { channel ->
                    val requester = remember { FocusRequester() }
                    val card = Modifier.focusRequester(requester).onFocusChanged {
                        if (it.isFocused) lastCard = channel.id
                    }.onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        if (!wide || key.action != KeyEvent.ACTION_DOWN || key.keyCode != KeyEvent.KEYCODE_DPAD_RIGHT)
                            return@onPreviewKeyEvent false
                        val cells = grid.layoutInfo.visibleItemsInfo
                        val cell = cells.firstOrNull { it.key == channel.id } ?: return@onPreviewKeyEvent false
                        if (cells.any { it.row == cell.row && it.column > cell.column }) return@onPreviewKeyEvent false
                        scope.launch {
                            if (rail.layoutInfo.visibleItemsInfo.none { it.key == selected.key })
                                rail.scrollToItem(menu.indexOf(selected))
                            withFrameNanos { }
                            categoryFocus.requestFocus()
                        }
                        true
                    }
                    StationCard(channel, channel.id in library.favorites, card) { select(channel) }
                    if (target?.id == channel.id) {
                        LaunchedEffect(channel.id, pending) {
                            snapshotFlow { grid.layoutInfo.visibleItemsInfo.any { it.key == channel.id } }.first { it }
                            withFrameNanos { }
                            if (target.id == channel.id) {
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
    CompositionLocalProvider(LocalLayoutDirection provides if (wide) LayoutDirection.Ltr else LayoutDirection.Rtl) {
        if (wide) Row { Box(Modifier.weight(1f)) { content() }; sidebar() }
        else ModalNavigationDrawer(drawerState = drawer, drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Ink, modifier = Modifier.width(196.dp)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { sidebar() }
            }
        }) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { content() }
        }
    }
}

@Composable
private fun MenuItem(section: Section, active: Boolean, requester: FocusRequester, choose: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    Surface(onClick = choose, shape = Tile, color = if (active) Lime else Color.Transparent,
        modifier = Modifier.fillMaxWidth().then(if (active) Modifier.focusRequester(requester) else Modifier).onFocusChanged { focus = it.isFocused }
            .border(2.dp, if (focus) Color.White else Color.Transparent, Tile)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(section.label, color = if (active) Ink else Color.White, modifier = Modifier.weight(1f),
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(section.rows.size.toString(), color = if (active) Ink else Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun StationCard(c: Channel, favorite: Boolean, card: Modifier, select: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    var failed by remember(c.logo) { mutableStateOf(false) }
    Surface(onClick = select, shape = Tile, color = if (focused) Color(0xFF253432) else Panel,
        modifier = card.onFocusChanged { focused = it.isFocused }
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
