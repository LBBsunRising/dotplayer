package com.dotplayer.app

import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.io.IOException

enum class PlaybackStatus { Idle, Opening, Playing, Paused, Ended, Error }

data class PlaybackState(
    val media: MediaItem? = null,
    val queue: List<MediaItem> = emptyList(),
    val status: PlaybackStatus = PlaybackStatus.Idle,
    val buffered: Float = 0f,
    val duration: Long = 0L,
    val seekable: Boolean = false,
    val rate: Float = 1f,
    val aspect: AspectMode = AspectMode.Fit,
    val repeat: RepeatMode = RepeatMode.Off,
    val audioTracks: List<Track> = emptyList(),
    val subtitleTracks: List<Track> = emptyList(),
    val audioId: Int = -1,
    val subtitleId: Int = -1,
    val subtitleDelayMs: Long = 0L,
    val chapters: List<Chapter> = emptyList(),
    val chapterIndex: Int = -1,
    val width: Int = 16,
    val height: Int = 9,
    val error: String? = null,
) {
    val playing: Boolean get() = status == PlaybackStatus.Playing
}

class PlaybackController(
    private val app: DotplayerApp,
    private val scope: CoroutineScope,
    private val notice: (String) -> Unit,
) {
    private class Session(
        val item: MediaItem,
        val player: MediaPlayer,
        val descriptor: AssetFileDescriptor?,
        val softRetry: Boolean,
        var pendingPosition: Long,
    ) {
        var started = false
        var lastProgressAt = 0L
        val subtitles = mutableListOf<File>()
    }

    private val mutableState = MutableStateFlow(PlaybackState())
    val state = mutableState.asStateFlow()
    private val progress = MutableStateFlow(0L)
    val position = progress.asStateFlow()
    private var session: Session? = null
    private var opening: Job? = null
    private var surface: VLCVideoLayout? = null
    private var videoEnabled = true
    private var expectsPlay = false
    private var volume = 100
    var settings: PlayerSettings = PlayerSettings()

    init {
        scope.launch {
            while (isActive) {
                delay(5_000)
                if (state.value.playing) savePosition()
            }
        }
    }

    fun open(items: List<MediaItem>, index: Int) {
        val item = items.getOrNull(index) ?: return
        val queue = items.distinctBy(MediaItem::id)
        start(item, queue)
        saveQueue(queue)
    }

    private fun start(item: MediaItem, queue: List<MediaItem>, resumeAt: Long? = null, softRetry: Boolean = false) {
        opening?.cancel()
        savePosition()
        releaseSession()
        val previous = state.value
        val rate = if (softRetry) previous.rate else settings.rate
        val aspect = if (softRetry) previous.aspect else AspectMode.Fit
        val decode = if (softRetry) DecodeMode.Software else settings.decode
        mutableState.value = PlaybackState(
            media = item, queue = queue, status = PlaybackStatus.Opening, duration = item.lengthMs,
            rate = rate, aspect = aspect, repeat = previous.repeat,
        )
        progress.value = 0
        expectsPlay = true
        opening = scope.launch {
            var descriptor: AssetFileDescriptor? = null
            var unownedPlayer: MediaPlayer? = null
            try {
                val resumePosition = resumeAt ?: if (settings.resume) app.store.position(item.id) else 0L
                if (!item.isNetwork) withContext(Dispatchers.IO) {
                    descriptor = if (item.isSample) {
                        app.resources.openRawResourceFd(R.raw.mountain_preview)
                    } else {
                        app.contentResolver.openAssetFileDescriptor(item.uri, "r")
                    } ?: throw IOException("No media descriptor")
                }
                val engine = app.engine
                val player = MediaPlayer(engine)
                unownedPlayer = player
                val source = descriptor?.let { Media(engine, it) } ?: Media(engine, item.uri)
                try {
                    source.setHWDecoderEnabled(decode != DecodeMode.Software, decode == DecodeMode.Hardware)
                    source.addOption(":subsdec-encoding=${settings.encoding}")
                    source.addOption(":freetype-rel-fontsize=${settings.subtitleSize}")
                    if (item.isNetwork) source.addOption(":network-caching=1000")
                    if (item.isDiscImage) {
                        // SAF streams carry no extension. libbluray is the Blu-ray stream demuxer name.
                        source.addOption(":demux=dvd,libbluray,none")
                        source.addOption(":no-dvdnav-menu")
                        source.addOption(":no-bluray-menu")
                    }
                    player.setMedia(source)
                } finally {
                    source.release()
                }
                val active = Session(item, player, descriptor, softRetry, resumePosition)
                session = active
                unownedPlayer = null
                descriptor = null
                player.setEventListener { event -> if (session === active) onEvent(active, event) }
                attachActiveSurface()
                player.setVolume(volume)
                if (expectsPlay) player.play()
                else mutableState.value = state.value.copy(status = PlaybackStatus.Paused)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                fail("无法读取文件。请通过系统文件选择器重新授权。")
            } catch (_: IOException) {
                fail("暂时打不开这个文件，请检查存储设备或重新选择。")
            } catch (_: LinkageError) {
                fail("设备无法加载播放引擎。")
            } catch (error: RuntimeException) {
                Log.w("DotplayerPlayback", "Media initialization: " + error.javaClass.simpleName + " at " + error.stackTrace.firstOrNull())
                fail("播放初始化失败。")
            } finally {
                unownedPlayer?.release()
                descriptor?.close()
            }
        }
    }

    private fun onEvent(active: Session, event: MediaPlayer.Event) {
        val current = state.value
        when (event.type) {
            MediaPlayer.Event.Buffering -> mutableState.value = current.copy(buffered = event.buffering.coerceIn(0f, 100f))
            MediaPlayer.Event.Playing -> {
                active.started = true
                if (!expectsPlay) {
                    active.player.pause()
                    return
                }
                active.player.setRate(current.rate)
                active.player.setVolume(volume)
                mutableState.value = current.copy(
                    status = PlaybackStatus.Playing, buffered = 100f,
                    duration = active.player.length.coerceAtLeast(current.duration), seekable = active.player.isSeekable,
                )
                updateTracks(active)
                takeResumePosition(active)
                savePosition()
            }
            MediaPlayer.Event.Paused -> {
                mutableState.value = current.copy(status = PlaybackStatus.Paused)
                savePosition()
            }
            MediaPlayer.Event.SeekableChanged -> {
                mutableState.value = current.copy(seekable = event.seekable)
                takeResumePosition(active)
            }
            MediaPlayer.Event.LengthChanged -> {
                mutableState.value = current.copy(duration = event.lengthChanged.coerceAtLeast(0))
                takeResumePosition(active)
            }
            MediaPlayer.Event.TimeChanged -> {
                val now = SystemClock.elapsedRealtime()
                if (now - active.lastProgressAt >= 150) {
                    active.lastProgressAt = now
                    progress.value = event.timeChanged.coerceAtLeast(0)
                }
            }
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted, MediaPlayer.Event.ESSelected, MediaPlayer.Event.Vout ->
                updateTracks(active)
            MediaPlayer.Event.EndReached -> {
                mutableState.value = current.copy(status = PlaybackStatus.Ended)
                progress.value = current.duration
                savePosition(completed = true)
                scope.launch {
                    if (session === active) {
                        val index = current.queue.indexOfFirst { it.id == active.item.id }
                        val next = when {
                            current.repeat == RepeatMode.One -> active.item
                            settings.autoNext && index >= 0 -> current.queue.getOrNull(index + 1)
                                ?: current.queue.firstOrNull().takeIf { current.repeat == RepeatMode.All }
                            current.repeat == RepeatMode.All -> current.queue.getOrNull(index + 1) ?: current.queue.firstOrNull()
                            else -> null
                        }
                        if (next != null) start(next, current.queue, resumeAt = 0)
                    }
                }
            }
            MediaPlayer.Event.EncounteredError -> {
                val retry = !active.softRetry && settings.decode == DecodeMode.Auto && active.descriptor != null &&
                    active.item.kind == MediaKind.Video && active.player.videoTracksCount > 0
                scope.launch {
                    if (session === active) {
                        if (retry) {
                            notice("正在尝试软件解码")
                            start(active.item, current.queue, progress.value, softRetry = true)
                        } else {
                            fail(when {
                                active.item.isNetwork -> "无法连接或播放该网络流。"
                                active.item.isDiscImage -> "无法播放此 ISO。请确认镜像内含可播放的 DVD 或蓝光视频。"
                                else -> "无法解码此媒体，可在设置中切换解码方式。"
                            })
                        }
                    }
                }
            }
        }
    }

    private fun takeResumePosition(active: Session) {
        val seek = active.pendingPosition
        val length = state.value.duration
        if (seek > 0 && active.started && active.player.isSeekable && length > 0) {
            active.pendingPosition = 0
            if (seek < length - 1_500) {
                active.player.setTime(seek)
                progress.value = seek
            }
        }
    }

    private fun updateTracks(active: Session) {
        val player = active.player
        var width = state.value.width
        var height = state.value.height
        val source = player.media
        if (source != null) {
            try {
                for (i in 0 until source.trackCount) {
                    val track = source.getTrack(i) as? IMedia.VideoTrack ?: continue
                    if (track.width > 0 && track.height > 0) {
                        width = track.width
                        height = track.height
                        break
                    }
                }
            } finally {
                source.release()
            }
        }
        mutableState.value = state.value.copy(
            audioTracks = player.audioTracks.orEmpty().map { Track(it.id, it.name ?: "音轨 ${it.id}") },
            subtitleTracks = player.spuTracks.orEmpty().filter { it.id >= 0 }.map { Track(it.id, it.name ?: "字幕 ${it.id}") },
            audioId = player.audioTrack,
            subtitleId = player.spuTrack,
            chapters = player.getChapters(-1).orEmpty().mapIndexed { index, chapter ->
                Chapter(index, chapter.name?.takeIf(String::isNotBlank) ?: "章节 ${index + 1}", chapter.timeOffset)
            },
            chapterIndex = player.chapter,
            width = width, height = height,
        )
    }

    fun play() {
        val current = state.value
        val media = current.media ?: return
        expectsPlay = true
        if (session == null && current.status != PlaybackStatus.Opening || current.status == PlaybackStatus.Ended || current.status == PlaybackStatus.Error) {
            start(media, current.queue, resumeAt = if (current.status == PlaybackStatus.Ended) 0 else progress.value)
        } else {
            session?.player?.play()
        }
    }

    fun pause() {
        expectsPlay = false
        val current = state.value
        if (current.status == PlaybackStatus.Playing || current.status == PlaybackStatus.Opening) {
            session?.player?.pause()
            mutableState.value = current.copy(status = PlaybackStatus.Paused)
            savePosition()
        }
    }

    fun stop() {
        opening?.cancel()
        opening = null
        expectsPlay = false
        savePosition()
        releaseSession()
        mutableState.value = PlaybackState()
        progress.value = 0
    }

    fun changeItem(offset: Int) {
        val current = state.value
        val index = current.queue.indexOfFirst { it.id == current.media?.id }
        if (index >= 0) current.queue.getOrNull(index + offset)?.let { start(it, current.queue) }
    }

    fun chooseItem(item: MediaItem) {
        val current = state.value
        if (item.id != current.media?.id && current.queue.any { it.id == item.id }) start(item, current.queue)
    }

    fun appendAll(items: List<MediaItem>) {
        val current = state.value.queue
        val next = (current + items).distinctBy(MediaItem::id)
        if (next.size != current.size) setQueue(next)
    }

    fun restoreQueue(items: List<MediaItem>) {
        if (state.value.media == null) mutableState.value = state.value.copy(queue = items)
    }

    fun move(item: MediaItem, offset: Int) {
        val queue = state.value.queue.toMutableList()
        val from = queue.indexOfFirst { it.id == item.id }
        val to = from + offset
        if (from >= 0 && to in queue.indices) {
            queue.add(to, queue.removeAt(from))
            setQueue(queue)
        }
    }

    fun remove(item: MediaItem) {
        if (item.id != state.value.media?.id) setQueue(state.value.queue.filterNot { it.id == item.id })
    }

    private fun setQueue(queue: List<MediaItem>) {
        mutableState.value = state.value.copy(queue = queue)
        saveQueue(queue)
    }

    private fun saveQueue(queue: List<MediaItem>) {
        scope.launch { app.store.saveQueue(queue) }
    }

    fun repeat(mode: RepeatMode) {
        mutableState.value = state.value.copy(repeat = mode)
    }

    fun seek(time: Long) {
        val state = state.value
        if (state.seekable && state.duration > 0) {
            val target = time.coerceIn(0, state.duration)
            session?.player?.setTime(target)
            progress.value = target
            if (!state.playing) savePosition()
        }
    }

    fun setRate(rate: Float) {
        if (rate in speedOptions) {
            session?.player?.setRate(rate)
            mutableState.value = state.value.copy(rate = rate)
        }
    }

    fun setAudio(id: Int) {
        val active = session ?: return
        if (active.player.setAudioTrack(id)) updateTracks(active)
    }

    fun setSubtitles(id: Int) {
        val active = session ?: return
        if (active.player.setSpuTrack(id)) updateTracks(active)
    }

    fun changeSubtitleDelay(stepMs: Long) {
        val active = session ?: return
        val delay = (state.value.subtitleDelayMs + stepMs).coerceIn(-5_000, 5_000)
        if (active.player.setSpuDelay(delay * 1_000)) mutableState.value = state.value.copy(subtitleDelayMs = delay)
    }

    fun chapter(index: Int) {
        val active = session ?: return
        val current = state.value
        val chapter = current.chapters.firstOrNull { it.index == index } ?: return
        if (current.seekable && current.duration > 0 && chapter.timeMs >= 0) {
            seek(chapter.timeMs)
        } else {
            active.player.setChapter(index)
        }
        mutableState.value = state.value.copy(chapterIndex = index)
    }

    fun setAspect(mode: AspectMode) {
        mutableState.value = state.value.copy(aspect = mode)
        session?.player?.setVideoScale(mode.toVlcScale())
    }

    fun addSubtitle(uri: Uri, format: String) {
        val active = session ?: return
        scope.launch {
            var copied: File? = null
            try {
                withContext(Dispatchers.IO) {
                    val suffix = format.lowercase().takeIf { it in setOf("srt", "ass", "ssa", "vtt", "sub", "ttml") } ?: "srt"
                    val file = File.createTempFile("dotplayer-subtitle-", ".$suffix", app.cacheDir)
                    copied = file
                    val input = app.contentResolver.openInputStream(uri) ?: throw IOException("Missing subtitle")
                    input.use { stream ->
                        file.outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val bytes = stream.read(buffer)
                                if (bytes < 0) break
                                total += bytes
                                if (total > 12 * 1024 * 1024) throw IOException("Subtitle size limit")
                                output.write(buffer, 0, bytes)
                            }
                        }
                    }
                }
                val file = copied ?: return@launch
                if (session === active) {
                    if (active.player.addSlave(IMedia.Slave.Type.Subtitle, file.absolutePath, true)) {
                        active.subtitles.add(file)
                        copied = null
                        notice("已导入外挂字幕")
                        updateTracks(active)
                    } else notice("无法加载此字幕文件")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice("无法读取此字幕文件")
            } finally {
                copied?.delete()
            }
        }
    }

    fun attach(view: VLCVideoLayout) {
        if (view === surface) return
        session?.player?.detachViews()
        surface = view
        attachActiveSurface()
    }

    fun detach(view: VLCVideoLayout) {
        if (view !== surface) return
        session?.player?.detachViews()
        surface = null
    }

    fun setVideoEnabled(enabled: Boolean) {
        if (videoEnabled == enabled) return
        videoEnabled = enabled
        if (enabled) attachActiveSurface() else session?.player?.detachViews()
    }

    private fun attachActiveSurface() {
        val active = session ?: return
        val view = surface ?: return
        if (videoEnabled && active.item.kind == MediaKind.Video) {
            active.player.attachViews(view, null, true, false)
            active.player.setVideoScale(state.value.aspect.toVlcScale())
        }
    }

    fun duck(enabled: Boolean) {
        volume = if (enabled) 30 else 100
        session?.player?.setVolume(volume)
    }

    fun fail(message: String) {
        expectsPlay = false
        savePosition()
        releaseSession()
        mutableState.value = state.value.copy(status = PlaybackStatus.Error, error = message)
    }

    private fun savePosition(completed: Boolean = false) {
        val active = session ?: return
        val current = state.value
        if (!active.started) return
        val finished = current.duration > 0 && progress.value >= current.duration - 1_500
        val time = if (completed || finished || !settings.resume) 0L else progress.value
        scope.launch { app.store.rememberPlayback(active.item, time, current.duration) }
    }

    private fun releaseSession() {
        val active = session ?: return
        session = null
        active.player.setEventListener(null)
        active.player.detachViews()
        active.player.stop()
        active.player.release()
        active.descriptor?.close()
        active.subtitles.forEach(File::delete)
    }
}

private fun AspectMode.toVlcScale() = when (this) {
    AspectMode.Fit -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
    AspectMode.Crop -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
    AspectMode.Stretch -> MediaPlayer.ScaleType.SURFACE_FILL
    AspectMode.Wide -> MediaPlayer.ScaleType.SURFACE_16_9
    AspectMode.Standard -> MediaPlayer.ScaleType.SURFACE_4_3
}
