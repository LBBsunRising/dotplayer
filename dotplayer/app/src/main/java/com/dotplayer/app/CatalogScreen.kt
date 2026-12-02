package com.dotplayer.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import com.dotplayer.demo.LibrarySource
import com.dotplayer.demo.LibrarySourcesDialog
import com.dotplayer.demo.LicenseDocument
import com.dotplayer.demo.resources.Res
import com.dotplayer.demo.resources.about_dotplayer
import com.dotplayer.demo.resources.diagnostics
import com.dotplayer.demo.resources.open_source_notices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private enum class CatalogPanel { Search, Sort, Stream, CreatePlaylist, Decode, Speed, Encoding, SubtitleSize, Tmdb, About, LibrarySources }
private const val sourceUrl = "https://code.videolan.org/videolan/libvlcjni"

@Composable
fun CatalogScreen(
    model: PlayerViewModel,
    home: (@Composable (CatalogActions) -> Unit)? = null,
) {
    val colors = cinema
    var panel by rememberSaveable { mutableStateOf<CatalogPanel?>(null) }
    var options by remember { mutableStateOf<MediaItem?>(null) }
    var playlistTarget by remember { mutableStateOf<MediaItem?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.openLocal(uri)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) model.addFolder(uri)
    }
    val filmFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) model.chooseFilmLibrary(uri)
    }
    val permissionPicker = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.refresh(force = true)
    }
    val diagnosticPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) model.exportDiagnostics(uri)
    }
    val openFile = {
        filePicker.launch(arrayOf("video/*", "audio/*", "application/octet-stream", "application/x-matroska", *isoMimeTypes.toTypedArray()))
    }
    val openFolder = { folderPicker.launch(null) }
    val requestLibrary: (MediaKind) -> Unit = { permissionPicker.launch(model.library.permissions(it)) }
    val chooseFilmFolder = { panel = CatalogPanel.LibrarySources }
    val backVisible = model.openedFolder != null || model.showFavorites || model.showHistory || model.playlist != null
    BackHandler(enabled = backVisible || model.page != Page.Home, onBack = model::back)

    Column(Modifier.fillMaxSize().background(colors.base)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        if (model.page != Page.Home || home == null) Row(
            Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 66.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (backVisible) GlyphButton("arrow_back", "返回", model::back)
            val title = model.openedFolder?.title ?: model.playlist?.name ?: when {
                model.showFavorites -> "收藏"
                model.showHistory -> "播放历史"
                else -> model.page.title
            }
            Text(title, fontSize = 27.sp, fontWeight = FontWeight.Bold, color = colors.text,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            GlyphButton("search", "搜索媒体", { panel = CatalogPanel.Search }, tint = colors.muted)
            GlyphButton("upload_file", "打开文件", openFile, background = colors.raised, border = colors.line)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columns = when {
                maxWidth >= 920.dp -> 4
                maxWidth >= 600.dp -> 3
                else -> 2
            }
            when (model.page) {
                Page.Home -> if (home != null) {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) {
                        home(CatalogActions(openFile, chooseFilmFolder, { panel = CatalogPanel.Stream }, { panel = CatalogPanel.Tmdb }))
                    }
                } else {
                    HomeScreen(model, columns, openFile, { panel = CatalogPanel.Stream }, { options = it },
                        chooseFilmFolder, { panel = CatalogPanel.Tmdb })
                }
                Page.Library -> LibraryScreen(
                    model, columns, requestLibrary, openFolder, { options = it }, { panel = CatalogPanel.Sort },
                    { playlistTarget = null; panel = CatalogPanel.CreatePlaylist },
                )
                Page.Folders -> FolderScreen(model, openFolder, { options = it })
                Page.Settings -> SettingsScreen(model, { diagnosticPicker.launch("dotplayer-diagnostics.txt") }) { panel = it }
            }
        }
        if (model.playback.media != null) OngoingPlayback(model)
        PlayerNavigation(model.page, model::navigate)
    }

    val dismiss = { panel = null }
    when (panel) {
        CatalogPanel.Search -> SearchSheet(model, dismiss)
        CatalogPanel.Sort -> PlayerSheet("排序", dismiss) {
            MediaSort.entries.forEach { sort -> SheetOption(sort.title, sort == model.sort) { model.sort = sort; dismiss() } }
        }
        CatalogPanel.Stream -> StreamSheet(model, dismiss)
        CatalogPanel.CreatePlaylist -> NewPlaylistSheet(model, playlistTarget, dismiss)
        CatalogPanel.About -> AboutSheet(dismiss)
        CatalogPanel.Tmdb -> TmdbSettingsSheet(model, dismiss)
        CatalogPanel.LibrarySources -> LibrarySourcesDialog(
            sources = remember(model.filmWall.roots) {
                model.filmWall.roots.map { root ->
                    val uri = Uri.parse(root.id)
                    LibrarySource(root.id, root.title, uri.smbLocation()?.displayAddress
                        ?: uri.lastPathSegment ?: root.title)
                }
            },
            accountHint = "允许访客读取时可留空",
            dismiss = dismiss,
            addLocal = {
                val initial = model.filmWall.roots.asReversed().map { Uri.parse(it.id) }
                    .firstOrNull { it.scheme == "content" }
                filmFolderPicker.launch(initial)
            },
            addSmb = model::addSmbLibrary,
            remove = model::removeFilmLibrary,
        )
        CatalogPanel.Decode -> PlayerSheet("解码方式", dismiss) {
            DecodeMode.entries.forEach { mode -> SheetOption(mode.title, model.settings.decode == mode) { model.chooseDecode(mode); dismiss() } }
        }
        CatalogPanel.Speed -> PlayerSheet("默认倍速", dismiss) {
            speedOptions.forEach { rate ->
                SheetOption("${rate}×", model.settings.rate == rate) { model.changeSetting(model.store.rateSetting, rate); dismiss() }
            }
        }
        CatalogPanel.Encoding -> PlayerSheet("字幕编码", dismiss) {
            listOf("UTF-8", "GB18030", "BIG5", "Windows-1252").forEach { encoding ->
                SheetOption(encoding, model.settings.encoding == encoding) { model.changeSetting(model.store.encodingSetting, encoding); dismiss() }
            }
        }
        CatalogPanel.SubtitleSize -> PlayerSheet("字幕字号", dismiss) {
            listOf("小" to 20, "中" to 16, "大" to 12, "超大" to 8).forEach { (label, size) ->
                SheetOption(label, model.settings.subtitleSize == size) { model.changeSetting(model.store.subtitleSizeSetting, size); dismiss() }
            }
        }
        null -> Unit
    }

    options?.let { item ->
        MediaActions(model, item, onDismiss = { options = null }, onCreatePlaylist = {
            options = null
            playlistTarget = item
            panel = CatalogPanel.CreatePlaylist
        })
    }
}

