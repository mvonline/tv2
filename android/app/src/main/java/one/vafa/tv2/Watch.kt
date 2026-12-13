package one.vafa.tv2

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Watch(channel: Channel, second: Channel?, player: Player, library: Library, pip: Boolean,
          controlsHidden: Boolean, hideControls: () -> Unit, channelList: Boolean, toggleChannels: () -> Unit, next: (Int) -> Unit, replay: (Channel) -> Unit, multi: () -> Unit, picture: (() -> Unit)?) {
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
    LaunchedEffect(controlsHidden, pip, channelList) { if (!controlsHidden && !pip && !channelList) first.requestFocus() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val other = extra
            if (other == null || second == null) Screen(channel, player, Modifier.fillMaxSize(), pip)
            else if (maxWidth > maxHeight) Row {
                Screen(channel, player, Modifier.weight(1f).fillMaxHeight(), pip)
                Screen(second, other, Modifier.weight(1f).fillMaxHeight(), pip)
            } else Column {
                Screen(channel, player, Modifier.weight(1f).fillMaxWidth(), pip)
                Screen(second, other, Modifier.weight(1f).fillMaxWidth(), pip)
            }
        }
        if (!pip && channelList) {
            ChannelSidebar(library.playbackSection(channel), channel, second, toggleChannels, replay)
        } else if (!pip && !controlsHidden) {
            val previous = remember(channel, second, library.recent, library.directory) {
                library.playbackSection(channel).lastViewed(library.recent, channel, second)
            }
            val sound = if (alternate && second != null) second else channel
            val shade = remember { Brush.verticalGradient(listOf(Color.Transparent, Color(0xB0000000), Color(0xDF000000))) }
            var playing by remember(player) { mutableStateOf(player.playWhenReady) }
            DisposableEffect(player) {
                val listener = object : Player.Listener {
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        playing = playWhenReady
                    }
                }
                player.addListener(listener)
                onDispose { player.removeListener(listener) }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(shade)
                .safeDrawingPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp, top = 36.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (sound.logo != null) AsyncImage(sound.logo, null, Modifier.size(38.dp))
                    Text(if (sound.radio) "RADIO" else "LIVE", color = Lime, fontSize = 12.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Text(sound.number.toString(), color = Muted, fontSize = 14.sp)
                    Text(sound.name, color = Color.White, fontSize = 20.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton("Channels", toggleChannels, Modifier.focusRequester(first)) { Icon(Icons.AutoMirrored.Filled.List, null, tint = it) }
                    GlassButton("Previous channel", { next(-1) }) { Icon(painterResource(R.drawable.ic_previous), null, tint = it) }
                    GlassButton(if (playing) "Pause" else "Play", {
                        player.playWhenReady = !playing
                        extra?.playWhenReady = player.playWhenReady
                    }) { tint ->
                        if (playing) Icon(painterResource(R.drawable.ic_pause), null, tint = tint)
                        else Icon(Icons.Default.PlayArrow, null, tint = tint)
                    }
                    GlassButton("Next channel", { next(1) }) { Icon(painterResource(R.drawable.ic_next), null, tint = it) }
                    if (previous != null) {
                        var failed by remember(previous.logo) { mutableStateOf(false) }
                        GlassButton("Last viewed · ${previous.number} ${previous.name}", { replay(previous) }) { tint ->
                            if (previous.logo == null || failed) Icon(painterResource(R.drawable.ic_history), null, tint = tint)
                            else AsyncImage(previous.logo, null, Modifier.size(34.dp), onError = { failed = true })
                        }
                    }
                    val saved = sound.id in library.favorites
                    GlassButton(if (saved) "Remove favorite" else "Save favorite", { library.toggle(sound) }, selected = saved) {
                        Icon(if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, tint = it)
                    }
                    if (!channel.radio) {
                        GlassButton("Hide controls", hideControls) { Icon(painterResource(R.drawable.ic_expand), null, tint = it) }
                        GlassButton(if (second == null) "Multi View" else "Single view", multi, selected = second != null) {
                            Icon(painterResource(R.drawable.ic_split), null, tint = it)
                        }
                        if (second != null) GlassButton("Switch audio", { alternate = !alternate }) {
                            Icon(painterResource(R.drawable.ic_sound), null, tint = it)
                        }
                        if (picture != null) GlassButton("Picture in picture", picture) {
                            Icon(painterResource(R.drawable.ic_pip), null, tint = it)
                        }
                    }
                }
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun Screen(channel: Channel, player: Player, modifier: Modifier, pip: Boolean) {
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
            update = { it.player = player; it.useController = false },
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
