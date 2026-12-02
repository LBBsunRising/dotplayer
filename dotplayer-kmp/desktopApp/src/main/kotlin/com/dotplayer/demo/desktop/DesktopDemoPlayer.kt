package com.dotplayer.demo.desktop

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import com.dotplayer.catalog.DiagnosticEvent
import com.dotplayer.demo.Clip
import com.dotplayer.demo.DemoPlayer
import com.dotplayer.demo.FilmTrackSettings
import com.dotplayer.demo.Playback
import com.dotplayer.demo.PlaybackOptions
import com.dotplayer.demo.ResumeSeek
import com.dotplayer.demo.SubtitleFiles
import com.dotplayer.demo.TrackChoice
import com.dotplayer.demo.TrackRestore
import com.dotplayer.demo.isStream
import com.dotplayer.demo.trackLanguage
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.StringArray
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File

private class MissingVlcRuntime : IllegalStateException("VLC x64 is unavailable")

interface VideoFormat : Callback {
    fun invoke(data: Pointer, chroma: Pointer, width: Pointer, height: Pointer, pitch: Pointer, lines: Pointer): Int
}

interface VideoCleanup : Callback {
    fun invoke(data: Pointer?)
}

interface VideoLock : Callback {
    fun invoke(data: Pointer?, planes: Pointer): Pointer?
}

interface VideoDisplay : Callback {
    fun invoke(data: Pointer?, picture: Pointer?)
}

interface WindowsEnvironment : StdCallLibrary {
    fun SetEnvironmentVariableW(name: WString, value: WString): Boolean
}

interface NativeVlc : Library {
    fun libvlc_get_version(): String
    fun libvlc_new(argc: Int, argv: StringArray): Pointer?
    fun libvlc_release(instance: Pointer)
    fun libvlc_media_new_path(instance: Pointer, path: String): Pointer?
    fun libvlc_media_new_location(instance: Pointer, url: String): Pointer?
    fun libvlc_media_add_option(media: Pointer, option: String)
    fun libvlc_media_release(media: Pointer)
    fun libvlc_media_tracks_get(media: Pointer, tracks: PointerByReference): Int
    fun libvlc_media_tracks_release(tracks: Pointer, count: Int)
    fun libvlc_media_player_new(instance: Pointer): Pointer?
    fun libvlc_media_player_release(player: Pointer)
    fun libvlc_media_player_set_media(player: Pointer, media: Pointer?)
    fun libvlc_media_player_get_media(player: Pointer): Pointer?
    fun libvlc_media_player_play(player: Pointer): Int
    fun libvlc_media_player_set_pause(player: Pointer, pause: Int)
    fun libvlc_media_player_stop(player: Pointer)
    fun libvlc_media_player_get_time(player: Pointer): Long
    fun libvlc_media_player_set_time(player: Pointer, time: Long)
    fun libvlc_media_player_get_length(player: Pointer): Long
    fun libvlc_media_player_get_state(player: Pointer): Int
    fun libvlc_media_player_is_seekable(player: Pointer): Int
    fun libvlc_media_player_get_rate(player: Pointer): Float
    fun libvlc_media_player_set_rate(player: Pointer, rate: Float): Int
    fun libvlc_media_player_get_chapter(player: Pointer): Int
    fun libvlc_media_player_get_chapter_count(player: Pointer): Int
    fun libvlc_media_player_set_chapter(player: Pointer, index: Int)
    fun libvlc_media_player_add_slave(player: Pointer, type: Int, url: String, select: Byte): Int
    fun libvlc_audio_get_volume(player: Pointer): Int
    fun libvlc_audio_set_volume(player: Pointer, volume: Int): Int
    fun libvlc_audio_get_track(player: Pointer): Int
    fun libvlc_audio_set_track(player: Pointer, id: Int): Int
    fun libvlc_audio_get_track_description(player: Pointer): Pointer?
    fun libvlc_video_get_spu(player: Pointer): Int
    fun libvlc_video_set_spu(player: Pointer, id: Int): Int
    fun libvlc_video_get_spu_description(player: Pointer): Pointer?
    fun libvlc_video_get_spu_delay(player: Pointer): Long
    fun libvlc_video_set_spu_delay(player: Pointer, delayUs: Long): Int
    fun libvlc_track_description_list_release(list: Pointer)
    fun libvlc_video_set_callbacks(
        player: Pointer, lock: VideoLock, unlock: Callback?, display: VideoDisplay, data: Pointer?,
    )
    fun libvlc_video_set_format_callbacks(player: Pointer, setup: VideoFormat, cleanup: VideoCleanup)
}