data class CatalogActions(
    val openFile: () -> Unit,
    val chooseFilmFolder: () -> Unit,
    val openStream: () -> Unit,
    val configureTmdb: () -> Unit,
)

@Composable
private fun HomeScreen(
    model: PlayerViewModel, columns: Int, onOpen: () -> Unit, onStream: () -> Unit, onOptions: (MediaItem) -> Unit,
    onFilmFolder: () -> Unit, onTmdb: () -> Unit,
) {
    var selectedFilm by rememberSaveable { mutableStateOf<String?>(null) }
    val last = model.history.firstOrNull { it.positionMs > 0 && it.media.kind == MediaKind.Video.name }
    val feature = last?.media?.toItem() ?: sampleMedia
    val position = model.lastPosition(feature)
    val recent = remember(model.shelf) { (model.shelf.videos + model.shelf.audio).sortedByDescending { it.addedAt }.take(8) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns + 1), modifier = Modifier.fillMaxSize(), contentPadding = ContentPadding,
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CatalogAction("upload_file", "打开文件", Modifier.weight(1f), onOpen)
                CatalogAction("desktop_windows", "打开网络流", Modifier.weight(1f), onStream)
            }
        }
        item(key = "film-wall", span = { GridItemSpan(maxLineSpan) }) {
            FilmWallHeader(model, onFilmFolder, onTmdb)
        }
        items(model.filmWall.items, key = { "wall-${it.group.id}" }) { film ->
            FilmWallCard(film, model) { selectedFilm = film.group.id }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            SectionHeading(if (position > 0) "继续观看" else "内置样片")
        }
        item(span = { GridItemSpan(maxLineSpan) }) { ContinueCard(feature, position, model) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            SectionHeading("最近添加", "查看媒体库") { model.navigate(Page.Library) }
        }
        if (recent.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyLibrary("媒体库暂无内容", "可在媒体库中授权扫描本地视频和音频。")
            }
        }
        items(recent, key = { "recent-${it.id}" }) { item -> MediaCard(item, model, onOptions = onOptions) }
        if (model.history.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionHeading("播放历史", "查看全部", model::openHistory) }
            items(model.history.take(4), key = { "history-${it.media.id}" }) { entry ->
                MediaCard(entry.media.toItem(), model, onOptions = onOptions)
            }
        }
        if (model.favorites.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionHeading("收藏", "查看全部", model::openFavorites) }
            items(model.favorites.take(4), key = { "favorite-${it.id}" }) { item -> MediaCard(item, model, onOptions = onOptions) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { SectionHeading("文件夹", "查看全部") { model.navigate(Page.Folders) } }
        items(model.folders.take(4), key = { "folder-${it.id}" }, span = { GridItemSpan(maxLineSpan) }) { folder ->
            FolderRow(folder) { model.enterFolder(folder) }
        }
    }
    model.filmWall.items.firstOrNull { it.group.id == selectedFilm }?.let { film ->
        FilmWallDetails(film, model) { selectedFilm = null }
    }
}

