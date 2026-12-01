package com.dotplayer.demo.desktop

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.dotplayer.demo.Clip
import com.dotplayer.demo.DemoPlayer
import com.dotplayer.demo.Playback
import com.dotplayer.demo.PlaybackOptions
import com.dotplayer.demo.TrackChoice
import com.dotplayer.demo.isStream
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.StringArray
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import kotlin.math.min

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
    fun libvlc_new(argc: Int, argv: StringArray): Pointer?
    fun libvlc_release(instance: Pointer)
    fun libvlc_media_new_path(instance: Pointer, path: String): Pointer?
    fun libvlc_media_new_location(instance: Pointer, url: String): Pointer?
    fun libvlc_media_add_option(media: Pointer, option: String)
    fun libvlc_media_release(media: Pointer)
    fun libvlc_media_player_new(instance: Pointer): Pointer?
    fun libvlc_media_player_release(player: Pointer)
    fun libvlc_media_player_set_media(player: Pointer, media: Pointer?)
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

private class Frame(val width: Int, val height: Int) {
    val pitch = ((width * 4 + 31) / 32) * 32
    val lines = ((height + 31) / 32) * 32
    val bytes = ByteArray(pitch * lines)
    val memory = Memory(bytes.size.toLong())
    val format = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
}

internal class DesktopDemoPlayer(private val sample: File, private val store: DesktopStore) : DemoPlayer, AutoCloseable {
    private var vlc: NativeVlc? = null
    private var core: Pointer? = null
    private var handle: Pointer? = null
    private var issue: String? = null
    private var isDisc = false
    private var startup = false
    private var lastFrameAt = 0L
    private val bitmap = MutableStateFlow<ImageBitmap?>(null)
    @Volatile private var frame: Frame? = null

    private val format = object : VideoFormat {
        override fun invoke(data: Pointer, chroma: Pointer, width: Pointer, height: Pointer, pitch: Pointer, lines: Pointer): Int {
            val sourceWidth = width.getInt(0).coerceAtLeast(2)
            val sourceHeight = height.getInt(0).coerceAtLeast(2)
            val scale = min(1f, min(1920f / sourceWidth, 1080f / sourceHeight))
            val output = Frame((sourceWidth * scale).toInt().coerceAtLeast(2), (sourceHeight * scale).toInt().coerceAtLeast(2))
            chroma.write(0, "RV32".toByteArray(), 0, 4)
            width.setInt(0, output.width)
            height.setInt(0, output.height)
            pitch.setInt(0, output.pitch)
            lines.setInt(0, output.lines)
            frame = output
            return 1
        }
    }
    private val cleanup = object : VideoCleanup {
        override fun invoke(data: Pointer?) {
            frame?.memory?.close()
            frame = null
        }
    }
    private val lock = object : VideoLock {
        override fun invoke(data: Pointer?, planes: Pointer): Pointer? {
            planes.setPointer(0, frame?.memory)
            return null
        }
    }
    private val display = object : VideoDisplay {
        override fun invoke(data: Pointer?, picture: Pointer?) {
            val current = frame ?: return
            val now = System.nanoTime()
            if (now - lastFrameAt < 29_000_000L) return
            lastFrameAt = now
            current.memory.read(0, current.bytes, 0, current.bytes.size)
            bitmap.value = Image.makeRaster(current.format, current.bytes, current.pitch).toComposeImageBitmap()
        }
    }

    private fun connect(): NativeVlc {
        vlc?.let { return it }
        val staged = System.getProperty("compose.application.resources.dir")?.let { File(it, "libvlc") }
        val override = System.getenv("DOTPLAYER_VLC_DIR")?.let(::File)
        val installed = System.getenv("ProgramFiles")?.let { File(it, "VideoLAN/VLC") }
        val directory = listOfNotNull(override, staged, installed).firstOrNull { File(it, "libvlc.dll").isFile }
            ?: error("找不到 libVLC 运行库。")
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
        library.libvlc_video_set_callbacks(player, lock, null, display, null)
        library.libvlc_video_set_format_callbacks(player, format, cleanup)
        core = instance
        handle = player
        vlc = library
        return library
    }

    override fun open(clip: Clip) {
        stop()
        issue = null
        isDisc = clip.address?.endsWith(".iso", ignoreCase = true) == true && !isStream(clip.address)
        try {
            val library = connect()
            val player = requireNotNull(handle)
            val instance = requireNotNull(core)
            val address = clip.address ?: sample.absolutePath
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
            if (library.libvlc_media_player_play(player) != 0) issue = playIssue()
        } catch (_: LinkageError) {
            issue = "无法加载 libVLC 运行库。"
        } catch (_: Exception) {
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
        }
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

    override fun options(): PlaybackOptions {
        val library = vlc ?: return PlaybackOptions()
        val player = handle ?: return PlaybackOptions()
        return PlaybackOptions(
            library.tracks(library.libvlc_audio_get_track_description(player)),
            library.tracks(library.libvlc_video_get_spu_description(player)),
            library.libvlc_audio_get_track(player), library.libvlc_video_get_spu(player),
            library.libvlc_media_player_get_rate(player).takeIf { it > 0 } ?: 1f,
            library.libvlc_audio_get_volume(player).takeIf { it >= 0 }?.coerceAtMost(100) ?: store.volume,
            library.libvlc_media_player_get_chapter(player), library.libvlc_media_player_get_chapter_count(player),
            (library.libvlc_video_get_spu_delay(player) / 1000L).toInt(),
        )
    }

    override fun audio(track: Int) {
        handle?.let { vlc?.libvlc_audio_set_track(it, track) }
    }

    override fun subtitles(track: Int) {
        handle?.let { vlc?.libvlc_video_set_spu(it, track) }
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
        handle?.let { vlc?.libvlc_video_set_spu_delay(it, ms.coerceIn(-120_000, 120_000) * 1000L) }
    }

    fun addSubtitle(file: File): Boolean {
        val library = vlc ?: return false
        val player = handle ?: return false
        return file.isFile && library.libvlc_media_player_add_slave(player, 0, file.toPath().toUri().toASCIIString(), 1) == 0
    }

    override fun stop() {
        startup = false
        handle?.let { player ->
            vlc?.libvlc_media_player_stop(player)
            vlc?.libvlc_media_player_set_media(player, null)
        }
        bitmap.value = null
        lastFrameAt = 0L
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
    }
}

private fun NativeVlc.tracks(head: Pointer?): List<TrackChoice> {
    if (head == null) return emptyList()
    val offset = Native.POINTER_SIZE.toLong()
    try {
        val tracks = mutableListOf<TrackChoice>()
        var node: Pointer? = head
        while (node != null && tracks.size < 256) {
            val id = node.getInt(0)
            val label = node.getPointer(offset)?.getString(0, "UTF-8").orEmpty()
            tracks.add(TrackChoice(id, if (id == -1) "关闭" else label.ifBlank { "轨道 ${tracks.size + 1}" }))
            node = node.getPointer(offset * 2)
        }
        return tracks
    } finally {
        libvlc_track_description_list_release(head)
    }
}
