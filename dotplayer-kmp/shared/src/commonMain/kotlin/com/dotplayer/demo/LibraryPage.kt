package com.dotplayer.demo

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.dotplayer.demo.resources.Res
import com.dotplayer.demo.resources.mountain_still
import org.jetbrains.compose.resources.painterResource

private val heroShape = RoundedCornerShape(22.dp)
private val coverShape = RoundedCornerShape(14.dp)
private val artworkWhite = Color(0xFFF5F5F3)
private val artworkBlack = Color(0xFF141414)
private val artworkOutline = Color.White.copy(alpha = .12f)

@Composable
fun LibraryPage(state: DemoState, actions: WallActions, modifier: Modifier = Modifier) {
    val catalog = state.folder?.films.orEmpty()
    val grid = state.showingLibraryGrid
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 740.dp
        val inset = if (wide) 30.dp else 16.dp
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = inset).padding(top = if (wide) 18.dp else 10.dp, bottom = 8.dp)) {
                LibraryToolbar(state, actions, wide)
                if (state.folder != null) LibraryViewTabs(state, actions, grid)
            }
            if (grid && state.folder != null) {
                LibraryGrid(state, catalog, actions, wide, inset, Modifier.weight(1f))
            } else {
                LibraryOverview(state, catalog, actions, wide, inset, Modifier.weight(1f))
            }
        }
        state.detail?.let { detail ->
            val current = catalog.firstOrNull { it.id == detail.id } ?: detail
            FilmDetails(current, actions) { state.detail = null }
        }
        state.message?.let { message ->
            Snackbar(
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).widthIn(max = 540.dp),
                action = { TextButton(onClick = { state.message = null }) { Text("关闭") } },
            ) { Text(message) }
        }
    }
}

@Composable
private fun LibraryViewTabs(state: DemoState, actions: WallActions, grid: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        LibraryTab("首页", !grid, state::showLibraryHome)
        LibraryTab("全部媒体", grid) { state.showLibraryGrid() }
        Spacer(Modifier.weight(1f))
        TextButton(enabled = !state.readingFolder, onClick = actions.refresh) { Text("重新扫描", fontSize = 12.sp) }
    }
    HorizontalDivider(color = colors.outline.copy(alpha = .55f))
}

@Composable
private fun LibraryTab(title: String, selected: Boolean, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.selectable(selected, role = Role.Tab, onClick = click).heightIn(min = 41.dp).padding(horizontal = 11.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom,
    ) {
        Text(title, color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.width(24.dp).height(2.dp).background(if (selected) colors.primary else Color.Transparent, CircleShape))
    }
}

@Composable
private fun LibraryOverview(
    state: DemoState, catalog: List<Film>, actions: WallActions, wide: Boolean, inset: Dp, modifier: Modifier,
) {
    val bookmarks = state.watchProgress
    val watching = remember(catalog, bookmarks) { continuingItems(catalog, bookmarks) }
    val groups = remember(catalog) { catalog.groupBy(Film::kind) }
    val favorites = remember(catalog) { catalog.filter(Film::favorited) }
    val feature = remember(catalog) {
        catalog.firstOrNull { it.kind != "音频" && it.backdropUrl != null }
            ?: catalog.firstOrNull { it.kind != "音频" && it.posterUrl != null }
    }
    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(top = 10.dp, bottom = 25.dp),
        verticalArrangement = Arrangement.spacedBy(if (wide) 23.dp else 17.dp),
    ) {
        if (state.folder == null && !state.readingFolder) {
            item { Box(Modifier.padding(horizontal = inset)) { LibraryWelcome(wide, actions) } }
        }
        if (state.hasLibraryStatus()) {
            item { Box(Modifier.padding(horizontal = inset)) { LibraryStatus(state, actions) } }
        }
        if (watching.isNotEmpty()) {
            item(key = "continue-watching") { ContinueWatchingShelf(watching, wide, inset, actions) }
        } else if (feature != null) {
            item(key = "featured-film") {
                Box(Modifier.padding(horizontal = inset)) {
                    FeaturedFilm(feature, wide, actions) { state.detail = feature }
                }
            }
        }
        if (favorites.isNotEmpty()) {
            item(key = "favorites") { FilmShelf("收藏", favorites, wide, inset, actions, open = { state.detail = it }) }
        }
        for (kind in listOf("电影", "剧集", "音频")) {
            val films = groups[kind].orEmpty()
            if (films.isNotEmpty()) {
                item(key = kind) {
                    FilmShelf(kind, films, wide, inset, actions, { state.showLibraryGrid(kind) }) { state.detail = it }
                }
            }
        }
        if (state.folder != null && catalog.isEmpty() && !state.readingFolder) {
            item { Box(Modifier.padding(horizontal = inset)) { LibraryEmpty(false, actions.openFolder) } }
        }
    }
}

