package com.dotplayer.demo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap

data class Clip(val title: String, val address: String? = null)

data class WatchProgress(val address: String, val positionMs: Long, val durationMs: Long)

val mountainSample = Clip("雾海之上")

data class LibraryFolder(val name: String, val films: List<Film>)

data class FilmFile(val clip: Clip, val season: Int? = null, val episode: Int? = null) {
    val label: String get() = episode?.let { "第 ${season ?: 1} 季 · 第 $it 集" } ?: clip.title
}

data class EpisodeInfo(val title: String, val directors: String)

data class WallActions(
    val openFile: () -> Unit,
    val openFolder: () -> Unit,
    val openStream: () -> Unit,
    val openTmdb: () -> Unit,
    val refresh: () -> Unit,
    val playSample: () -> Unit,
    val play: (Film, Int) -> Unit,
    val match: (Film, String?) -> Boolean,
    val poster: suspend (String) -> ImageBitmap?,
    val episodes: suspend (Film) -> Map<Pair<Int, Int>, EpisodeInfo>,
    val favorite: ((Film) -> Unit)? = null,
    val openHistory: (() -> Unit)? = null,
    val openFavorites: (() -> Unit)? = null,
)

data class Playback(
    val playing: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val issue: String? = null,
    val ended: Boolean = false,
    val seekable: Boolean = false,
)

data class TrackChoice(val id: Int, val name: String)

data class PlaybackOptions(
    val audio: List<TrackChoice> = emptyList(),
    val subtitles: List<TrackChoice> = emptyList(),
    val selectedAudio: Int = -1,
    val selectedSubtitle: Int = -1,
    val rate: Float = 1f,
    val volume: Int = 100,
    val chapter: Int = -1,
    val chapters: Int = 0,
    val subtitleDelayMs: Int = 0,
)

interface DemoPlayer {
    fun open(clip: Clip)
    fun toggle()
    fun seek(position: Long)
    fun stop()
    fun snapshot(): Playback
    fun options(): PlaybackOptions
    fun audio(track: Int)
    fun subtitles(track: Int)
    fun speed(rate: Float)
    fun volume(value: Int)
    fun chapter(index: Int)
    fun subtitleDelay(ms: Int)

    @Composable
    fun Video(modifier: Modifier)
}

internal enum class DemoPage(val label: String, val icon: String) {
    Library("影音墙", "movie"),
    Recent("最近播放", "history"),
    Settings("设置", "settings"),
}

data class Film(
    val id: String,
    val name: String,
    val original: String = "",
    val year: String = "",
    val kind: String,
    val length: String = "",
    val rating: String = "",
    val genre: String = "",
    val plot: String = "",
    val director: String = "",
    val creators: String = "",
    val actors: String = "",
    val files: List<FilmFile> = emptyList(),
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val imdbId: String? = null,
    val tmdbId: Int? = null,
    val manualId: String? = null,
    val ratingSource: String = "TMDB",
    val attempted: Boolean = false,
    val favorited: Boolean = false,
)

class DemoState {
    internal var page by mutableStateOf(DemoPage.Library)
    internal var detail by mutableStateOf<Film?>(null)
    var currentClip by mutableStateOf<Clip?>(null)
        private set
    internal var folder by mutableStateOf<LibraryFolder?>(null)
    internal var light by mutableStateOf(false)
    internal var search by mutableStateOf("")
    internal var filter by mutableStateOf("全部")
    internal var browseAll by mutableStateOf(false)
        private set
    internal val showingLibraryGrid: Boolean get() = browseAll || search.isNotBlank() || filter != "全部"
    var readingFolder by mutableStateOf(false)
    var pendingMatches by mutableStateOf(0)
    var hasTmdbToken by mutableStateOf(false)
    var wallIssue by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var watchProgress by mutableStateOf<List<WatchProgress>>(emptyList())
    val recent = mutableStateListOf<Clip>()
    val favorites = mutableStateListOf<Clip>()
    val playlists = mutableStateListOf<Playlist>()
    val queue = mutableStateListOf<Clip>()
    private var queueIndex = 0

    fun launchGroup(player: DemoPlayer, clips: List<Clip>, index: Int = 0) {
        if (index !in clips.indices) return
        queue.clear()
        queue.addAll(clips)
        queueIndex = index
        open(player, clips[index])
    }

    fun next(player: DemoPlayer): Boolean {
        if (queueIndex + 1 >= queue.size) return false
        open(player, queue[++queueIndex])
        return true
    }

    fun open(player: DemoPlayer, clip: Clip) {
        detail = null
        recent.remove(clip)
        recent.add(0, clip)
        if (recent.size > 160) recent.removeAt(recent.lastIndex)
        currentClip = clip
        player.open(clip)
    }

    fun setFolder(folder: LibraryFolder?) {
        this.folder = folder
        showLibraryHome()
        page = DemoPage.Library
    }

    fun updateFolder(folder: LibraryFolder?) {
        this.folder = folder
    }

    internal fun showLibraryHome() {
        browseAll = false
        search = ""
        filter = "全部"
        detail = null
    }

    internal fun showLibraryGrid(kind: String = "全部") {
        browseAll = true
        search = ""
        filter = kind
        detail = null
    }

    fun setLight(enabled: Boolean) { light = enabled }
    fun isLight(): Boolean = light

    fun exitPlayer(player: DemoPlayer) {
        currentClip = null
        player.stop()
    }

    fun canGoBack(): Boolean = currentClip != null || page != DemoPage.Library || canGoBackInLibrary()
    fun canGoBackInLibrary(): Boolean = detail != null || showingLibraryGrid

    fun backInLibrary() {
        if (detail != null) detail = null else showLibraryHome()
    }

    fun back(player: DemoPlayer) {
        when {
            currentClip != null -> exitPlayer(player)
            page != DemoPage.Library -> page = DemoPage.Library
            else -> backInLibrary()
        }
    }
}

data class Playlist(val name: String, val clips: List<Clip>)

private val audioTypes = setOf("mp3", "flac", "wav", "m4a", "ogg", "aac", "opus", "ape", "wma", "aiff", "alac", "ac3", "dts")
val supportedMediaExtensions: Set<String> = audioTypes + setOf("mp4", "mkv", "mov", "avi", "m4v", "webm", "iso", "ts", "m2ts",
    "mts", "wmv", "mpg", "mpeg", "mpe", "vob", "3gp", "3g2", "flv", "ogv", "rmvb", "asf", "mxf")
private val streamSchemes = setOf("http", "https", "rtsp", "rtsps", "rtmp", "rtmps")

fun isSupportedMedia(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in supportedMediaExtensions
fun isAudioFile(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in audioTypes
fun isStream(address: String?): Boolean = address?.substringBefore("://", "")?.lowercase() in streamSchemes