@Structure.FieldOrder("codec", "originalCodec", "id", "type", "profile", "level", "details", "bitrate", "language", "description")
internal class NativeMediaTrack(address: Pointer) : Structure(address) {
    @JvmField var codec = 0
    @JvmField var originalCodec = 0
    @JvmField var id = 0
    @JvmField var type = 0
    @JvmField var profile = 0
    @JvmField var level = 0
    @JvmField var details: Pointer? = null
    @JvmField var bitrate = 0
    @JvmField var language: Pointer? = null
    @JvmField var description: Pointer? = null

    init { read() }
}

internal class DesktopDemoPlayer(private val sample: () -> File, private val store: DesktopStore) : DemoPlayer, AutoCloseable {
    private var vlc: NativeVlc? = null
    private var core: Pointer? = null
    private var handle: Pointer? = null
    private var issue: String? = null
    private var isDisc = false
    private var startup = false
    private var trackKey: String? = null
    private var trackRestore: TrackRestore? = null
    private var nextTrackRestoreAt = 0L
    private var trackRestoreDeadline = 0L
    private var triedSavedSubtitle = false
    var resume = ResumeSeek()
    private var subtitleFiles = SubtitleFiles()
    private val video = DesktopVideoOutput(store.diagnostics)
    private val bitmap = video.bitmap

