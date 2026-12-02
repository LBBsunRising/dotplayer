package com.dotplayer.app

import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.SystemClock
import com.dotplayer.catalog.DiagnosticEvent
import com.dotplayer.demo.FilmTrackSettings
import com.dotplayer.demo.ResumeSeek
import com.dotplayer.demo.SubtitleFiles
import com.dotplayer.demo.TrackChoice
import com.dotplayer.demo.TrackRestore
import com.dotplayer.demo.prepareTrackLanguages
import com.dotplayer.demo.trackLanguage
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
    val audioTracks: List<TrackChoice> = emptyList(),
    val subtitleTracks: List<TrackChoice> = emptyList(),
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
        val resume: ResumeSeek,
        val trackRestore: TrackRestore?,
    ) {
        var started = false
        var lastProgressAt = 0L
        val subtitles = mutableListOf<File>()
        val subtitleFiles = SubtitleFiles()
        var subtitleLoad: Job? = null
        var restoreReady = false
        var restoringExternal = false
    }

    private val mutableState = MutableStateFlow(PlaybackState())
    val state = mutableState.asStateFlow()
    private val progress = MutableStateFlow(0L)
    val position = progress.asStateFlow()
    private var session: Session? = null
    private var opening: Job? = null
    private var savingTracks: Job? = null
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
                prepareTrackLanguages()
                val resumePosition = resumeAt ?: if (settings.resume) app.store.position(item.id) else 0L
                val restore = item.trackMemoryKey()?.let { id ->
                    savingTracks?.join()
                    app.store.tracks.restore(id).takeIf { it.pending }
                }
                val smbLocation = if (item.isSmb) item.uri.smbLocation() ?: throw IOException("Invalid SMB location") else null
                val smbLogin = smbLocation?.let { app.store.smbLogin(it) }
                if (!item.isNetwork && smbLocation == null) withContext(Dispatchers.IO) {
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
                    source.applySmbLogin(smbLogin)
                    source.setHWDecoderEnabled(decode != DecodeMode.Software, decode == DecodeMode.Hardware)
                    source.addOption(":subsdec-encoding=${settings.encoding}")
                    source.addOption(":freetype-rel-fontsize=${settings.subtitleSize}")
                    if (item.isNetwork || item.isSmb) source.addOption(":network-caching=1000")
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
                val active = Session(item, player, descriptor, softRetry, ResumeSeek(resumePosition), restore)
                session = active
                unownedPlayer = null
                descriptor = null
                player.setEventListener { event -> if (session === active) onEvent(active, event) }
                attachActiveSurface()
                player.setVolume(volume)
                app.diagnostics.record(DiagnosticEvent.MEDIA_OPEN, if (item.isSmb) 1 else 0)
                if (expectsPlay) player.play()
                else mutableState.value = state.value.copy(status = PlaybackStatus.Paused)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SecurityException) {
                app.diagnostics.record(DiagnosticEvent.MEDIA_ERROR, error = error)
                fail("无法读取文件。请通过系统文件选择器重新授权。")
            } catch (error: IOException) {
                app.diagnostics.record(DiagnosticEvent.MEDIA_ERROR, error = error)
                fail(if (item.isSmb) "无法读取 SMB 影片，请在影音库检查共享连接与账号。" else "暂时打不开这个文件，请检查存储设备或重新选择。")
            } catch (error: LinkageError) {
                app.diagnostics.record(DiagnosticEvent.NATIVE_LOAD, error = error)
                fail("设备无法加载播放引擎。")
            } catch (error: RuntimeException) {
                app.diagnostics.record(DiagnosticEvent.MEDIA_ERROR, error = error)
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
                val firstPlay = !active.started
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
                if (firstPlay) scheduleTrackRestore(active)
                savePosition()
            }
            MediaPlayer.Event.Paused -> {
                mutableState.value = current.copy(status = PlaybackStatus.Paused)
                savePosition()
            }
            MediaPlayer.Event.SeekableChanged -> {
                mutableState.value = current.copy(seekable = event.seekable)
            }
            MediaPlayer.Event.LengthChanged -> {
                mutableState.value = current.copy(duration = event.lengthChanged.coerceAtLeast(0))
            }
            MediaPlayer.Event.TimeChanged -> {
                val now = SystemClock.elapsedRealtime()
                if (now - active.lastProgressAt >= 150) {
                    active.lastProgressAt = now
                    val clock = event.timeChanged.coerceAtLeast(0)
                    val resume = active.resume.target(clock, current.duration, current.seekable, current.playing, 1_500)
                    if (resume != null) active.player.setTime(resume)
                    progress.value = resume ?: clock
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
                app.diagnostics.record(DiagnosticEvent.MEDIA_ERROR, event.type)
                val retry = !active.softRetry && settings.decode == DecodeMode.Auto && (active.descriptor != null || active.item.isSmb) &&
                    active.item.kind == MediaKind.Video && active.player.videoTracksCount > 0
                scope.launch {
                    if (session === active) {
                        if (retry) {
                            app.diagnostics.record(DiagnosticEvent.SOFTWARE_RETRY)
                            notice("正在尝试软件解码")
                            start(active.item, current.queue, progress.value, softRetry = true)
                        } else {
                            fail(when {
                                active.item.isNetwork -> "无法连接或播放该网络流。"
                                active.item.isSmb -> "无法播放 SMB 影片，请检查共享连接和文件读取权限。"
                                active.item.isDiscImage -> "无法播放此 ISO。请确认镜像内含可播放的 DVD 或蓝光视频。"
                                else -> "无法解码此媒体，可在设置中切换解码方式。"
                            })
                        }
                    }
                }
            }
        }
    }

    private fun updateTracks(active: Session) {
        val player = active.player
        var width = state.value.width
        var height = state.value.height
        val languages = mutableMapOf<Pair<Int, Int>, String>()
        var foundVideo = false
        val source = player.media
        if (source != null) {
            try {
                for (i in 0 until source.trackCount) {
                    val track = source.getTrack(i) ?: continue
                    track.language?.let { languages[track.type to track.id] = it }
                    if (!foundVideo && track is IMedia.VideoTrack && track.width > 0 && track.height > 0) {
                        width = track.width
                        height = track.height
                        foundVideo = true
                    }
                }
            } finally {
                source.release()
            }
        }
        val audio = player.audioTracks.orEmpty().map {
            val name = if (it.id == -1) "关闭" else it.name ?: "音轨 ${it.id}"
            TrackChoice(it.id, name, trackLanguage(languages[0 to it.id], name))
        }
        val subtitles = active.subtitleFiles.attach(player.spuTracks.orEmpty().filter { it.id >= 0 }.map {
            val name = it.name ?: "字幕 ${it.id}"
            TrackChoice(it.id, name, trackLanguage(languages[2 to it.id], name))
        }, player.spuTrack)
        if (active.restoreReady) restoreTracks(active, audio, subtitles)
        mutableState.value = state.value.copy(
            audioTracks = audio,
            subtitleTracks = subtitles,
            audioId = player.audioTrack,
            subtitleId = player.spuTrack,
            subtitleDelayMs = player.spuDelay / 1_000L,
            chapters = player.getChapters(-1).orEmpty().mapIndexed { index, chapter ->
                Chapter(index, chapter.name?.takeIf(String::isNotBlank) ?: "章节 ${index + 1}", chapter.timeOffset)
            },
            chapterIndex = player.chapter,
            width = width, height = height,
        )
    }

    private fun scheduleTrackRestore(active: Session) {
        val restore = active.trackRestore ?: return
        scope.launch {
            delay(350)
            if (session !== active) return@launch
            active.restoreReady = true
            val external = restore.remembered.subtitles?.takeIf { it.externalFile != null }
            if (restore.subtitlesPending && external != null && active.subtitleLoad?.isActive != true) {
                loadSubtitle(active, external, restoring = true)
            }
            updateTracks(active)
        }
    }

    private fun restoreTracks(active: Session, audio: List<TrackChoice>, subtitles: List<TrackChoice>) {
        val restore = active.trackRestore ?: return
        val player = active.player
        if (restore.audioPending) restore.audio(audio, player.audioTrack)?.let { id ->
            if (id == player.audioTrack || player.setAudioTrack(id)) restore.audioPending = false
        }
        if (restore.subtitlesPending && !active.restoringExternal) {
            restore.subtitles(subtitles, player.spuTrack)?.let { id ->
                if (id == player.spuTrack || player.setSpuTrack(id)) restore.subtitlesPending = false
            }
        }
        restore.subtitleDelayMs?.let { ms ->
            if (player.setSpuDelay(ms.coerceIn(-5_000, 5_000) * 1_000L)) restore.subtitleDelayMs = null
        }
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
        session?.resume?.cancel()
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
        val choice = state.value.audioTracks.firstOrNull { it.id == id } ?: return
        if (active.player.audioTrack == id || active.player.setAudioTrack(id)) {
            active.trackRestore?.audioPending = false
            rememberTracks(active) { it.copy(audio = choice) }
            updateTracks(active)
        }
    }

    fun setSubtitles(id: Int) {
        val active = session ?: return
        val choice = if (id == -1) TrackChoice(-1, "关闭") else state.value.subtitleTracks.firstOrNull { it.id == id } ?: return
        if (active.player.spuTrack == id || active.player.setSpuTrack(id)) {
            active.trackRestore?.subtitlesPending = false
            active.subtitleLoad?.cancel()
            active.restoringExternal = false
            rememberTracks(active) { it.copy(subtitles = choice) }
            updateTracks(active)
        }
    }

    fun changeSubtitleDelay(stepMs: Long) {
        val active = session ?: return
        val delay = (state.value.subtitleDelayMs + stepMs).coerceIn(-5_000, 5_000)
        if (active.player.setSpuDelay(delay * 1_000)) {
            active.trackRestore?.subtitleDelayMs = null
            rememberTracks(active) { it.copy(subtitleDelayMs = delay.toInt()) }
            mutableState.value = state.value.copy(subtitleDelayMs = delay)
        }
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

    fun addSubtitle(uri: Uri, name: String) {
        val active = session ?: return
        active.trackRestore?.subtitlesPending = false
        loadSubtitle(active, TrackChoice.external(name, uri.toString()), restoring = false)
    }

    private fun loadSubtitle(active: Session, choice: TrackChoice, restoring: Boolean) {
        val uri = choice.externalFile?.let(Uri::parse) ?: return
        if (uri.scheme !in setOf("content", "file")) return
        active.subtitleLoad?.cancel()
        active.restoringExternal = restoring
        active.subtitleLoad = scope.launch {
            var copied: File? = null
            try {
                withContext(Dispatchers.IO) {
                    val format = fileFormat(choice.name)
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
                    val before = state.value.subtitleTracks
                    if (active.player.addSlave(IMedia.Slave.Type.Subtitle, file.absolutePath, true)) {
                        active.subtitles.add(file)
                        active.subtitleFiles.added(choice, before)
                        active.trackRestore?.subtitlesPending = false
                        copied = null
                        if (!restoring) {
                            if (active.item.trackMemoryKey() != null) app.library.retain(uri)
                            rememberTracks(active) { it.copy(subtitles = choice) }
                            notice("已导入外挂字幕")
                        }
                        updateTracks(active)
                    } else if (!restoring) notice("无法加载此字幕文件")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!restoring) notice("无法读取此字幕文件")
            } finally {
                copied?.delete()
                if (restoring && session === active) {
                    active.restoringExternal = false
                    if (active.trackRestore?.subtitlesPending == true) updateTracks(active)
                }
            }
        }
    }

    private fun rememberTracks(active: Session, change: (FilmTrackSettings) -> FilmTrackSettings) {
        val id = active.item.trackMemoryKey() ?: return
        val previous = savingTracks
        savingTracks = scope.launch {
            previous?.join()
            try {
            app.store.tracks.remember(id, change)
            } catch (_: IOException) {
                notice("无法保存此影片的音轨和字幕设置。")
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
        if (!active.started || (active.resume.pending && !completed)) return
        val finished = current.duration > 0 && progress.value >= current.duration - 1_500
        val time = if (completed || finished || !settings.resume) 0L else progress.value
        scope.launch { app.store.rememberPlayback(active.item, time, current.duration) }
    }

    private fun releaseSession() {
        val active = session ?: return
        session = null
        active.subtitleLoad?.cancel()
        active.player.setEventListener(null)
        active.player.detachViews()
        active.player.stop()
        active.player.release()
        active.descriptor?.close()
        active.subtitles.forEach(File::delete)
    }
}

private fun MediaItem.trackMemoryKey(): String? = id.takeUnless { isNetwork || isSample }

private fun AspectMode.toVlcScale() = when (this) {
    AspectMode.Fit -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
    AspectMode.Crop -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
    AspectMode.Stretch -> MediaPlayer.ScaleType.SURFACE_FILL
    AspectMode.Wide -> MediaPlayer.ScaleType.SURFACE_16_9
    AspectMode.Standard -> MediaPlayer.ScaleType.SURFACE_4_3
}