@Composable
private fun CatalogAction(glyph: String, title: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = cinema
    Row(
        modifier.clip(TileShape).border(1.dp, colors.line, TileShape).background(colors.surface)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        Glyph(glyph, colors.muted, 20.sp)
        Text(title, fontSize = 13.sp, color = colors.text)
    }
}

@Composable
private fun EmptyLibrary(title: String, explanation: String = "") {
    Column(Modifier.fillMaxWidth().background(cinema.surface, CardShape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, fontSize = 15.sp, color = cinema.text, fontWeight = FontWeight.SemiBold)
        if (explanation.isNotBlank()) Text(explanation, fontSize = 13.sp, lineHeight = 20.sp, color = cinema.muted)
    }
}

@Composable
private fun OngoingPlayback(model: PlayerViewModel) {
    val state = model.playback
    val media = state.media ?: return
    val colors = cinema
    HorizontalDivider(color = colors.line)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).background(colors.raised).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = model::revealPlayer),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Glyph("play_arrow", colors.accent, 20.sp, filled = true)
            Text(media.title, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
        }
        val playing = state.playing || state.status == PlaybackStatus.Opening
        GlyphButton(if (playing) "pause" else "play_arrow", if (playing) "暂停" else "播放", { model.service?.togglePlayback() })
        GlyphButton("close", "结束播放", { model.service?.endPlayback() }, tint = colors.muted)
    }
}

