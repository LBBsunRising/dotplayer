package com.dotplayer.app

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dotplayer.demo.SmbLocation
import com.dotplayer.demo.SmbLogin
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException

class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as DotplayerApp
    val library = app.library
    val store = app.store
    val tmdb = app.tmdb

    var page by mutableStateOf(Page.Home)
        private set
    var libraryTab by mutableStateOf(LibraryTab.Video)
    var listView by mutableStateOf(false)
    var sort by mutableStateOf(MediaSort.Recent)
    var showFavorites by mutableStateOf(false)
        private set
    var showHistory by mutableStateOf(false)
        private set
    var playlist by mutableStateOf<Playlist?>(null)
        private set
    var playlistItems by mutableStateOf<List<MediaItem>>(emptyList())
        private set
    var playlists by mutableStateOf<List<PlaylistInfo>>(emptyList())
        private set
    var favorites by mutableStateOf<List<MediaItem>>(emptyList())
        private set
    var history by mutableStateOf<List<RecentMedia>>(emptyList())
        private set
    var folders by mutableStateOf<List<MediaFolder>>(emptyList())
        private set
    var streams by mutableStateOf<List<StreamEntry>>(emptyList())
        private set

    var shelf by mutableStateOf(LibrarySnapshot())
        private set
    var videoAccess by mutableStateOf(library.access(MediaKind.Video))
        private set
    var audioAccess by mutableStateOf(library.access(MediaKind.Audio))
        private set
    var scanning by mutableStateOf(false)
        private set
    var folderPath by mutableStateOf<List<MediaFolder>>(emptyList())
        private set
    val openedFolder: MediaFolder? get() = folderPath.lastOrNull()
    var folderContents by mutableStateOf(FolderSnapshot())
        private set
    var readingFolder by mutableStateOf(false)
        private set
    var filmWall by mutableStateOf(FilmWallState())
        private set
    var hasTmdbToken by mutableStateOf(false)
        private set
    var canRestoreTmdbDefault by mutableStateOf(false)
        private set

    var settings by mutableStateOf(PlayerSettings())
        private set
    var playback by mutableStateOf(PlaybackState())
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var viewingPlayer by mutableStateOf(false)
        private set
    var pip by mutableStateOf(false)
        private set
    var service by mutableStateOf<PlaybackService?>(null)
        private set
    val controller: PlaybackController? get() = service?.controller
    private var playbackObserver: Job? = null
    private var positionObserver: Job? = null
    private var scanJob: Job? = null
    private val mediaScan = Mutex()
    private var loadedMediaAccess: Pair<LibraryAccess, LibraryAccess>? = null
    private var folderJob: Job? = null
    private var filmJob: Job? = null
    private var filmSettings = FilmLibrarySettings()
    private var playlistJob: Job? = null
    private var requestJob: Job? = null
    private var pendingPlayback: Pair<List<MediaItem>, Int>? = null

    init {
        loadData()
    }

    @OptIn(FlowPreview::class)
    private fun loadData() {
        viewModelScope.launch {
            store.settings.collect {
                settings = it
                app.diagnostics.enabled = it.diagnostics
            }
        }
        viewModelScope.launch { store.recent.collect { history = it } }
        viewModelScope.launch { store.favorites.collect { favorites = it } }
        viewModelScope.launch { store.folders.collect { folders = it } }
        viewModelScope.launch { store.playlists.collect { playlists = it } }
        viewModelScope.launch { store.streams.collect { streams = it } }
        viewModelScope.launch {
            store.filmLibrarySettings.collect { config ->
                filmSettings = config
                hasTmdbToken = config.tmdbToken.isNotBlank()
                canRestoreTmdbDefault = config.canRestoreDefault
                refreshFilmWall()
            }
        }
        viewModelScope.launch { library.changes.debounce(450).collect { refresh(force = true) } }
    }

    fun bind(owner: PlaybackService) {
        if (service === owner) return
        playbackObserver?.cancel()
        positionObserver?.cancel()
        service = owner
        playback = owner.controller.state.value
        positionMs = owner.controller.position.value
        playbackObserver = viewModelScope.launch {
            owner.controller.state.collect {
                playback = it
                if (it.media == null && pendingPlayback == null) viewingPlayer = false
            }
        }
        positionObserver = viewModelScope.launch { owner.controller.position.collect { positionMs = it } }
        pendingPlayback?.let { (items, index) ->
            pendingPlayback = null
            viewingPlayer = true
            owner.play(items, index)
        }
    }

    fun disconnect() {
        playbackObserver?.cancel()
        positionObserver?.cancel()
        service = null
        playback = PlaybackState()
    }

    fun refresh(force: Boolean = false) {
        val videos = library.access(MediaKind.Video)
        val audio = library.access(MediaKind.Audio)
        val access = videos to audio
        val changed = access != (videoAccess to audioAccess)
        if (!force && !changed && videos != LibraryAccess.Partial &&
            (scanJob?.isActive == true || loadedMediaAccess == access)) return
        if (changed) {
            library.clearThumbnails()
            shelf = shelf.copy(
                videos = shelf.videos.takeIf { videoAccess == videos }.orEmpty(),
                audio = shelf.audio.takeIf { audioAccess == audio }.orEmpty(),
            )
        }
        videoAccess = videos
        audioAccess = audio
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            mediaScan.withLock {
                scanning = true
                try {
                    shelf = library.scan()
                    loadedMediaAccess = access
                } finally {
                    scanning = false
                }
            }
        }
    }

    fun access(kind: MediaKind) = if (kind == MediaKind.Audio) audioAccess else videoAccess

    fun navigate(destination: Page) {
        page = destination
        folderPath = emptyList()
        showFavorites = false
        showHistory = false
        playlist = null
        playlistJob?.cancel()
        folderJob?.cancel()
    }

    fun back() {
        when {
            folderPath.size > 1 -> {
                folderPath = folderPath.dropLast(1)
                loadFolder()
            }
            folderPath.isNotEmpty() -> navigate(Page.Folders)
            showFavorites || showHistory || playlist != null -> navigate(Page.Library)
            else -> navigate(Page.Home)
        }
    }

    fun openFavorites() {
        navigate(Page.Library)
        showFavorites = true
    }

    fun openHistory() {
        navigate(Page.Library)
        showHistory = true
    }

    fun enterFolder(folder: MediaFolder) {
        page = Page.Folders
        folderPath = if (folder.id == folder.treeId) listOf(folder) else folderPath + folder
        loadFolder()
    }

    private fun loadFolder() {
        folderJob?.cancel()
        val folder = openedFolder ?: return
        folderContents = FolderSnapshot()
        folderJob = viewModelScope.launch {
            readingFolder = true
            try {
                folderContents = library.browse(folder)
            } finally {
                readingFolder = false
            }
        }
    }

    fun addFolder(uri: Uri) {
        viewModelScope.launch {
            val folder = saveAuthorizedFolder(uri) ?: return@launch
            navigate(Page.Folders)
            enterFolder(folder)
        }
    }

    private suspend fun saveAuthorizedFolder(uri: Uri): MediaFolder? {
        if (!library.retain(uri)) {
            notice("系统没有提供此目录的持久读取授权。")
            return null
        }
        val folder = library.folderFor(uri)
        if (folder == null) {
            notice("打不开这个目录。")
            return null
        }
        store.addFolder(folder)
        return folder
    }

    fun chooseFilmLibrary(uri: Uri) {
        viewModelScope.launch {
            val folder = saveAuthorizedFolder(uri) ?: return@launch
            try {
                store.addFilmRoot(folder)
                navigate(Page.Home)
            } catch (_: IOException) {
                notice("无法保存影音库目录。")
            }
        }
    }

    suspend fun addSmbLibrary(location: SmbLocation, login: SmbLogin?): String? {
        val folder = MediaFolder(location.mediaUri().toString(), location.title)
        return try {
            val result = app.smb.browse(location, login ?: store.smbLogin(location))
            if (result.error != null) return result.error
            val wasAdded = filmSettings.roots.any { it.id == folder.id }
            store.addFilmRoot(folder, login)
            if (wasAdded) refreshFilmWall()
            null
        } catch (_: IOException) {
            "无法读取或保存 SMB 源，请检查共享账号并重试。"
        }
    }

    suspend fun removeFilmLibrary(id: String): String? = try {
        store.clearFilmRoot(id)
        null
    } catch (_: IOException) {
        "无法保存影音库设置。"
    }

    fun importTmdbDefault(uri: Uri) {
        viewModelScope.launch {
            val token = withContext(Dispatchers.IO) {
                try {
                    app.contentResolver.openInputStream(uri)?.use(::readTmdbConfig)
                } catch (_: IOException) {
                    null
                } catch (_: JSONException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
            }
            if (token == null) {
                notice("无法导入。请选择带有 TMDB 读取令牌的配置文件。")
                return@launch
            }
            if (saveTmdb { store.setDefaultTmdbToken(token) }) notice("已导入 TMDB 默认配置。")
        }
    }

    fun configureTmdb(input: String): Boolean {
        val token = tmdbReadToken(input)
        if (token == null) {
            notice("请填写 TMDB API Read Access Token。")
            return false
        }
        viewModelScope.launch { saveTmdb { store.setTmdbToken(token) } }
        return true
    }

    fun disableTmdb() {
        viewModelScope.launch { saveTmdb { store.setTmdbToken("") } }
    }

    fun restoreTmdbDefault() {
        viewModelScope.launch { saveTmdb { store.useDefaultTmdbToken() } }
    }

    fun exportDiagnostics(uri: Uri) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    val bytes = app.diagnostics.read()
                    app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            notice(if (saved) "诊断日志已导出。" else "无法导出诊断日志。")
        }
    }

    private suspend fun saveTmdb(action: suspend () -> Unit): Boolean {
        try {
            action()
            return true
        } catch (_: IOException) {
            notice("无法保存 TMDB 设置。")
        } catch (_: java.security.GeneralSecurityException) {
            notice("系统无法加密 TMDB 凭据。")
        } catch (_: java.security.ProviderException) {
            notice("系统无法加密 TMDB 凭据。")
        }
        return false
    }

    suspend fun filmSeason(id: Int, season: Int) = tmdb.season(id, season, filmSettings.tmdbToken)

    fun setFilmMatch(group: FilmGroup, id: String?) {
        viewModelScope.launch {
            store.setFilmMatch(group.id, id)
            refreshFilmWall()
        }
    }

    fun refreshFilmWallIfIdle() {
        if (filmSettings.roots.isNotEmpty() && filmJob?.isActive != true) refreshFilmWall()
    }

    fun refreshFilmWall(force: Boolean = false) {
        filmJob?.cancel()
        val config = filmSettings
        val roots = config.roots
        if (roots.isEmpty()) {
            filmWall = FilmWallState()
            return
        }
        filmJob = viewModelScope.launch {
            val previousItems = filmWall.items.takeIf { filmWall.roots == roots }.orEmpty()
            filmWall = FilmWallState(roots = roots, items = previousItems, scanning = true)
            val accounts = mutableMapOf<String, SmbLogin?>()
            val index = library.indexFilmFolders(roots) { folder ->
                val location = Uri.parse(folder.id).smbLocation()
                    ?: return@indexFilmFolders FolderSnapshot(error = "SMB 路径无效。")
                try {
                    val key = location.shareKey
                    if (key !in accounts) accounts[key] = store.smbLogin(location)
                    app.smb.browse(location, accounts[key])
                } catch (_: IOException) {
                    FolderSnapshot(error = "无法访问 SMB 目录。")
                }
            }
            val overrides = withContext(Dispatchers.IO) { store.filmMatches(index.groups) }
            val lookups = index.groups.map { group ->
                group.lookup.copy(imdbId = overrides[group.id] ?: group.lookup.imdbId)
            }
            val cache = mutableMapOf<String, CachedFilmDetails?>()
            for (lookup in lookups.distinctBy(FilmLookup::cacheKey)) cache[lookup.cacheKey] = tmdb.read(lookup)
            val resolved = index.groups.mapIndexed { i, group ->
                val lookup = lookups[i]
                val cached = cache[lookup.cacheKey]
                val details = cached?.details ?: tmdb.readLegacy(lookup)
                FilmWallItem(group, details, cached != null, overrides[group.id])
            }.toMutableList()
            val needed = if (config.tmdbToken.isBlank()) emptyMap() else {
                lookups.indices.filter { force || cache[lookups[it].cacheKey]?.fresh != true }
                    .groupBy { lookups[it].cacheKey }
            }
            filmWall = FilmWallState(roots, resolved.toList(), pending = needed.size, error = index.error)
            for (batch in needed.values.chunked(3)) {
                val hits = try {
                    coroutineScope {
                        batch.map { indices -> async { indices to tmdb.find(lookups[indices.first()], config.tmdbToken) } }.awaitAll()
                    }
                } catch (error: TmdbProblem) {
                    filmWall = filmWall.copy(pending = 0, error = listOfNotNull(index.error, error.message).joinToString("\n"))
                    break
                }
                for ((indices, hit) in hits) {
                    for (i in indices) {
                        val prior = resolved[i].details?.takeIf { it.source == FilmSource.Omdb }
                        resolved[i] = resolved[i].copy(details = hit.details ?: prior, attempted = true)
                    }
                }
                filmWall = filmWall.copy(items = resolved.toList(), pending = filmWall.pending - hits.size)
            }
        }
    }

    fun removeFolder(folder: MediaFolder) {
        viewModelScope.launch {
            store.clearFilmRoot(folder.treeId)
            store.removeFolder(folder.treeId)
            library.releaseFolder(Uri.parse(folder.treeId))
            navigate(Page.Folders)
        }
    }

    fun openPlaylist(selection: Playlist) {
        navigate(Page.Library)
        libraryTab = LibraryTab.Playlists
        playlist = selection
        playlistItems = emptyList()
        playlistJob = viewModelScope.launch { store.playlistItems(selection.id).collect { playlistItems = it } }
    }

    fun createPlaylist(name: String, initial: MediaItem? = null) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val id = store.createPlaylist(name)
            if (initial != null) store.addToPlaylist(id, initial)
            notice("已保存播放列表")
        }
    }

    fun addToPlaylist(list: Playlist, item: MediaItem) {
        viewModelScope.launch {
            store.addToPlaylist(list.id, item)
            notice("已添加到「${list.name}」")
        }
    }

    fun removePlaylist(list: Playlist) {
        viewModelScope.launch {
            store.removePlaylist(list.id)
            navigate(Page.Library)
        }
    }

    fun movePlaylistMedia(item: MediaItem, offset: Int) {
        val list = playlist ?: return
        viewModelScope.launch { store.movePlaylistItem(list.id, item.id, offset) }
    }

    fun removePlaylistMedia(item: MediaItem) {
        val list = playlist ?: return
        viewModelScope.launch { store.removePlaylistItem(list.id, item.id) }
    }

    fun append(item: MediaItem) {
        appendAll(listOf(item))
    }

    fun appendAll(items: List<MediaItem>) {
        controller?.let {
            it.appendAll(items)
            notice("已加入队列")
        }
    }

    fun toggleFavorite(item: MediaItem) {
        viewModelScope.launch { store.toggleFavorite(item) }
    }

    fun addFavorites(items: List<MediaItem>) {
        viewModelScope.launch { store.addFavorites(items) }
    }

    fun isFavorite(item: MediaItem) = favorites.any { it.id == item.id }
    fun lastPosition(item: MediaItem): Long = if (settings.resume) history.firstOrNull { it.media.id == item.id }?.positionMs ?: 0 else 0

    fun sortItems(items: List<MediaItem>): List<MediaItem> = when (sort) {
        MediaSort.Recent -> items.sortedByDescending { it.addedAt }
        MediaSort.Title -> items.sortedBy { it.title.lowercase() }
        MediaSort.Duration -> items.sortedByDescending { it.lengthMs }
        MediaSort.Size -> items.sortedByDescending { it.sizeBytes }
    }

    fun open(item: MediaItem) {
        requestJob?.cancel()
        val group = when {
            playlist != null -> playlistItems
            openedFolder != null -> folderContents.media
            showFavorites -> favorites
            showHistory -> history.map { it.media.toItem() }
            else -> if (item.kind == MediaKind.Video) shelf.videos else shelf.audio
        }
        val queue = when {
            group.any { it.id == item.id } -> if (playlist != null) group else sortItems(group)
            playback.queue.any { it.id == item.id } -> playback.queue
            else -> listOf(item)
        }
        playGroup(queue, queue.indexOfFirst { it.id == item.id }.coerceAtLeast(0))
    }

    fun playGroup(items: List<MediaItem>, index: Int = 0) {
        val item = items.getOrNull(index) ?: return
        if (item.id == playback.media?.id && playback.status != PlaybackStatus.Error && playback.status != PlaybackStatus.Ended) {
            viewingPlayer = true
            if (playback.status == PlaybackStatus.Paused) service?.togglePlayback()
        } else {
            val owner = service
            if (owner == null) pendingPlayback = items to index
            viewingPlayer = true
            owner?.play(items, index)
        }
    }

    fun openLocal(uri: Uri, mime: String? = null) {
        requestJob?.cancel()
        requestJob = viewModelScope.launch {
            library.retain(uri)
            val item = library.describe(uri, mime)
            if (item == null) {
                notice("请选择视频或音频文件。")
            } else {
                playGroup(listOf(item))
            }
        }
    }

    fun openStream(value: String): Boolean {
        val uri = parseStream(value) ?: return false
        requestJob?.cancel()
        val title = uri.lastPathSegment?.take(72)?.takeIf(String::isNotBlank) ?: uri.host.orEmpty()
        viewModelScope.launch { store.rememberStream(uri) }
        playGroup(listOf(MediaItem(uri.toString(), title, mediaKind(null, title) ?: MediaKind.Video, uri.scheme.orEmpty().uppercase())))
        return true
    }

    fun clearStreams() {
        viewModelScope.launch { store.clearStreams() }
    }

    fun importSubtitle(uri: Uri) {
        val current = playback.media?.id ?: return
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull()
            }
            if (playback.media?.id == current) {
                controller?.addSubtitle(uri, name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "外挂字幕")
            }
        }
    }

    fun revealPlayer() {
        viewingPlayer = true
    }

    fun leavePlayer() {
        viewingPlayer = false
        if (!settings.background || playback.status in setOf(PlaybackStatus.Error, PlaybackStatus.Ended)) service?.endPlayback()
    }

    fun updatePipMode(active: Boolean) {
        pip = active
        if (active) viewingPlayer = true
    }

    fun chooseTheme(mode: ThemeMode) {
        viewModelScope.launch { store.updateTheme(mode) }
    }

    fun chooseDecode(mode: DecodeMode) {
        viewModelScope.launch { store.updateDecode(mode) }
    }

    fun <T> changeSetting(key: PlayerStore.SettingsKey<T>, value: T) {
        viewModelScope.launch { store.set(key, value) }
    }

    fun notice(text: String) = Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
}
