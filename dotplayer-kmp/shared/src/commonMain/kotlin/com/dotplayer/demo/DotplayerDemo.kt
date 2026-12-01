package com.dotplayer.demo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dotplayer.demo.resources.*
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.painterResource

private val night = darkColorScheme(
    primary = Color(0xFFF4F4F2), onPrimary = Color(0xFF101010),
    background = Color(0xFF101010), surface = Color(0xFF191919), onSurface = Color(0xFFF5F5F3),
    onSurfaceVariant = Color(0xFFAAAAA8), outline = Color(0xFF373736),
    secondaryContainer = Color(0xFF292929), onSecondaryContainer = Color(0xFFF4F4F2),
)
private val day = lightColorScheme(
    primary = Color(0xFF171717), onPrimary = Color.White,
    background = Color(0xFFF6F6F3), surface = Color.White, onSurface = Color(0xFF161616),
    onSurfaceVariant = Color(0xFF585857), outline = Color(0xFFD5D5D0),
    secondaryContainer = Color(0xFFE8E8E5), onSecondaryContainer = Color(0xFF181818),
)
private val tile = RoundedCornerShape(12.dp)
private val panel = RoundedCornerShape(20.dp)

@Composable
fun DotplayerDemo(
    state: DemoState,
    player: DemoPlayer,
    wall: WallActions,
    openSubtitle: () -> Unit,
    onPlayback: (Clip, Playback) -> Unit,
    stopPlayback: () -> Unit,
    playClips: (List<Clip>, Int) -> Unit,
    persist: () -> Unit,
    modifier: Modifier = Modifier,
    fullScreen: (() -> Unit)? = null,
    isFullScreen: Boolean = false,
    settings: @Composable ColumnScope.() -> Unit = {},
    dialog: @Composable () -> Unit = {},
) {
    MaterialTheme(colorScheme = if (state.light) day else night) {
        val colors = MaterialTheme.colorScheme
        val active = state.currentClip
        if (active != null) {
            DemoPlaybackScreen(active, player, stopPlayback, fullScreen, isFullScreen, modifier,
                openSubtitle, { onPlayback(active, it) }, state.queue.toList(), playClips)
            dialog()
            return@MaterialTheme
        }

        BoxWithConstraints(modifier.fillMaxSize().background(colors.background)) {
            val desktop = maxWidth >= 850.dp
            val gutter = if (desktop) 32.dp else 16.dp
            Row(Modifier.fillMaxSize()) {
                if (desktop) DesktopRail(state)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    when (state.page) {
                        DemoPage.Library -> LibraryPage(state, wall, Modifier.weight(1f))
                        DemoPage.Recent -> Recent(state, gutter, playClips, persist)
                        DemoPage.Settings -> Settings(state, gutter, wall.openFolder, persist, settings)
                    }
                    if (!desktop) CompactNavigation(state)
                }
            }
            state.message?.takeIf { state.page != DemoPage.Library }?.let { text ->
                Snackbar(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(18.dp).widthIn(max = 540.dp),
                    action = { TextButton(onClick = { state.message = null }) { Text("关闭") } },
                ) { Text(text) }
            }
        }
        dialog()
    }
}

