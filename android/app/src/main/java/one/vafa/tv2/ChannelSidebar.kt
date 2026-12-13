package one.vafa.tv2

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable
fun ChannelSidebar(section: Section, current: Channel, second: Channel?,
                   close: () -> Unit, choose: (Channel) -> Unit) {
    val rows = remember(section, current, second) {
        section.rows.filter { it.playable && it.radio == current.radio && it.id != second?.id }
    }
    val start = rows.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val focus = remember { FocusRequester() }
    var opening by remember { mutableStateOf(true) }
    val shape = RoundedCornerShape(20.dp)
    val glass = remember { Brush.verticalGradient(listOf(Color(0xEC203136), Color(0xEF0C1118))) }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Box(Modifier.matchParentSize().focusProperties { canFocus = false }.clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = null, onClickLabel = "Dismiss channels", onClick = close
        ))
        Column(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(304.dp).padding(10.dp)
            .background(glass, shape).border(1.dp, Color.White.copy(alpha = .31f), shape)
            .padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(section.label, color = Color.White, fontWeight = FontWeight.Bold,
                    fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp))
                GlassButton("Close channels", close) { Icon(Icons.Default.Close, null, tint = it) }
            }
            Spacer(Modifier.height(6.dp))
            LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(rows, key = { it.id }) { channel ->
                    val active = channel.id == current.id
                    var focused by remember { mutableStateOf(false) }
                    val bg = if (focused) Color.White else if (active) Lime.copy(alpha = .16f) else Color.Transparent
                    Surface(onClick = { if (active) close() else choose(channel) },
                        color = bg, shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().then(if (active) Modifier.focusRequester(focus) else Modifier)
                            .onFocusChanged { focused = it.isFocused }) {
                        Row(Modifier.height(54.dp).padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(channel.number.toString(), color = if (focused) Color.DarkGray else Muted,
                                fontSize = 12.sp, modifier = Modifier.width(30.dp))
                            AsyncImage(channel.logo, null, Modifier.size(40.dp).background(Panel, Tile).padding(2.dp))
                            Text(channel.name, color = if (focused) Ink else if (active) Lime else Color.White,
                                fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                            if (active) Text("▶", color = if (focused) Ink else Lime, fontSize = 12.sp)
                        }
                    }
                    if (active && opening) LaunchedEffect(channel.id) { focus.requestFocus(); opening = false }
                }
            }
        }
    }
}