@Composable
private fun LibraryScreen(
    model: PlayerViewModel,
    columns: Int,
    onPermission: (MediaKind) -> Unit,
    onFolder: () -> Unit,
    onOptions: (MediaItem) -> Unit,
    onSort: () -> Unit,
    onCreatePlaylist: () -> Unit,
) {
    val groups = model.libraryTab == LibraryTab.Folders && !model.showFavorites && !model.showHistory
    val lists = model.libraryTab == LibraryTab.Playlists && !model.showFavorites && !model.showHistory
    val kind = if (model.libraryTab == LibraryTab.Audio) MediaKind.Audio else MediaKind.Video
    val ordinaryLibrary = !model.showFavorites && !model.showHistory && !groups && !lists
    val listMode = model.listView || lists || model.showHistory || groups
    val media = when {
        model.showFavorites -> model.favorites
        model.showHistory -> remember(model.history) { model.history.map { it.media.toItem() } }
        model.playlist != null -> model.playlistItems
        kind == MediaKind.Audio -> model.shelf.audio
        else -> model.shelf.videos
    }
    val sorted = if (model.playlist != null || model.showHistory) media
        else remember(media, model.sort) { model.sortItems(media) }
    val colors = cinema
    var selecting by remember(model.libraryTab, model.showFavorites, model.showHistory, model.playlist) { mutableStateOf(false) }
    var selected by remember(model.libraryTab, model.showFavorites, model.showHistory, model.playlist) { mutableStateOf(emptySet<String>()) }
    var deleteList by remember(model.playlist) { mutableStateOf(false) }
    val chosen = sorted.filter { it.id in selected }
    fun endSelection() {
        selected = emptySet()
        selecting = false
    }
    BackHandler(enabled = selecting, onBack = ::endSelection)

    LazyVerticalGrid(
        columns = GridCells.Fixed(if (listMode) 1 else columns), modifier = Modifier.fillMaxSize(),
        contentPadding = ContentPadding, verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!model.showFavorites && !model.showHistory && model.playlist == null) {
            item(span = { GridItemSpan(maxLineSpan) }) { LibraryTabs(model) }
        }
        if (groups) {
            item(span = { GridItemSpan(maxLineSpan) }) { CatalogAction("folder_open", "添加目录", onClick = onFolder) }
            items(model.folders, key = { it.id }) { folder -> FolderRow(folder) { model.enterFolder(folder) } }
        } else if (lists && model.playlist == null) {
            item(span = { GridItemSpan(maxLineSpan) }) { CatalogAction("queue_music", "新建播放列表", onClick = onCreatePlaylist) }
            items(model.playlists, key = { it.playlist.id }) { list ->
                OpenRow("queue_music", list.playlist.name, "${list.count} 项") { model.openPlaylist(list.playlist) }
            }
        } else {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (selecting) "已选 ${chosen.size} 项" else "${sorted.size} 项",
                        color = colors.muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    if (sorted.isNotEmpty()) {
                        GlyphButton(if (selecting) "close" else "check", if (selecting) "退出多选" else "多选", {
                            if (selecting) endSelection() else selecting = true
                        })
                    }
                    if (model.playlist != null) {
                        if (media.isNotEmpty()) TextButton(onClick = { model.playGroup(media) }) { Text("播放全部") }
                        GlyphButton("close", "删除播放列表", { deleteList = true })
                    } else {
                        GlyphButton(if (model.listView) "grid_view" else "view_list", if (model.listView) "网格视图" else "列表视图",
                            { model.listView = !model.listView }, border = colors.line)
                        GlyphButton("sort", "排序", onSort, border = colors.line)
                    }
                }
            }
            if (selecting) item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    TextButton(enabled = chosen.isNotEmpty(), onClick = { model.playGroup(chosen); endSelection() }) { Text("播放所选") }
                    TextButton(enabled = chosen.isNotEmpty(), onClick = { model.appendAll(chosen); endSelection() }) { Text("加入队列") }
                    TextButton(enabled = chosen.isNotEmpty(), onClick = { model.addFavorites(chosen); endSelection() }) { Text("收藏所选") }
                }
            }
            if (ordinaryLibrary && model.access(kind) != LibraryAccess.Full) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    val partial = model.access(kind) == LibraryAccess.Partial
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EmptyLibrary(if (partial) "显示已授权的视频" else "授权后显示设备媒体",
                            "也可以从右上角按文件单独打开。")
                        CatalogAction("movie", if (partial) "管理已选视频" else "授权扫描", onClick = { onPermission(kind) })
                    }
                }
            }
            if (ordinaryLibrary && model.scanning) {
                item(span = { GridItemSpan(maxLineSpan) }) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
            if (sorted.isEmpty() && !model.scanning) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    EmptyLibrary(if (model.showFavorites) "还没有收藏" else if (model.playlist != null) "列表为空" else "暂无媒体")
                }
            }
            items(sorted, key = { it.id }) { item ->
                if (selecting) {
                    val checked = item.id in selected
                    MediaCard(item, model, listMode, selected = checked) {
                        selected = if (checked) selected - item.id else selected + item.id
                    }
                } else MediaCard(item, model, listMode, onOptions)
            }
        }
    }
    val list = model.playlist
    if (deleteList && list != null) PlayerSheet("删除播放列表", { deleteList = false }) {
        Text("将删除「${list.name}」及其列表条目。", color = colors.muted, modifier = Modifier.padding(10.dp))
        SheetOption("确认删除", false) { deleteList = false; model.removePlaylist(list) }
    }
}