@Composable
private fun LibraryGrid(
    state: DemoState, catalog: List<Film>, actions: WallActions, wide: Boolean, inset: Dp, modifier: Modifier,
) {
    val query = state.search.trim()
    val filter = state.filter
    val visible = remember(catalog, query, filter) {
        catalog.filter { film ->
            (filter == "全部" || film.kind == filter) &&
                (query.isEmpty() ||
                    listOf(film.name, film.original, film.actors, film.director, film.creators).any {
                        it.contains(query, ignoreCase = true)
                    } || film.files.any { it.clip.title.contains(query, ignoreCase = true) })
        }
    }
    val kinds = remember(catalog) { listOf("全部", "电影", "剧集") + listOf("音频").filter { kind -> catalog.any { it.kind == kind } } }
    val showPosters = remember(visible) { visible.any { it.posterUrl != null } }
    val scroll = rememberLazyGridState()
    LaunchedEffect(query, filter) { scroll.scrollToItem(0) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (showPosters) {
            if (wide) 150.dp else 102.dp
        } else if (wide) 320.dp else 240.dp),
        modifier = modifier.fillMaxWidth(),
        state = scroll,
        contentPadding = PaddingValues(start = inset, end = inset, top = 10.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(if (wide) 16.dp else 9.dp),
        verticalArrangement = Arrangement.spacedBy(if (wide) 17.dp else 13.dp),
    ) {
        if (state.hasLibraryStatus()) item(span = { GridItemSpan(maxLineSpan) }) { LibraryStatus(state, actions) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            CollectionHeader(state, kinds, visible.size, catalog.isNotEmpty(), wide)
        }
        if (visible.isEmpty() && !state.readingFolder) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                val searching = query.isNotEmpty() || filter != "全部"
                LibraryEmpty(searching, if (searching) ({ state.showLibraryGrid() }) else actions.openFolder)
            }
        }
        items(visible, key = Film::id) { film ->
            if (showPosters) {
                LibraryCard(film, actions.poster, wide) { state.detail = film }
            } else {
                LocalMediaRow(film, { actions.play(film, 0) }) { state.detail = film }
            }
        }
    }
}

private fun DemoState.hasLibraryStatus(): Boolean =
    readingFolder || pendingMatches > 0 || wallIssue != null || (folder != null && !hasTmdbToken)

@Composable
private fun LibraryEmpty(searching: Boolean, action: () -> Unit) {
    Surface(shape = heroShape, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (searching) "没有找到匹配的影片" else "目录里没有可播放的文件",
                fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            TextButton(onClick = action) { Text(if (searching) "清除筛选" else "选择其他目录") }
        }
    }
}