@Composable
private fun DesktopRail(state: DemoState) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxHeight().width(180.dp).background(colors.background)) {
        Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 25.dp)) {
            Row(
                Modifier.padding(start = 8.dp, bottom = 35.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Image(painterResource(Res.drawable.dotplayer_logo), null, Modifier.size(27.dp))
                Text("dotplayer", color = colors.onSurface, fontSize = 20.sp, fontFamily = inter())
            }
            DemoPage.entries.forEach { page ->
                val current = state.page == page
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 5.dp).clip(tile)
                        .background(if (current) colors.secondaryContainer else Color.Transparent)
                        .selectable(current, role = Role.Tab) { state.page = page }
                        .padding(horizontal = 11.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    val color = if (current) colors.onSurface else colors.onSurfaceVariant
                    Glyph(page.icon, color, 20)
                    Text(page.label, color = color, fontSize = 14.sp,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        VerticalDivider(color = colors.outline.copy(alpha = .58f))
    }
}

@Composable
private fun CompactNavigation(state: DemoState) {
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(color = colors.outline.copy(alpha = .65f))
    Row(Modifier.fillMaxWidth().background(colors.surface).padding(horizontal = 10.dp, vertical = 6.dp)) {
        DemoPage.entries.forEach { page ->
            val current = state.page == page
            val color = if (current) colors.onSurface else colors.onSurfaceVariant
            Column(
                Modifier.weight(1f).clip(tile)
                    .background(if (current) colors.secondaryContainer else Color.Transparent)
                    .clickable(role = Role.Tab) { state.page = page }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Glyph(page.icon, color, 22)
                Text(page.label, color = color, fontSize = 11.sp)
            }
        }
    }
}

@Composable
internal fun FilmDetails(film: Film, actions: WallActions, dismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var editing by remember(film.id) { mutableStateOf(false) }
    var imdb by remember(film.id) { mutableStateOf("") }
    var invalidImdb by remember(film.id) { mutableStateOf(false) }
    var linkError by remember(film.id) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val episodeInfo by produceState<Map<Pair<Int, Int>, EpisodeInfo>>(emptyMap(), film.id, film.tmdbId, film.files) {
        value = actions.episodes(film)
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val roomy = maxWidth >= 620.dp
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .65f)).clickable(
            interactionSource = null, indication = null, onClick = dismiss,
        ))
        Column(
            Modifier.padding(14.dp).widthIn(max = 678.dp).fillMaxWidth().heightIn(max = maxHeight - 34.dp)
                .clip(panel).background(colors.surface).border(1.dp, colors.outline, panel)
                .verticalScroll(rememberScrollState()).padding(if (roomy) 23.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(film.name, Modifier.weight(1f), color = colors.onSurface, fontWeight = FontWeight.Bold,
                    fontSize = if (roomy) 29.sp else 22.sp, lineHeight = 29.sp)
                IconAction("close", "关闭详情", click = dismiss)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                FilmPoster(film, Modifier.width(if (roomy) 128.dp else 87.dp).aspectRatio(2f / 3f).clip(tile), actions.poster)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (film.original.isNotBlank() && film.original != film.name) {
                        Text(film.original, color = colors.onSurfaceVariant, fontSize = 13.sp)
                    }
                    Text(listOf(film.year, film.kind, film.length).filter(String::isNotBlank).joinToString(" · "),
                        color = colors.onSurface, fontSize = 13.sp)
                    if (film.genre.isNotBlank()) Text(film.genre, color = colors.onSurfaceVariant, fontSize = 12.sp)
                    if (film.rating.isNotBlank()) {
                        Text("${film.ratingSource} ${film.rating}", color = colors.onSurface, fontFamily = inter(), fontSize = 13.sp)
                    }
                    DetailField("主创", film.creators)
                    DetailField("导演", film.director)
                    DetailField("演员", film.actors)
                }
            }
            DetailField("简介", film.plot)
            if (film.files.size == 1 && film.kind != "剧集") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { actions.play(film, 0); dismiss() }) {
                        Glyph("play_arrow", colors.onPrimary, 19)
                        Spacer(Modifier.width(5.dp))
                        Text("播放本地文件")
                    }
                    if (actions.favorite != null) {
                        TextButton(onClick = { actions.favorite.invoke(film) }) {
                            Text(if (film.favorited) "取消收藏" else "收藏")
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("本地文件", Modifier.weight(1f), color = colors.onSurface, fontWeight = FontWeight.SemiBold)
                    actions.favorite?.let { favorite ->
                        TextButton(onClick = { favorite(film) }) { Text(if (film.favorited) "取消收藏" else "收藏") }
                    }
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 248.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    itemsIndexed(film.files, key = { _, item -> item.clip.address.orEmpty() }) { index, item ->
                        val info = episodeInfo[(item.season ?: 1) to (item.episode ?: -1)]
                        Row(Modifier.fillMaxWidth().clip(tile).background(colors.background).clickable {
                            actions.play(film, index); dismiss()
                        }.padding(11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Glyph("play_arrow", colors.onSurface, 21)
                            Column {
                                Text(listOfNotNull(item.label, info?.title?.takeIf(String::isNotBlank)).joinToString(" · "), color = colors.onSurface, fontSize = 13.sp)
                                if (info != null && info.directors.isNotBlank()) Text("导演 · ${info.directors}",
                                    color = colors.onSurfaceVariant, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            if (film.kind != "音频") {
                if (editing) {
                    OutlinedTextField(
                        imdb, { imdb = it; invalidImdb = false }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("IMDb ID 或影片链接") }, isError = invalidImdb,
                        supportingText = if (invalidImdb) ({ Text("请输入有效的 IMDb ID。") }) else null,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = {
                            if (actions.match(film, imdb)) editing = false else invalidImdb = true
                        }) { Text("保存匹配") }
                        TextButton(onClick = { editing = false }) { Text("取消") }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = {
                            imdb = film.manualId ?: film.imdbId.orEmpty()
                            invalidImdb = false
                            editing = true
                        }) { Text("按 IMDb ID 匹配") }
                        if (film.manualId != null) TextButton(onClick = { actions.match(film, null) }) { Text("恢复自动匹配") }
                    }
                    film.imdbId?.let { id ->
                        TextButton(onClick = {
                            linkError = runCatching { uriHandler.openUri("https://www.imdb.com/title/$id/") }.isFailure
                        }) { Text("在 IMDb 查看") }
                    }
                    if (linkError) Text("无法打开 IMDb 网页。", color = colors.onSurfaceVariant, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun DetailField(label: String, value: String) {
    if (value.isNotBlank()) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 20.sp)
        }
    }
}

@Composable
private fun ColumnScope.Recent(state: DemoState, gutter: Dp, play: (List<Clip>, Int) -> Unit, persist: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(gutter),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PageHeading("最近播放")
        var tab by remember { mutableStateOf("历史") }
        var naming by remember { mutableStateOf(false) }
        var name by remember { mutableStateOf("") }
        var selected by remember { mutableStateOf(emptySet<Clip>()) }
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            listOf("历史", "收藏", "播放列表").forEach { label -> FilterChip(tab == label, { tab = label }, { Text(label) }) }
        }
        if (tab == "播放列表") {
            TextButton(onClick = { naming = true; name = ""; selected = emptySet() }) { Text("新建播放列表") }
            if (naming) {
                OutlinedTextField(name, { name = it }, label = { Text("列表名称") }, singleLine = true)
                (state.recent + state.favorites).distinct().forEach { clip ->
                    FilterChip(clip in selected, { selected = if (clip in selected) selected - clip else selected + clip },
                        { Text(clip.title, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                }
                Row {
                    TextButton(onClick = {
                        state.playlists.add(Playlist(name.trim(), selected.toList()))
                        persist()
                        naming = false
                    }, enabled = name.isNotBlank() && selected.isNotEmpty()) { Text("保存列表") }
                    TextButton(onClick = { naming = false }) { Text("取消") }
                }
            }
            state.playlists.forEach { list ->
                Row(Modifier.fillMaxWidth().clip(tile).background(colors.surface).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(list.name, Modifier.weight(1f), color = colors.onSurface, fontWeight = FontWeight.SemiBold)
                    Text("${list.clips.size} 项", color = colors.onSurfaceVariant, fontSize = 12.sp)
                    IconAction("play_arrow", "播放列表") { play(list.clips, 0) }
                    TextButton(onClick = { state.playlists.remove(list); persist() }) { Text("移除") }
                }
            }
            return@Column
        }
        val clips = if (tab == "历史") state.recent else state.favorites
        if (clips.isEmpty()) {
            EmptyPanel("还没有播放记录", "打开一个本地视频，或从影音墙播放样片。", "history")
        }
        clips.forEachIndexed { index, clip ->
            Row(
                Modifier.fillMaxWidth().clip(tile).background(colors.surface).clickable { play(clips.toList(), index) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Glyph("play_arrow", colors.onSurface, 23)
                Column(Modifier.weight(1f)) {
                    Text(clip.title, color = colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (clip.address == null) "内置样片" else if (isStream(clip.address)) "网络流" else "本地文件",
                        color = colors.onSurfaceVariant, fontSize = 12.sp)
                }
                TextButton(onClick = {
                    if (clip in state.favorites) state.favorites.remove(clip) else state.favorites.add(clip)
                    persist()
                }) { Text(if (clip in state.favorites) "取消收藏" else "收藏") }
            }
        }
    }
}

@Composable
private fun ColumnScope.Settings(
    state: DemoState, gutter: Dp, openFolder: () -> Unit, persist: () -> Unit,
    settings: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(gutter),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PageHeading("设置")
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().background(colors.surface, panel).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("主题", color = colors.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!state.light, { state.light = false; persist() }, { Text("深色") })
                FilterChip(state.light, { state.light = true; persist() }, { Text("浅色") })
            }
            HorizontalDivider(color = colors.outline.copy(alpha = .58f))
            Text("影音库", color = colors.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(state.folder?.name ?: "请选择目录", color = colors.onSurfaceVariant, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Action("folder_open", "选择目录", openFolder, !state.readingFolder)
            }
        }
        settings()
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().background(colors.surface, panel).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("dotplayer", color = colors.onSurface, fontSize = 17.sp, fontFamily = inter())
            Text("播放引擎 libVLC", color = colors.onSurfaceVariant, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Image(painterResource(Res.drawable.tmdb_attribution), "TMDB", Modifier.width(92.dp).height(12.dp))
            Text("This product uses the TMDB API but is not endorsed or certified by TMDB.",
                color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun EmptyPanel(title: String, hint: String, symbol: String) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surface, tile).padding(19.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Glyph(symbol, colors.onSurfaceVariant, 24)
        Text(title, color = colors.onSurface, fontWeight = FontWeight.SemiBold)
        Text(hint, color = colors.onSurfaceVariant, fontSize = 13.sp)
    }
}

@Composable
private fun PageHeading(title: String) {
    Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 29.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun Action(icon: String, title: String, click: () -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = click, modifier = modifier, enabled = enabled, shape = tile,
        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 7.dp)) {
        Glyph(icon, MaterialTheme.colorScheme.onSurfaceVariant, 18)
        Spacer(Modifier.width(5.dp))
        Text(title, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
internal fun IconAction(icon: String, label: String, tint: Color = MaterialTheme.colorScheme.onSurface, click: () -> Unit) {
    Box(Modifier.size(42.dp).clip(CircleShape).semantics { contentDescription = label }
        .clickable(role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
        Glyph(icon, tint, 23)
    }
}

@Composable
internal fun Glyph(icon: String, color: Color, size: Int) {
    if (icon == "history") {
        Canvas(Modifier.size(size.dp)) {
            val unit = this.size.minDimension
            val stroke = unit * .075f
            drawCircle(color, radius = unit * .35f, style = Stroke(stroke))
            drawLine(color, center, Offset(center.x, center.y - unit * .17f), stroke, StrokeCap.Round)
            drawLine(color, center, Offset(center.x + unit * .13f, center.y + unit * .09f), stroke, StrokeCap.Round)
        }
        return
    }
    Text(icon, modifier = Modifier.clearAndSetSemantics {}, color = color, fontSize = size.sp, lineHeight = size.sp, letterSpacing = 0.sp,
        fontFamily = FontFamily(Font(Res.font.symbols)), maxLines = 1)
}

@Composable
internal fun inter() = FontFamily(Font(Res.font.inter_semibold))
