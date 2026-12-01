package com.dotplayer.demo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal data class ContinuingItem(val film: Film, val fileIndex: Int, val progress: WatchProgress)

internal fun continuingItems(films: List<Film>, progress: List<WatchProgress>): List<ContinuingItem> {
    if (progress.isEmpty() || films.isEmpty()) return emptyList()
    val unfinished = progress.filter { it.positionMs > 0 && (it.durationMs <= 0 || it.positionMs < it.durationMs) }
    val addresses = unfinished.mapTo(hashSetOf(), WatchProgress::address)
    val files = buildMap {
        for (film in films) {
            film.files.forEachIndexed { index, file ->
                val address = file.clip.address
                if (address != null && address in addresses) put(address, film to index)
            }
        }
    }
    return unfinished.mapNotNull { mark ->
        files[mark.address]?.let { (film, index) -> ContinuingItem(film, index, mark) }
    }.distinctBy { it.film.id }
}

@Composable
internal fun ContinueWatchingShelf(items: List<ContinuingItem>, wide: Boolean, inset: Dp, actions: WallActions) {
    val scroll = rememberLazyListState()
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        ShelfHeading("继续观看", wide, inset, scroll)
        LazyRow(
            state = scroll,
            contentPadding = PaddingValues(horizontal = inset),
            horizontalArrangement = Arrangement.spacedBy(if (wide) 14.dp else 10.dp),
        ) {
            items(items, key = { it.progress.address }) { item ->
                ContinueCard(item, if (wide) 274.dp else 232.dp, actions.poster) {
                    actions.play(item.film, item.fileIndex)
                }
            }
        }
    }
}

@Composable
internal fun FilmShelf(
    title: String, films: List<Film>, wide: Boolean, inset: Dp, actions: WallActions,
    viewAll: (() -> Unit)? = null, open: (Film) -> Unit,
) {
    val scroll = rememberLazyListState()
    val showPosters = remember(films) { films.any { it.posterUrl != null } }
    val width = if (showPosters) {
        if (wide) 146.dp else 115.dp
    } else if (wide) 258.dp else 216.dp
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        ShelfHeading(title, wide, inset, scroll, viewAll)
        LazyRow(
            state = scroll,
            contentPadding = PaddingValues(horizontal = inset),
            horizontalArrangement = Arrangement.spacedBy(if (wide) 14.dp else 9.dp),
        ) {
            items(films, key = Film::id) { film ->
                Box(Modifier.width(width)) {
                    if (showPosters) {
                        LibraryCard(film, actions.poster, wide) { open(film) }
                    } else {
                        LocalMediaRow(film, { actions.play(film, 0) }) { open(film) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfHeading(
    title: String, wide: Boolean, inset: Dp, scroll: LazyListState, viewAll: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = inset),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(title, Modifier.weight(1f), color = colors.onSurface, maxLines = 1,
            fontSize = if (wide) 23.sp else 18.sp, fontWeight = FontWeight.Bold)
        if (viewAll != null) {
            TextButton(
                onClick = viewAll, modifier = Modifier.semantics { contentDescription = "查看全部$title" },
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text("查看全部", fontSize = 12.sp) }
        }
        if (scroll.canScrollForward || scroll.canScrollBackward) {
            for (direction in listOf(-1, 1)) {
                val enabled = if (direction < 0) scroll.canScrollBackward else scroll.canScrollForward
                val label = if (direction < 0) "向左浏览$title" else "向右浏览$title"
                val tint = colors.onSurface.copy(alpha = if (enabled) .86f else .30f)
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(colors.surface)
                        .semantics { contentDescription = label }.clickable(enabled = enabled, role = Role.Button) {
                            val page = (scroll.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
                            val last = (scroll.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                            val target = (scroll.firstVisibleItemIndex + page * direction).coerceIn(0, last)
                            scope.launch { scroll.animateScrollToItem(target) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(12.dp)) {
                        val tip = Offset(center.x + direction * size.width * .22f, center.y)
                        val edge = center.x - direction * size.width * .18f
                        drawLine(tint, Offset(edge, size.height * .14f), tip, 1.6.dp.toPx(), StrokeCap.Round)
                        drawLine(tint, tip, Offset(edge, size.height * .86f), 1.6.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueCard(item: ContinuingItem, width: Dp, fetch: suspend (String) -> ImageBitmap?, play: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val film = item.film
    val file = film.files[item.fileIndex]
    val progress = item.progress
    val hasLength = progress.durationMs > 0
    val subline = if (hasLength) "剩余 ${watchTime(progress.durationMs - progress.positionMs)}"
        else "已看 ${watchTime(progress.positionMs)}"
    val image = remoteArtwork(film.backdropUrl ?: film.posterUrl, fetch)
    Surface(
        onClick = play, modifier = Modifier.width(width).border(1.dp, colors.outline.copy(alpha = .60f), shape),
        shape = shape, color = colors.surface,
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF222222))) {
                if (image != null) {
                    Image(image, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
                        alignment = if (film.backdropUrl != null) Alignment.Center else Alignment.TopCenter)
                } else {
                    Box(Modifier.align(Alignment.Center)) { Glyph("movie", Color(0xFFAAAAAA), 29) }
                }
                if (hasLength) {
                    val fraction = (progress.positionMs.toDouble() / progress.durationMs).toFloat().coerceIn(0f, 1f)
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x44000000)))))
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                        color = Color(0xFFF5F5F3), trackColor = Color(0x72EEEEEE),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 11.dp, end = 9.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(film.name, color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        overflow = TextOverflow.Ellipsis, maxLines = 1)
                    val text = if (file.episode != null) "${file.label} · $subline" else subline
                    Text(text, color = colors.onSurfaceVariant, fontSize = 11.sp, overflow = TextOverflow.Ellipsis, maxLines = 1)
                }
                Box(Modifier.size(30.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                    Glyph("play_arrow", colors.onPrimary, 19)
                }
            }
        }
    }
}

private fun watchTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1_000
    val minute = ((seconds / 60) % 60).toString().padStart(2, '0')
    val part = (seconds % 60).toString().padStart(2, '0')
    return if (seconds >= 3_600) "${seconds / 3_600}:$minute:$part" else "${seconds / 60}:$part"
}