@Composable
private fun LibraryToolbar(state: DemoState, actions: WallActions, wide: Boolean) {
    val colors = MaterialTheme.colorScheme
    val folder = state.folder
    var searchOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("影音墙", fontSize = if (wide) 34.sp else 26.sp, lineHeight = if (wide) 42.sp else 34.sp,
                fontWeight = FontWeight.Bold, color = colors.onSurface, maxLines = 1)
            if (folder != null) {
                Row(
                    Modifier.clip(CircleShape).background(colors.surface).clickable(
                        enabled = !state.readingFolder, onClickLabel = "选择影音库", role = Role.Button, onClick = actions.openFolder,
                    ).padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Glyph("folder_open", colors.onSurfaceVariant, 16)
                    Text(folder.name, Modifier.weight(1f, fill = false), color = colors.onSurfaceVariant,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("›", color = colors.onSurfaceVariant, fontSize = 16.sp)
                }
            }
        }
        if (folder != null) {
            if (wide) {
                FilmSearch(state, Modifier.width(224.dp))
            } else {
                IconAction(if (searchOpen) "close" else "search", if (searchOpen) "收起搜索" else "搜索影片") {
                    if (searchOpen) state.search = ""
                    searchOpen = !searchOpen
                }
            }
        }
        Surface(onClick = actions.openFile, shape = CircleShape, color = colors.secondaryContainer,
            contentColor = colors.onSecondaryContainer) {
            Row(Modifier.heightIn(min = 42.dp).padding(horizontal = if (wide) 14.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Glyph("upload_file", colors.onSecondaryContainer, 19)
                Text("打开文件", fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
        IconAction("desktop_windows", "打开网络流", click = actions.openStream)
    }
    if (!wide && folder != null && (searchOpen || state.search.isNotEmpty())) {
        Spacer(Modifier.height(9.dp))
        FilmSearch(state, Modifier.fillMaxWidth(), requestFocus = searchOpen)
    }
    if (actions.openHistory != null || actions.openFavorites != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            actions.openHistory?.let { TextButton(onClick = it) { Text("播放历史", fontSize = 12.sp) } }
            actions.openFavorites?.let { TextButton(onClick = it) { Text("收藏", fontSize = 12.sp) } }
        }
    }
}

@Composable
private fun FilmSearch(state: DemoState, modifier: Modifier, requestFocus: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(requestFocus) { if (requestFocus) focus.requestFocus() }
    BasicTextField(
        value = state.search,
        onValueChange = { state.search = it },
        modifier = modifier.focusRequester(focus).semantics { contentDescription = "搜索影片或演员" },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.onSurface),
        interactionSource = interaction,
        decorationBox = { field ->
            Row(
                Modifier.fillMaxWidth().clip(CircleShape).background(colors.surface)
                    .border(1.dp, if (focused) colors.onSurfaceVariant else colors.outline.copy(alpha = .58f), CircleShape)
                    .height(44.dp).padding(start = 13.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Glyph("search", colors.onSurfaceVariant, 18)
                Box(Modifier.weight(1f)) {
                    if (state.search.isEmpty()) Text("搜索影片或演员", color = colors.onSurfaceVariant,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
                if (state.search.isNotEmpty()) IconAction("close", "清除搜索") { state.search = "" }
            }
        },
    )
}

@Composable
private fun LibraryStatus(state: DemoState, actions: WallActions) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.readingFolder || state.pendingMatches > 0) {
            Text(if (state.readingFolder) "正在扫描目录" else "正在匹配资料 · ${state.pendingMatches} 项",
                color = colors.onSurfaceVariant, fontSize = 12.sp)
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).clip(CircleShape), trackColor = colors.secondaryContainer)
        }
        state.wallIssue?.let { Text(it, color = colors.onSurfaceVariant, fontSize = 13.sp) }
        if (state.folder != null && !state.hasTmdbToken && !state.readingFolder) {
            Surface(shape = coverShape, color = colors.surface) {
                Row(Modifier.fillMaxWidth().padding(start = 13.dp, end = 3.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("接入 TMDB 获取海报与演职员资料", Modifier.weight(1f), color = colors.onSurfaceVariant,
                        fontSize = 12.sp)
                    TextButton(onClick = actions.openTmdb) { Text("配置 TMDB", fontSize = 12.sp) }
                }
            }
        }
    }
}

@Composable
private fun CollectionHeader(
    state: DemoState, kinds: List<String>, count: Int, hasItems: Boolean, wide: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (state.search.isBlank()) "本地媒体" else "搜索结果", color = colors.onSurface,
                    fontSize = if (wide) 23.sp else 18.sp, fontWeight = FontWeight.Bold)
                if (hasItems) Text("$count 项", color = colors.onSurfaceVariant, fontSize = 12.sp, fontFamily = inter())
            }
            if (wide && hasItems) CollectionFilters(state, kinds)
        }
        if (!wide && hasItems) CollectionFilters(state, kinds)
    }
}

