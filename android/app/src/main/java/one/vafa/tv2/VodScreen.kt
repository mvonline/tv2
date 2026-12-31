package one.vafa.tv2

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

private sealed interface VodEntry {
    val key: String
    val title: String
    val poster: String?
    val badge: String
    val subtitle: String

    data class Movie(val movie: VodMovie) : VodEntry {
        override val key get() = "m:${movie.url}"
        override val title get() = movie.title
        override val poster get() = movie.poster
        override val badge get() = "Movie"
        override val subtitle get() = movie.genres.take(2).joinToString(" · ").ifBlank { "Movie" }
    }

    data class Series(val series: VodSeries) : VodEntry {
        override val key get() = "s:${series.url}"
        override val title get() = series.title
        override val poster get() = series.poster
        override val badge get() = "${series.episodes.size} eps"
        override val subtitle get() = series.genres.take(2).joinToString(" · ").ifBlank { "Series" }
    }
}

@Composable
fun VodBrowser(
    vod: VodCatalog,
    query: String,
    wide: Boolean,
    contentFocus: FocusRequester,
    onFocusSidebar: () -> Unit,
    onPlay: (Channel) -> Unit,
    onOpenExternal: (String) -> Unit
) {
    var filter by rememberSaveable { mutableStateOf("all") }
    var selectedSeriesSlug by rememberSaveable { mutableStateOf<String?>(null) }

    val selectedSeries = remember(selectedSeriesSlug, vod.series) {
        selectedSeriesSlug?.let { slug -> vod.series.firstOrNull { it.slug == slug } }
    }

    if (selectedSeries != null) {
        BackHandler { selectedSeriesSlug = null }
        VodSeriesDetail(
            series = selectedSeries,
            wide = wide,
            contentFocus = contentFocus,
            onFocusSidebar = onFocusSidebar,
            onBack = { selectedSeriesSlug = null },
            onPlayEpisode = { ep ->
                val ch = ep.toPlayableChannel(selectedSeries)
                if (ch != null) onPlay(ch)
                else ep.fallbackUrl()?.let(onOpenExternal)
            }
        )
        return
    }

    val term = remember(query) { normalized(query) }
    val entries = remember(vod, filter, term) {
        val raw = buildList<VodEntry> {
            if (filter == "all" || filter == "series") {
                vod.series.asReversed().forEach { add(VodEntry.Series(it)) }
            }
            if (filter == "all" || filter == "movies") {
                vod.movies.asReversed().forEach { add(VodEntry.Movie(it)) }
            }
        }
        if (term.isEmpty()) raw else raw.filter { entry ->
            when (entry) {
                is VodEntry.Movie -> term in entry.movie.tokens
                is VodEntry.Series -> term in entry.series.tokens
            }
        }
    }

    val gridState = rememberLazyGridState()

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VodChip(
                "All (${vod.totalCount})",
                filter == "all",
                if (entries.isEmpty()) Modifier.focusRequester(contentFocus) else Modifier
            ) { filter = "all" }
            VodChip("Movies (${vod.movies.size})", filter == "movies") { filter = "movies" }
            VodChip(
                "Series (${vod.series.size})",
                filter == "series",
                Modifier.onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    if (wide && key.action == KeyEvent.ACTION_DOWN && key.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        onFocusSidebar()
                        true
                    } else false
                }
            ) { filter = "series" }
        }

        if (entries.isEmpty()) {
            Text(
                if (vod.isEmpty) "Movies & series catalog is not loaded yet." else "No movies or series found.",
                color = Muted
            )
        } else {
            LazyVerticalGrid(
                columns = if (wide) GridCells.Adaptive(148.dp) else GridCells.Fixed(2),
                state = gridState,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 18.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(entries, key = { _, e -> e.key }) { index, entry ->
                    val cardModifier = Modifier
                        .then(if (index == 0) Modifier.focusRequester(contentFocus) else Modifier)
                        .onPreviewKeyEvent { event ->
                            val key = event.nativeKeyEvent
                            if (!wide || key.action != KeyEvent.ACTION_DOWN || key.keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) {
                                return@onPreviewKeyEvent false
                            }
                            val cells = gridState.layoutInfo.visibleItemsInfo
                            val cell = cells.firstOrNull { it.key == entry.key } ?: return@onPreviewKeyEvent false
                            if (cells.any { it.row == cell.row && it.column > cell.column }) {
                                return@onPreviewKeyEvent false
                            }
                            onFocusSidebar()
                            true
                        }
                    VodPosterCard(entry, cardModifier) {
                        when (entry) {
                            is VodEntry.Movie -> {
                                val ch = entry.movie.toPlayableChannel()
                                if (ch != null) onPlay(ch)
                                else entry.movie.fallbackUrl()?.let(onOpenExternal)
                            }
                            is VodEntry.Series -> selectedSeriesSlug = entry.series.slug
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VodChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var hasFocus by remember { mutableStateOf(false) }
    val focused = hasFocus && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (focused) Color.White else if (selected) Lime else Panel,
        modifier = modifier
            .onFocusChanged { hasFocus = it.isFocused }
            .border(
                if (focused) 2.dp else 1.dp,
                if (focused) Lime else if (selected) Lime else Color.White.copy(alpha = 0.16f),
                shape
            )
    ) {
        Text(
            label,
            color = if (focused || selected) Ink else Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun VodPosterCard(entry: VodEntry, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var hasFocus by remember { mutableStateOf(false) }
    val focused = hasFocus && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    var failed by remember(entry.poster) { mutableStateOf(false) }

    Column(
        modifier
            .onFocusChanged { hasFocus = it.isFocused }
            .clickable(onClick = onClick)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.68f)
                .clip(Tile)
                .background(Panel)
                .then(if (focused) Modifier.border(3.dp, Lime, Tile) else Modifier)
        ) {
            if (failed || entry.poster == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        entry.title.take(2).uppercase(),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Black,
                        color = Muted
                    )
                }
            } else {
                AsyncImage(
                    model = entry.poster,
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onError = { failed = true }
                )
            }
            Text(
                entry.badge,
                color = Lime,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .background(Ink.copy(alpha = 0.86f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            entry.title,
            color = if (focused) Lime else Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            entry.subtitle,
            color = Muted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun VodSeriesDetail(
    series: VodSeries,
    wide: Boolean,
    contentFocus: FocusRequester,
    onFocusSidebar: () -> Unit,
    onBack: () -> Unit,
    onPlayEpisode: (VodEpisode) -> Unit
) {
    val seasons = remember(series.episodes) {
        series.episodes.map { it.season }.distinct().ifEmpty { listOf("Season 1") }
    }
    var selectedSeason by rememberSaveable(series.slug) { mutableStateOf(seasons.first()) }
    val seasonEpisodes = remember(series.episodes, selectedSeason) {
        series.episodes.filter { it.season == selectedSeason }
    }

    LaunchedEffect(series.slug) {
        runCatching { contentFocus.requestFocus() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                VodChip(
                    "← Back",
                    false,
                    if (seasonEpisodes.isEmpty()) Modifier.focusRequester(contentFocus) else Modifier,
                    onBack
                )
                Text(
                    series.title,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (!series.description.isNullOrBlank()) {
            item {
                Text(series.description, color = Muted, fontSize = 13.sp)
            }
        }

        if (seasons.size > 1) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(seasons) { s ->
                        VodChip(s, s == selectedSeason) { selectedSeason = s }
                    }
                }
            }
        }

        itemsIndexed(seasonEpisodes, key = { _, ep -> ep.url }) { index, ep ->
            val direct = ep.primaryDirectLink() != null
            var hasFocus by remember { mutableStateOf(false) }
            val focused = hasFocus && LocalInputModeManager.current.inputMode == InputMode.Keyboard
            Surface(
                onClick = { onPlayEpisode(ep) },
                shape = Tile,
                color = if (focused) Color.White.copy(alpha = 0.16f) else Panel,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (index == 0) Modifier.focusRequester(contentFocus) else Modifier)
                    .onFocusChanged { hasFocus = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        val key = event.nativeKeyEvent
                        if (wide && key.action == KeyEvent.ACTION_DOWN && key.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            onFocusSidebar()
                            true
                        } else false
                    }
                    .border(
                        if (focused) 2.dp else 1.dp,
                        if (focused) Lime else Color.White.copy(alpha = 0.12f),
                        Tile
                    )
            ) {
                Row(
                    Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!ep.poster.isNullOrBlank()) {
                        AsyncImage(
                            model = ep.poster,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 84.dp, height = 50.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            ep.title,
                            color = if (focused) Lime else Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            buildString {
                                append(ep.season)
                                if (!ep.episodeNumber.isNullOrBlank()) append(" · Ep ${ep.episodeNumber}")
                                append(if (direct) " · Direct" else " · External")
                            },
                            color = Muted,
                            fontSize = 12.sp
                        )
                    }
                    Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = Lime)
                }
            }
        }
    }
}