@Composable
private fun LibraryTabs(model: PlayerViewModel) {
    val colors = cinema
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(colors.surface).border(1.dp, colors.line, CircleShape)
        .padding(3.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        LibraryTab.entries.forEach { tab ->
            val selected = model.libraryTab == tab
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape)
                    .background(if (selected) colors.selection else Color.Transparent)
                    .selectable(selected, role = Role.Tab, onClick = { model.libraryTab = tab }),
                contentAlignment = Alignment.Center,
            ) {
                Text(tab.title, color = if (selected) colors.accent else colors.muted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun OpenRow(glyph: String, title: String, details: String = "", onClick: () -> Unit) {
    val colors = cinema
    Row(
        Modifier.fillMaxWidth().clip(CardShape).background(colors.surface).border(1.dp, colors.line, CardShape)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(Modifier.size(40.dp).background(colors.wash, TileShape), contentAlignment = Alignment.Center) {
            Glyph(glyph, colors.accent, 23.sp, filled = true)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (details.isNotBlank()) Text(details, color = colors.muted, fontSize = 12.sp)
        }
        Glyph("chevron_right", colors.muted, 20.sp)
    }
}

@Composable
private fun FolderRow(folder: MediaFolder, onClick: () -> Unit) = OpenRow("folder", folder.title, onClick = onClick)

@Composable
private fun FolderScreen(model: PlayerViewModel, onFolder: () -> Unit, onOptions: (MediaItem) -> Unit) {
    val current = model.openedFolder
    var remove by remember(current) { mutableStateOf(false) }
    LazyVerticalGrid(
        GridCells.Fixed(1), modifier = Modifier.fillMaxSize(), contentPadding = ContentPadding,
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (current == null) {
            item { CatalogAction("folder_open", "添加目录", onClick = onFolder) }
            if (model.folders.isEmpty()) item { EmptyLibrary("还没有授权目录", "选择需要浏览的本地目录。") }
            items(model.folders, key = { it.id }) { folder -> FolderRow(folder) { model.enterFolder(folder) } }
        } else {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(model.folderPath.joinToString(" / ") { it.title }, color = cinema.muted,
                        fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (model.folderContents.media.isNotEmpty()) TextButton(onClick = { model.playGroup(model.folderContents.media) }) { Text("播放全部") }
                    if (model.folderPath.size == 1) GlyphButton("close", "移除目录授权", { remove = true })
                }
            }
            val data = model.folderContents
            if (model.readingFolder) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (data.error != null) item { EmptyLibrary(data.error) }
            if (!model.readingFolder && data.error == null && data.children.isEmpty() && data.media.isEmpty()) {
                item { EmptyLibrary("这个目录没有媒体") }
            }
            items(data.children, key = { it.id }) { folder -> FolderRow(folder) { model.enterFolder(folder) } }
            items(data.media, key = { it.id }) { item -> MediaCard(item, model, list = true, onOptions = onOptions) }
        }
    }
    if (current != null && remove) {
        PlayerSheet("移除目录授权", { remove = false }) {
            Text("移除后可重新选择这个目录。", color = cinema.muted, modifier = Modifier.padding(10.dp))
            SheetOption("确认移除", false) { remove = false; model.removeFolder(current) }
        }
    }
}

@Composable
private fun SettingsScreen(model: PlayerViewModel, exportDiagnostics: () -> Unit, open: (CatalogPanel) -> Unit) {
    val colors = cinema
    val settings = model.settings
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ContentPadding)) {
        SectionHeading("主题")
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                val selected = settings.theme == mode
                Column(
                    Modifier.weight(1f).clip(CardShape).background(colors.surface)
                        .border(1.dp, if (selected) colors.accent else colors.line, CardShape)
                        .selectable(selected, role = Role.RadioButton, onClick = { model.chooseTheme(mode) }).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemePreview(mode)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(mode.title, color = colors.text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        if (selected) Glyph("check", colors.accent, 15.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        OpenRow("movie", "TMDB 影片资料", if (model.hasTmdbToken) "联网匹配已启用" else "导入配置或设置令牌") {
            open(CatalogPanel.Tmdb)
        }
        Spacer(Modifier.height(16.dp))
        SectionHeading("播放")
        Column(Modifier.fillMaxWidth().clip(CardShape).background(colors.surface).border(1.dp, colors.line, CardShape)) {
            PreferenceRow("play_arrow", "记住播放进度", "再次打开影片时从上次位置继续", settings.resume) { model.changeSetting(model.store.resumeSetting, it) }
            HorizontalDivider(color = colors.line)
            PreferenceRow("fullscreen", "自动隐藏控件", "播放中无操作 3 秒后隐藏", settings.autoHide) { model.changeSetting(model.store.hideSetting, it) }
            HorizontalDivider(color = colors.line)
            PreferenceRow("music_note", "后台播放", "离开应用后继续播放", settings.background) { model.changeSetting(model.store.backgroundSetting, it) }
            HorizontalDivider(color = colors.line)
            PreferenceRow("aspect_ratio", "画中画", "允许从播放页进入小窗", settings.pip) { model.changeSetting(model.store.pipSetting, it) }
            HorizontalDivider(color = colors.line)
            PreferenceRow("forward_10", "播放手势", "滑动调整进度、亮度和音量", settings.gestures) { model.changeSetting(model.store.gesturesSetting, it) }
            HorizontalDivider(color = colors.line)
            PreferenceRow("skip_next", "自动播放下一项", "按队列顺序继续", settings.autoNext) { model.changeSetting(model.store.nextSetting, it) }
        }
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OpenRow("settings", "解码方式", settings.decode.title) { open(CatalogPanel.Decode) }
            OpenRow("speed", "默认倍速", "${settings.rate}×") { open(CatalogPanel.Speed) }
            OpenRow("subtitles", "字幕编码", settings.encoding) { open(CatalogPanel.Encoding) }
            OpenRow("subtitles", "字幕字号", "应用于下一次打开的文本字幕") { open(CatalogPanel.SubtitleSize) }
        }
        Spacer(Modifier.height(12.dp))
        PreferenceRow("settings", stringResource(Res.string.diagnostics), "在本机记录播放事件和错误类型", settings.diagnostics) {
            model.changeSetting(model.store.diagnosticsSetting, it)
        }
        OpenRow("folder_open", "导出诊断日志", "保存到所选文件", exportDiagnostics)
        OpenRow("movie", stringResource(Res.string.about_dotplayer), stringResource(Res.string.open_source_notices)) { open(CatalogPanel.About) }
    }
}

@Composable
private fun SearchSheet(model: PlayerViewModel, dismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val requester = remember { FocusRequester() }
    val pool = remember(model.shelf, model.history, model.favorites, model.folderContents, model.playlistItems) {
        (model.shelf.videos + model.shelf.audio + model.history.map { it.media.toItem() } +
            model.favorites + model.folderContents.media + model.playlistItems + sampleMedia).distinctBy(MediaItem::id)
    }
    val search = query.trim()
    val results = remember(pool, search) {
        pool.asSequence().filter {
            it.title.contains(search, ignoreCase = true) || it.format.contains(search, ignoreCase = true)
        }.take(80).toList()
    }
    PlayerSheet("搜索媒体", dismiss) {
        OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth().focusRequester(requester),
            label = { Text("文件名或格式") }, leadingIcon = { Glyph("search", cinema.muted, 20.sp) })
        if (results.isEmpty()) Text("没有匹配的媒体。", color = cinema.muted, modifier = Modifier.padding(10.dp))
        results.forEach { item ->
            Row(Modifier.fillMaxWidth().clip(TileShape).clickable(role = Role.Button) { dismiss(); model.open(item) }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MediaThumbnail(item, model.lastPosition(item), model, Modifier.width(66.dp))
                MediaDetails(item, Modifier.weight(1f))
                Glyph("play_arrow", cinema.muted, 22.sp)
            }
        }
        LaunchedEffect(Unit) { requester.requestFocus() }
    }
}

@Composable
private fun StreamSheet(model: PlayerViewModel, dismiss: () -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    PlayerSheet("打开网络流", dismiss) {
        OutlinedTextField(
            address, { address = it; invalid = false }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("网络地址") }, placeholder = { Text("https:// 或 rtsp://") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), isError = invalid,
            supportingText = if (invalid) ({ Text("请输入包含主机名的 HTTP(S)、RTSP 或 RTMP 地址。") }) else null,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { if (model.openStream(address)) dismiss() else invalid = true }) { Text("播放") }
        }
        if (model.streams.isNotEmpty()) {
            SectionHeading("最近打开")
            model.streams.forEach { entry -> SheetOption(entry.address, false) { address = entry.address; invalid = false } }
            TextButton(onClick = model::clearStreams) { Text("清空网络流历史") }
        }
    }
}