    private fun connect(): NativeVlc {
        vlc?.let { return it }
        val staged = System.getProperty("compose.application.resources.dir")?.let { File(it, "libvlc") }
        val override = System.getenv("DOTPLAYER_VLC_DIR")?.let(::File)
        val installed = System.getenv("ProgramFiles")?.let { File(it, "VideoLAN/VLC") }
        val directory = listOfNotNull(override, staged, installed).firstOrNull { File(it, "libvlc.dll").isFile }
            ?: throw MissingVlcRuntime()
        val env = Native.load("kernel32", WindowsEnvironment::class.java)
        env.SetEnvironmentVariableW(WString("VLC_PLUGIN_PATH"), WString(File(directory, "plugins").absolutePath))
        NativeLibrary.getInstance(File(directory, "libvlccore.dll").absolutePath)
        val library = Native.load(File(directory, "libvlc.dll").absolutePath, NativeVlc::class.java,
            mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
        val options = arrayOf("--no-video-title-show", "--intf=dummy")
        val instance = library.libvlc_new(options.size, StringArray(options)) ?: error("无法启动 libVLC。")
        val player = library.libvlc_media_player_new(instance)
        if (player == null) {
            library.libvlc_release(instance)
            error("无法创建播放器。")
        }
        library.libvlc_video_set_callbacks(player, video.lock, null, video.display, null)
        library.libvlc_video_set_format_callbacks(player, video.format, video.cleanup)
        core = instance
        handle = player
        vlc = library
        return library
    }

    override fun open(clip: Clip) {
        stop()
        issue = null
        isDisc = clip.address?.endsWith(".iso", ignoreCase = true) == true && !isStream(clip.address)
        trackKey = clip.address?.takeUnless(::isStream)?.let { File(it).absoluteFile.normalize().path.lowercase() }
        trackRestore = trackKey?.let { store.trackMemory.restore(it) }?.takeIf { it.pending }
        try {
            val library = connect()
            val player = requireNotNull(handle)
            val instance = requireNotNull(core)
            val address = clip.address ?: sample().absolutePath
            val media = if (isStream(address)) library.libvlc_media_new_location(instance, address)
            else library.libvlc_media_new_path(instance, address)
            if (media == null) error("无法打开文件。")
            try {
                if (isDisc) {
                    library.libvlc_media_add_option(media, ":demux=dvd,libbluray,none")
                    library.libvlc_media_add_option(media, ":no-dvdnav-menu")
                    library.libvlc_media_add_option(media, ":no-bluray-menu")
                }
                if (store.softwareDecode) library.libvlc_media_add_option(media, ":avcodec-hw=none")
                library.libvlc_media_player_set_media(player, media)
            } finally {
                library.libvlc_media_release(media)
            }
            startup = true
            val result = library.libvlc_media_player_play(player)
            store.diagnostics.record(DiagnosticEvent.MEDIA_OPEN, result)
            if (result != 0) issue = playIssue()
        } catch (error: MissingVlcRuntime) {
            store.diagnostics.record(DiagnosticEvent.NATIVE_LOAD, error = error)
            issue = "请安装 VLC x64，或用 DOTPLAYER_VLC_DIR 指定播放运行库。"
        } catch (error: LinkageError) {
            store.diagnostics.record(DiagnosticEvent.NATIVE_LOAD, error = error)
            issue = "无法加载 libVLC 运行库。"
        } catch (error: Exception) {
            store.diagnostics.record(DiagnosticEvent.MEDIA_ERROR, error = error)
            issue = "无法打开视频或启动 libVLC。"
        }
    }

    override fun toggle() {
        val library = vlc ?: return
        val player = handle ?: return
        when (library.libvlc_media_player_get_state(player)) {
            3 -> library.libvlc_media_player_set_pause(player, 1)
            4 -> library.libvlc_media_player_set_pause(player, 0)
            else -> library.libvlc_media_player_play(player)
        }
    }

    override fun seek(position: Long) {
        resume.cancel()
        val library = vlc ?: return
        val player = handle ?: return
        if (library.libvlc_media_player_is_seekable(player) != 0) library.libvlc_media_player_set_time(player, position)
    }

    override fun snapshot(): Playback {
        val library = vlc ?: return Playback(issue = issue)
        val player = handle ?: return Playback(issue = issue)
        val state = library.libvlc_media_player_get_state(player)
        if (state == 3 && startup) {
            startup = false
            library.libvlc_audio_set_volume(player, store.volume)
            library.libvlc_media_player_set_rate(player, store.rate)
            val now = System.nanoTime()
            nextTrackRestoreAt = now + 350_000_000L
            trackRestoreDeadline = now + 4_000_000_000L
        }
        if ((state == 3 || state == 4) && !startup) restoreTracks(library, player)
        return Playback(
            state == 3,
            library.libvlc_media_player_get_time(player).coerceAtLeast(0),
            library.libvlc_media_player_get_length(player).coerceAtLeast(0),
            issue ?: if (state == 7) playIssue() else null,
            ended = state == 6,
            seekable = library.libvlc_media_player_is_seekable(player) != 0,
        )
    }

    private fun playIssue(): String = if (isDisc) "无法播放此 ISO，请确认镜像内含可播放的 DVD 或蓝光视频。"
        else "无法播放这个媒体。"

    fun engineVersion(): String? = vlc?.libvlc_get_version()?.substringBefore(' ')

    override fun options(): PlaybackOptions {
        val library = vlc ?: return PlaybackOptions()
        val player = handle ?: return PlaybackOptions()
        val languages = library.trackLanguages(player)
        val selectedSubtitle = library.libvlc_video_get_spu(player)
        return PlaybackOptions(
            library.tracks(library.libvlc_audio_get_track_description(player), languages, 0),
            subtitleFiles.attach(
                library.tracks(library.libvlc_video_get_spu_description(player), languages, 2), selectedSubtitle,
            ),
            library.libvlc_audio_get_track(player), selectedSubtitle,
            library.libvlc_media_player_get_rate(player).takeIf { it > 0 } ?: 1f,
            library.libvlc_audio_get_volume(player).takeIf { it >= 0 }?.coerceAtMost(100) ?: store.volume,
            library.libvlc_media_player_get_chapter(player), library.libvlc_media_player_get_chapter_count(player),
            (library.libvlc_video_get_spu_delay(player) / 1000L).toInt(),
        )
    }

    override fun audio(track: Int) {
        val library = vlc ?: return
        val player = handle ?: return
        val choice = options().audio.firstOrNull { it.id == track }
        if (library.libvlc_audio_set_track(player, track) == 0) {
            trackRestore?.audioPending = false
            if (choice != null) rememberTracks { it.copy(audio = choice) }
        }
    }

    override fun subtitles(track: Int) {
        val library = vlc ?: return
        val player = handle ?: return
        val choice = if (track == -1) TrackChoice(-1, "关闭") else options().subtitles.firstOrNull { it.id == track }
        if (library.libvlc_video_set_spu(player, track) == 0) {
            trackRestore?.subtitlesPending = false
            if (choice != null) rememberTracks { it.copy(subtitles = choice) }
        }
    }

    override fun speed(rate: Float) {
        handle?.let { vlc?.libvlc_media_player_set_rate(it, rate) }
    }

    override fun volume(value: Int) {
        store.volume = value.coerceIn(0, 100)
        handle?.let { vlc?.libvlc_audio_set_volume(it, store.volume) }
    }

    override fun chapter(index: Int) {
        handle?.let { vlc?.libvlc_media_player_set_chapter(it, index) }
    }

    override fun subtitleDelay(ms: Int) {
        val player = handle ?: return
        val delay = ms.coerceIn(-120_000, 120_000)
        if (vlc?.libvlc_video_set_spu_delay(player, delay * 1000L) == 0) {
            trackRestore?.subtitleDelayMs = null
            rememberTracks { it.copy(subtitleDelayMs = delay) }
        }
    }

    fun addSubtitle(file: File): Boolean {
        val choice = TrackChoice.external(file.name, file.absolutePath)
        if (!loadSubtitle(file, choice)) return false
        trackRestore?.subtitlesPending = false
        rememberTracks { it.copy(subtitles = choice) }
        return true
    }

    private fun loadSubtitle(file: File, choice: TrackChoice): Boolean {
        val library = vlc ?: return false
        val player = handle ?: return false
        if (!file.isFile) return false
        val before = library.tracks(library.libvlc_video_get_spu_description(player))
        if (library.libvlc_media_player_add_slave(player, 0, file.toPath().toUri().toASCIIString(), 1) != 0) return false
        subtitleFiles.added(choice, before)
        return true
    }

    private fun rememberTracks(change: (FilmTrackSettings) -> FilmTrackSettings) {
        val key = trackKey ?: return
        if (!store.rememberTracks(key, change)) issue = "无法保存此影片的音轨和字幕设置。"
    }

    private fun restoreTracks(library: NativeVlc, player: Pointer) {
        val restore = trackRestore?.takeIf { it.pending } ?: return
        val now = System.nanoTime()
        if (now < nextTrackRestoreAt) return
        if (now > trackRestoreDeadline) {
            trackRestore = null
            return
        }
        nextTrackRestoreAt = now + 300_000_000L
        if (restore.subtitlesPending && !triedSavedSubtitle) {
            triedSavedSubtitle = true
            val saved = restore.remembered.subtitles
            if (saved?.externalFile?.let { loadSubtitle(File(it), saved) } == true) restore.subtitlesPending = false
        }
        val current = options()
        if (restore.audioPending) restore.audio(current.audio, current.selectedAudio)?.let { id ->
            if (id == current.selectedAudio || library.libvlc_audio_set_track(player, id) == 0) restore.audioPending = false
        }
        if (restore.subtitlesPending) restore.subtitles(current.subtitles, current.selectedSubtitle)?.let { id ->
            if (id == current.selectedSubtitle || library.libvlc_video_set_spu(player, id) == 0) restore.subtitlesPending = false
        }
        restore.subtitleDelayMs?.let { delay ->
            if (library.libvlc_video_set_spu_delay(player, delay.coerceIn(-120_000, 120_000) * 1000L) == 0) {
                restore.subtitleDelayMs = null
            }
        }
    }

    override fun stop() {
        startup = false
        trackKey = null
        trackRestore = null
        triedSavedSubtitle = false
        subtitleFiles = SubtitleFiles()
        handle?.let { player ->
            vlc?.libvlc_media_player_stop(player)
            vlc?.libvlc_media_player_set_media(player, null)
        }
        video.reset()
    }

    @Composable
    override fun Video(modifier: Modifier) {
        val image by bitmap.collectAsState()
        image?.let { Image(it, null, modifier, contentScale = ContentScale.Fit) }
    }

    override fun close() {
        stop()
        handle?.let { vlc?.libvlc_media_player_release(it) }
        core?.let { vlc?.libvlc_release(it) }
        handle = null
        core = null
        vlc = null
        video.close()
    }
}

private fun NativeVlc.trackLanguages(player: Pointer): Map<Pair<Int, Int>, String> {
    val media = libvlc_media_player_get_media(player) ?: return emptyMap()
    try {
        val reference = PointerByReference()
        val count = libvlc_media_tracks_get(media, reference)
        val tracks = reference.value ?: return emptyMap()
        try {
            return buildMap {
                for (index in 0 until count.coerceAtMost(256)) {
                    val address = tracks.getPointer(index * Native.POINTER_SIZE.toLong()) ?: continue
                    val track = NativeMediaTrack(address)
                    track.language?.getString(0, "UTF-8")?.let { put(track.type to track.id, it) }
                }
            }
        } finally {
            libvlc_media_tracks_release(tracks, count)
        }
    } finally {
        libvlc_media_release(media)
    }
}

private fun NativeVlc.tracks(
    head: Pointer?, languages: Map<Pair<Int, Int>, String> = emptyMap(), type: Int = -1,
): List<TrackChoice> {
    if (head == null) return emptyList()
    val offset = Native.POINTER_SIZE.toLong()
    try {
        val tracks = mutableListOf<TrackChoice>()
        var node: Pointer? = head
        while (node != null && tracks.size < 256) {
            val id = node.getInt(0)
            val label = node.getPointer(offset)?.getString(0, "UTF-8").orEmpty()
            val name = if (id == -1) "关闭" else label.ifBlank { "轨道 ${tracks.size + 1}" }
            tracks.add(TrackChoice(id, name, trackLanguage(languages[type to id], name)))
            node = node.getPointer(offset * 2)
        }
        return tracks
    } finally {
        libvlc_track_description_list_release(head)
    }
}