@Composable
private fun CollectionFilters(state: DemoState, kinds: List<String>) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.horizontalScroll(rememberScrollState()).clip(CircleShape).background(colors.surface).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        kinds.forEach { kind ->
            val selected = state.filter == kind
            Box(
                Modifier.clip(CircleShape).background(if (selected) colors.primary else Color.Transparent)
                    .selectable(selected, role = Role.Tab) { state.filter = kind }
                    .heightIn(min = 34.dp).padding(horizontal = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(kind, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) colors.onPrimary else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LibraryWelcome(wide: Boolean, actions: WallActions) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = if (wide) 346.dp else 264.dp).clip(heroShape)
            .background(artworkBlack).border(1.dp, artworkOutline, heroShape),
    ) {
        Image(painterResource(Res.drawable.mountain_still), null, Modifier.matchParentSize(),
            contentScale = ContentScale.Crop, alignment = Alignment.CenterEnd)
        HeroShade(Modifier.matchParentSize(), wide)
        Column(
            Modifier.align(Alignment.CenterStart).widthIn(max = 520.dp).padding(if (wide) 32.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Text("添加影音库", color = artworkWhite, fontSize = if (wide) 44.sp else 31.sp,
                fontWeight = FontWeight.Bold, lineHeight = if (wide) 53.sp else 38.sp)
            Text("选择存放电影和剧集的目录，自动整理海报和演职员资料。",
                color = artworkWhite.copy(alpha = .85f), fontSize = if (wide) 15.sp else 13.sp, lineHeight = 22.sp)
            HeroActions("folder_open", "选择影音库", actions.openFolder, "播放样片", actions.playSample)
        }
    }
}

@Composable
private fun FeaturedFilm(film: Film, wide: Boolean, actions: WallActions, details: () -> Unit) {
    val backdrop = remoteArtwork(film.backdropUrl, actions.poster)
    Box(Modifier.fillMaxWidth().heightIn(min = if (wide) 248.dp else 219.dp).clip(heroShape)
        .background(Brush.horizontalGradient(listOf(Color(0xFF181818), Color(0xFF303030))))
        .border(1.dp, artworkOutline, heroShape)) {
        if (backdrop != null) {
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                Image(
                    backdrop, null,
                    Modifier.fillMaxHeight().fillMaxWidth(if (wide) .77f else 1f)
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
                            val mask = Brush.horizontalGradient(0f to Color.Transparent, .32f to Color.Black, 1f to Color.Black)
                            onDrawWithContent {
                                drawContent()
                                drawRect(mask, blendMode = BlendMode.DstIn)
                            }
                        },
                    contentScale = ContentScale.Crop, alignment = Alignment.Center,
                )
            }
        } else if (film.posterUrl != null) {
            FilmPoster(
                film,
                Modifier.align(Alignment.CenterEnd).padding(end = if (wide) 37.dp else 14.dp)
                    .width(if (wide) 144.dp else 78.dp).aspectRatio(2f / 3f).clip(coverShape),
                actions.poster,
            )
        }
        HeroShade(Modifier.matchParentSize(), wide)
        Column(
            Modifier.align(Alignment.CenterStart).fillMaxWidth(if (wide) .58f else 1f).widthIn(max = 560.dp)
                .padding(if (wide) 32.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (wide) 10.dp else 6.dp),
        ) {
            val rating = film.rating.takeIf(String::isNotBlank)?.let { "${film.ratingSource} $it" }.orEmpty()
            val meta = listOf(film.year, film.kind, film.length, rating)
                .filter(String::isNotBlank).joinToString("  ·  ")
            if (meta.isNotBlank()) Text(meta, color = artworkWhite.copy(alpha = .82f),
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
            Text(film.name, color = artworkWhite, fontWeight = FontWeight.Bold, fontSize = if (wide) 42.sp else 28.sp,
                lineHeight = if (wide) 49.sp else 34.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (film.plot.isNotBlank()) {
                Text(film.plot, color = artworkWhite.copy(alpha = .84f), fontSize = if (wide) 14.sp else 12.sp,
                    lineHeight = if (wide) 22.sp else 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            HeroActions("play_arrow", "播放", { actions.play(film, 0) },
                if (film.kind == "剧集") "查看分集" else "影片详情", details)
        }
    }
}

@Composable
private fun HeroShade(modifier: Modifier, wide: Boolean) {
    Box(modifier.background(Brush.horizontalGradient(
        0f to Color(0xFA101010),
        (if (wide) .35f else .36f) to Color(0xDA101010),
        (if (wide) .70f else .82f) to Color(0x50101010),
        1f to Color(0x24101010),
    )))
    Box(modifier.background(Brush.verticalGradient(
        0f to Color(0x36101010), .51f to Color.Transparent, 1f to Color(0x8C101010),
    )))
}

@Composable
private fun HeroActions(icon: String, title: String, primary: () -> Unit, secondaryTitle: String, secondary: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = primary, shape = CircleShape, contentPadding = PaddingValues(horizontal = 14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = artworkWhite, contentColor = artworkBlack),
        ) {
            Glyph(icon, artworkBlack, 18)
            Spacer(Modifier.width(5.dp))
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        FilledTonalButton(
            onClick = secondary, shape = CircleShape, contentPadding = PaddingValues(horizontal = 13.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = Color(0xA8343434), contentColor = artworkWhite,
            ),
        ) { Text(secondaryTitle, fontSize = 13.sp, maxLines = 1) }
    }
}

@Composable
internal fun LibraryCard(film: Film, fetch: suspend (String) -> ImageBitmap?, wide: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val highlighted = hovered || focused
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).clickable(
            interactionSource = interaction, indication = null, role = Role.Button, onClick = open,
        ).background(if (highlighted) colors.surface else Color.Transparent),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(coverShape)) {
            FilmPoster(film, Modifier.matchParentSize(), fetch)
            Box(Modifier.matchParentSize().border(1.dp,
                if (highlighted) colors.onSurface.copy(alpha = .74f) else colors.onSurface.copy(alpha = .14f), coverShape))
            if (film.rating.isNotBlank()) {
                Text(film.rating, modifier = Modifier.align(Alignment.TopEnd).padding(7.dp)
                    .background(Color(0xCC121212), CircleShape).padding(horizontal = 7.dp, vertical = 3.dp),
                    color = artworkWhite, fontSize = 11.sp, fontFamily = inter())
            }
        }
        Column(Modifier.padding(horizontal = 2.dp).padding(bottom = 5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(film.name, fontWeight = FontWeight.SemiBold, fontSize = if (wide) 15.sp else 12.sp,
                color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOf(film.year.take(4), film.kind, if (film.kind == "剧集") "${film.files.size} 集" else "")
                .filter(String::isNotBlank).joinToString(" · ")
            Text(meta, color = colors.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun LocalMediaRow(film: Film, play: () -> Unit, details: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = details, shape = coverShape, color = colors.surface) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Box(Modifier.size(42.dp).background(colors.secondaryContainer, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center) {
                Glyph("movie", colors.onSurfaceVariant, 20)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(film.name, fontSize = 14.sp, color = colors.onSurface, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val meta = when {
                    film.kind == "剧集" -> "剧集 · ${film.files.size} 集"
                    else -> film.files.firstOrNull()?.clip?.title?.substringAfterLast('.', "")?.uppercase().orEmpty()
                }
                if (meta.isNotBlank()) Text(meta, color = colors.onSurfaceVariant, fontSize = 11.sp)
            }
            IconAction("play_arrow", "播放 ${film.name}", click = play)
        }
    }
}

@Composable
internal fun FilmPoster(film: Film, modifier: Modifier, fetch: suspend (String) -> ImageBitmap?) {
    val image = remoteArtwork(film.posterUrl, fetch)
    if (image != null) {
        Image(image, null, modifier, contentScale = ContentScale.Crop)
    } else {
        val colors = MaterialTheme.colorScheme
        Box(modifier.background(Brush.verticalGradient(listOf(colors.secondaryContainer, colors.surface))),
            contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Glyph("movie", colors.onSurfaceVariant, 26)
                val extension = film.files.firstOrNull()?.clip?.title?.substringAfterLast('.', "")?.uppercase().orEmpty()
                if (extension.isNotEmpty()) Text(extension, color = colors.onSurfaceVariant, fontSize = 10.sp, fontFamily = inter())
            }
        }
    }
}

@Composable
internal fun remoteArtwork(url: String?, fetch: suspend (String) -> ImageBitmap?): ImageBitmap? {
    return key(url) {
        val bitmap by produceState<ImageBitmap?>(null) { value = url?.let { fetch(it) } }
        bitmap
    }
}