@Composable
private fun NewPlaylistSheet(model: PlayerViewModel, startingItem: MediaItem?, dismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    PlayerSheet("新建播放列表", dismiss) {
        OutlinedTextField(name, { name = it.take(80) }, label = { Text("列表名称") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        TextButton(enabled = name.isNotBlank(), onClick = { model.createPlaylist(name, startingItem); dismiss() }) { Text("保存") }
    }
}

@Composable
private fun MediaActions(model: PlayerViewModel, item: MediaItem, onDismiss: () -> Unit, onCreatePlaylist: () -> Unit) {
    val list = model.playlist
    var saving by remember { mutableStateOf(false) }
    PlayerSheet(if (saving) "保存到播放列表" else item.title, onDismiss) {
        if (saving) {
            model.playlists.forEach { target ->
                SheetOption(target.playlist.name, false) { model.addToPlaylist(target.playlist, item); onDismiss() }
            }
            SheetOption("新建播放列表", false, onCreatePlaylist)
        } else {
            SheetOption("播放", false) { model.open(item); onDismiss() }
            SheetOption("加入队列", false) { model.append(item); onDismiss() }
            SheetOption("保存到播放列表", false) { saving = true }
            SheetOption(if (model.isFavorite(item)) "取消收藏" else "收藏", false) { model.toggleFavorite(item); onDismiss() }
            if (list != null) {
                SheetOption("上移", false) { model.movePlaylistMedia(item, -1); onDismiss() }
                SheetOption("下移", false) { model.movePlaylistMedia(item, 1); onDismiss() }
                SheetOption("从列表移除", false) { model.removePlaylistMedia(item); onDismiss() }
            }
        }
    }
}

@Composable
private fun AboutSheet(dismiss: () -> Unit) {
    val context = LocalContext.current
    var license by remember { mutableStateOf<LicenseDocument?>(null) }
    val licenseText by produceState("", license) {
        value = license?.text().orEmpty()
    }
    PlayerSheet(license?.title ?: stringResource(Res.string.about_dotplayer), dismiss) {
        if (license != null) {
            SheetOption("返回关于", false) { license = null }
            Text(licenseText, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(8.dp))
        } else {
            Text("dotplayer ${BuildConfig.VERSION_NAME}", fontWeight = FontWeight.Bold, modifier = Modifier.padding(9.dp))
            Text("libVLC ${BuildConfig.LIBVLC_VERSION}", color = cinema.muted, modifier = Modifier.padding(horizontal = 9.dp))
            listOf(LicenseDocument.Project, LicenseDocument.LibVlc, LicenseDocument.Inter, LicenseDocument.MaterialSymbols).forEach { document ->
                SheetOption(document.title, false) { license = document }
            }
            SheetOption("查看 VideoLAN 源码", false) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sourceUrl))) }
            }
            HorizontalDivider(color = cinema.line)
            Column(Modifier.padding(horizontal = 9.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Image(painterResource(R.drawable.tmdb_attribution), contentDescription = "TMDB",
                    modifier = Modifier.size(width = 105.dp, height = 14.dp).clickable(role = Role.Button) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, "https://www.themoviedb.org/".toUri())) }
                    })
                Text("This product uses the TMDB API but is not endorsed or certified by TMDB.",
                    color = cinema.muted, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
    }
}
