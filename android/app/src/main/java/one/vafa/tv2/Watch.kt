package one.vafa.tv2

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage

@Composable
fun Watch(channel: Channel, second: Channel?, player: Player, library: Library, pip: Boolean,
          full: Boolean, expand: () -> Unit, back: () -> Unit, next: (Int) -> Unit, replay: (Channel) -> Unit, multi: () -> Unit, picture: (() -> Unit)?) {
    val context = LocalContext.current
    var extra by remember { mutableStateOf<ExoPlayer?>(null) }
    var alternate by remember(second) { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LifecycleStartEffect(second) {
        val secondary = second?.let {
            nativePlayer(context).apply {
                volume = 0f
                trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(854, 480).build()
                setMediaItem(it.mediaItem())
                prepare()
                play()
            }
        }
        extra = secondary
        onStopOrDispose {
            secondary?.release()
            extra = null
        }
    }
    DisposableEffect(alternate, extra) {
        player.volume = if (alternate) 0f else 1f
        extra?.volume = if (alternate) 1f else 0f
        onDispose { player.volume = 1f }
    }
    LaunchedEffect(full, pip) { if (!full && !pip) first.requestFocus() }
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val other = extra
            if (other == null || second == null) Screen(channel, player, Modifier.fillMaxSize(), pip, full)
            else if (maxWidth > maxHeight) Row {
                Screen(channel, player, Modifier.weight(1f).fillMaxHeight(), pip, full)
                Screen(second, other, Modifier.weight(1f).fillMaxHeight(), pip, full)
            } else Column {
                Screen(channel, player, Modifier.weight(1f).fillMaxWidth(), pip, full)
                Screen(second, other, Modifier.weight(1f).fillMaxWidth(), pip, full)
            }
        }
        if (!pip && !full) {
            val previous = remember(channel, second, library.recent, library.directory) {
                library.playbackSection(channel).lastViewed(library.recent, channel, second)
            }
            val sound = if (alternate && second != null) second else channel
            Column(Modifier.fillMaxWidth().background(Ink).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (sound.radio) "RADIO" else "LIVE", color = Lime, fontSize = 12.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Text(sound.number.toString(), color = Muted, fontSize = 14.sp)
                    Text(sound.name, color = Color.White, fontSize = 20.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Action("Channels", modifier = Modifier.focusRequester(first), click = back) }
                    item { Action("Prev") { next(-1) } }
                    item { Action("Next") { next(1) } }
                    if (previous != null) item {
                        Action("Last viewed · ${previous.number} ${previous.name}") { replay(previous) }
                    }
                    item {
                        val saved = sound.id in library.favorites
                        Action(if (saved) "★ Saved" else "☆ Save", saved) { library.toggle(sound) }
                    }
                    if (!channel.radio) {
                        item { Action("Full screen", click = expand) }
                        item { Action(if (second == null) "Multi View" else "Single view", click = multi) }
                        if (second != null) item { Action("Switch audio") { alternate = !alternate } }
                        if (picture != null) item { Action("PiP", click = picture) }
                    }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun Screen(channel: Channel, player: Player, modifier: Modifier, pip: Boolean, full: Boolean) {
    var error by remember(channel) { mutableStateOf(player.playerError != null) }
    DisposableEffect(player, channel) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) { error = true }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) error = false }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { PlayerView(it).apply {
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                keepScreenOn = !channel.radio
            } },
            modifier = Modifier.fillMaxSize(),
            update = { it.player = player; it.useController = !pip && !full },
            onRelease = { it.player = null }
        )
        if (channel.radio) AsyncImage(channel.logo, channel.name, Modifier.fillMaxWidth(.65f).height(110.dp))
        if (error && !pip) Action("Stream unavailable · Retry") {
            error = false
            player.prepare()
            player.play()
        }
    }
}
