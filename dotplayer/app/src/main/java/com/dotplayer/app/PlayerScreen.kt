package com.dotplayer.app

import android.app.Activity
import android.media.AudioManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.videolan.libvlc.util.VLCVideoLayout
import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.Locale

private val CanvasColor = Color(0xFF040404)
private val ControlBackground = Color(0xCA090909)
private val ControlBorder = Color(0x3DFFFFFF)
private const val HideAfterMs = 3_000L
private const val PlayControlAlpha = .83f
private val PlayMarkOffset = IntOffset(501, 429)
private val PlayMarkSize = IntSize(333, 372)

// This outline follows the central mark in launcher_art.png in cropped image coordinates.
private val PlayMarkOutline = Path().apply {
    moveTo(40f, 0f)
    cubicTo(15f, 0f, 3f, 19f, 1f, 48f)
    cubicTo(0f, 100f, 1f, 270f, 2f, 340f)
    cubicTo(4f, 362f, 16f, 370f, 32f, 371f)
    cubicTo(41f, 372f, 52f, 369f, 61f, 365f)
    lineTo(315f, 215f)
    cubicTo(338f, 199f, 338f, 175f, 314f, 155f)
    lineTo(117f, 37f)
    cubicTo(83f, 16f, 61f, 0f, 40f, 0f)
    close()
}

private enum class PlayerPanel(val title: String) {
    Speed("播放倍速"),
    Subtitles("字幕"),
    Audio("音轨"),
    Aspect("画面比例"),
    Queue("播放队列"),
    Chapters("章节"),
}

@Composable
private fun PlayerHeader(media: MediaItem, onBack: () -> Unit, onLock: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        GlyphButton("arrow_back", "返回", onBack, tint = OnArtwork, background = ControlBackground, border = ControlBorder)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(media.title, color = OnArtwork, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val type = when {
                media.isSample -> "内置样片"
                media.isSmb -> "SMB 共享"
                media.isNetwork -> "网络流"
                else -> "本地文件"
            }
            Text(
                listOf(media.format, media.quality, type).filter(String::isNotBlank).joinToString(" · "),
                color = ArtworkMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        GlyphButton("lock_open", "锁定控件", onLock, tint = OnArtwork, background = ControlBackground, border = ControlBorder)
    }
}

@Composable
private fun PlayPauseControl(
    artwork: ImageBitmap,
    playing: Boolean,
    compactHeight: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    Canvas(
        modifier.size(if (compactHeight) 68.dp else 78.dp)
            .semantics { contentDescription = if (playing) "暂停" else "播放" }
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onToggle),
    ) {
        val height = size.minDimension * .68f
        val top = center.y - height / 2
        if (playing) {
            val bar = height * .22f
            val gap = height * .18f
            val left = center.x - bar - gap / 2
            val color = OnArtwork.copy(alpha = PlayControlAlpha)
            val corner = CornerRadius(bar * .22f)
            drawRoundRect(color, Offset(left, top), Size(bar, height), corner)
            drawRoundRect(color, Offset(left + bar + gap, top), Size(bar, height), corner)
        } else {
            val factor = height / PlayMarkSize.height
            val left = center.x - PlayMarkSize.width * factor / 2
            withTransform({
                translate(left, top)
                scale(factor, factor, pivot = Offset.Zero)
            }) {
                clipPath(PlayMarkOutline) {
                    drawImage(artwork, srcOffset = PlayMarkOffset, srcSize = PlayMarkSize, alpha = PlayControlAlpha)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerTimeline(key: String, model: PlayerViewModel, onDragging: (Boolean) -> Unit, onActivity: () -> Unit) {
    val duration = model.playback.duration
    val position = model.positionMs
    var draft by remember(key) { mutableStateOf<Float?>(null) }
    val fraction = draft ?: if (duration > 0) position.toDouble().div(duration).toFloat() else 0f
    val shownTime = (fraction * duration).toLong()
    val showHours = duration >= 3_600_000
    val sliderState = remember(key) { SliderState() }
    SideEffect { sliderState.value = fraction.coerceIn(0f, 1f) }
    Slider(
        state = sliderState,
        onValueChange = {
            draft = it
            onDragging(true)
        },
        onValueChangeFinished = {
            draft?.let { model.controller?.seek((it * duration).toLong()) }
            draft = null
            onDragging(false)
            onActivity()
        },
        enabled = duration > 0 && model.playback.seekable,
        modifier = Modifier.fillMaxWidth().height(48.dp).semantics {
            contentDescription = "播放进度"
            stateDescription = timeText(shownTime, showHours)
        },
        colors = SliderDefaults.colors(thumbColor = PrimaryControl, activeTrackColor = PrimaryControl, inactiveTrackColor = Color(0x65FFFFFF)),
        thumb = {
            Box(
                Modifier.size(14.dp).background(if (duration > 0) PrimaryControl else Color(0x65FFFFFF), CircleShape)
                    .border(2.dp, CanvasColor, CircleShape),
            )
        },
        track = { timeline ->
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color(0x58FFFFFF))) {
                Box(Modifier.fillMaxWidth(timeline.value.coerceIn(0f, 1f)).fillMaxHeight().background(PrimaryControl, CircleShape))
            }
        },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(timeText(shownTime, showHours), color = OnArtwork, fontSize = 12.sp, fontFamily = NumericFont)
        Text(timeText(duration, showHours), color = OnArtwork, fontSize = 12.sp, fontFamily = NumericFont)
    }
}

@Composable
private fun PlayerActions(
    media: MediaItem,
    model: PlayerViewModel,
    portrait: Boolean,
    onRotate: () -> Unit,
    onPanel: (PlayerPanel) -> Unit,
) {
    val showPictureOptions = media.kind == MediaKind.Video
    val hasQueue = model.playback.queue.isNotEmpty()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        val chapterButton = model.playback.chapters.isNotEmpty()
        val slotCount = 3 + (if (showPictureOptions) 2 else 0) + (if (hasQueue) 1 else 0) + (if (chapterButton) 1 else 0)
        val cellWidth = (maxWidth / slotCount).coerceIn(48.dp, if (portrait) 68.dp else 78.dp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            val rateLabel = if ((model.playback.rate * 10) % 1f == 0f) "%.1f×" else "%.2f×"
            PlayerTool("倍速", cellWidth, value = rateLabel.format(Locale.ROOT, model.playback.rate)) { onPanel(PlayerPanel.Speed) }
            if (showPictureOptions) {
                PlayerTool("字幕", cellWidth, glyph = "subtitles") { onPanel(PlayerPanel.Subtitles) }
                PlayerTool("比例", cellWidth, glyph = "aspect_ratio") { onPanel(PlayerPanel.Aspect) }
            }
            PlayerTool("音轨", cellWidth, glyph = "audiotrack") { onPanel(PlayerPanel.Audio) }
            if (chapterButton) PlayerTool("章节", cellWidth, glyph = "view_list") { onPanel(PlayerPanel.Chapters) }
            if (hasQueue) {
                PlayerTool("队列", cellWidth, glyph = "queue_music") { onPanel(PlayerPanel.Queue) }
            }
            PlayerTool(if (portrait) "横屏" else "竖屏", cellWidth,
                glyph = if (portrait) "fullscreen" else "fullscreen_exit", onClick = onRotate)
        }
    }
}

@Composable
private fun PlayerTool(label: String, width: Dp, glyph: String = "", value: String = "", onClick: () -> Unit) {
    Column(
        Modifier.width(width).heightIn(min = 49.dp).clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        if (glyph.isNotEmpty()) {
            Glyph(glyph, OnArtwork, 21.sp)
        } else {
            Box(Modifier.heightIn(min = 21.dp), contentAlignment = Alignment.Center) {
                Text(value, color = OnArtwork, fontFamily = NumericFont, fontSize = 14.sp)
            }
        }
        Text(label, color = ArtworkMuted, fontSize = 11.sp)
    }
}

@Composable
fun PlayerScreen(media: MediaItem, model: PlayerViewModel, onRotate: () -> Unit, pipSupported: Boolean, onPip: () -> Unit) {
    val state = model.playback
    val playArtwork = ImageBitmap.imageResource(R.drawable.launcher_art)
    val context = LocalContext.current
    val activity = context as? Activity
    var visible by rememberSaveable(media.id) { mutableStateOf(true) }
    var locked by rememberSaveable(media.id) { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    var dragging by remember(media.id) { mutableStateOf(false) }
    var gestureHint by remember(media.id) { mutableStateOf("") }
    var savedRate by remember(media.id) { mutableStateOf<Float?>(null) }
    var panel by rememberSaveable(media.id) { mutableStateOf<PlayerPanel?>(null) }
    val subtitles = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importSubtitle(uri)
    }

    fun reveal() {
        visible = true
        interaction++
    }

    BackHandler {
        if (panel != null) panel = null else model.leavePlayer()
    }
    LaunchedEffect(visible, state.playing, interaction, panel, dragging, locked, model.settings.autoHide, savedRate, model.pip) {
        if (visible && state.playing && panel == null && !dragging && !locked && savedRate == null && model.settings.autoHide && !model.pip) {
            delay(HideAfterMs)
            visible = false
        }
    }
    LaunchedEffect(state.status, model.pip) {
        if (!state.playing && !locked && !model.pip) visible = true
        if (model.pip) panel = null
    }
    DisposableEffect(activity) {
        val window = activity?.window
        val previous = window?.attributes?.screenBrightness
        onDispose {
            if (window != null && previous != null) window.attributes = window.attributes.apply { screenBrightness = previous }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(CanvasColor)) {
        val portrait = maxHeight > maxWidth
        val compactHeight = maxHeight < 480.dp
        val controlsShowing = visible && !locked && !model.pip
        val controller = model.controller
        val error = state.error

        if (media.kind == MediaKind.Video && controller != null) {
            key(controller) {
                AndroidView(
                    factory = { VLCVideoLayout(it).also(controller::attach) },
                    modifier = Modifier.matchParentSize(),
                    onRelease = controller::detach,
                )
            }
        } else if (media.kind == MediaKind.Audio) {
            Box(
                Modifier.align(Alignment.Center).size(if (compactHeight) 120.dp else 156.dp)
                    .clip(RoundedCornerShape(24.dp)).background(cinema.raised).border(1.dp, cinema.line, RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Glyph("music_note", PrimaryControl, 61.sp, filled = true)
            }
        }

        if (!model.pip && !locked) {
            val gestures = model.settings.gestures
            val tapArea = Modifier.matchParentSize().pointerInput(media.id, gestures) {
                detectTapGestures(
                    onTap = { visible = !visible },
                    onDoubleTap = { model.service?.togglePlayback(); reveal() },
                    onLongPress = if (gestures) ({
                        if (model.playback.playing) {
                            savedRate = model.playback.rate
                            model.controller?.setRate(2f)
                            gestureHint = "2×"
                        }
                    }) else null,
                    onPress = {
                        try {
                            tryAwaitRelease()
                        } finally {
                            val restore = savedRate
                            if (restore != null && model.playback.media?.id == media.id) model.controller?.setRate(restore)
                            savedRate = null
                            gestureHint = ""
                        }
                    },
                )
            }
            val area = if (gestures) tapArea.playerDrag(
                activity, media.id, model,
                onBegin = {
                    dragging = true
                    reveal()
                },
                onHint = { gestureHint = it },
                onFinish = {
                    dragging = false
                    gestureHint = ""
                    reveal()
                },
            ) else tapArea
            Box(area)
        }

        AnimatedVisibility(
            visible = controlsShowing, enter = fadeIn(tween(150)), exit = fadeOut(tween(150)),
            modifier = Modifier.matchParentSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    0f to Color(0xEA040404), .25f to Color(0x14040404), .55f to Color.Transparent,
                    .72f to Color(0x41040404), 1f to Color(0xF3040404),
                )))
                Box(Modifier.align(Alignment.TopCenter)) {
                    PlayerHeader(media, model::leavePlayer, { locked = true; panel = null })
                }
                if (pipSupported && media.kind == MediaKind.Video) {
                    GlyphButton(
                        "desktop_windows", "画中画", onPip,
                        modifier = Modifier.align(Alignment.TopEnd)
                            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .padding(top = 9.dp, end = 69.dp),
                        tint = OnArtwork, background = ControlBackground, border = ControlBorder,
                    )
                }
                if (error == null && state.status != PlaybackStatus.Opening) {
                    PlayPauseControl(
                        playArtwork, state.playing, compactHeight,
                        Modifier.align(Alignment.Center).offset(y = if (portrait) (-18).dp else (-24).dp),
                    ) {
                        reveal()
                        model.service?.togglePlayback()
                    }
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(horizontal = if (portrait) 16.dp else 28.dp)
                        .padding(bottom = if (compactHeight) 6.dp else 16.dp),
                ) {
                    if (media.isNetwork && state.duration <= 0 && !state.seekable && state.status != PlaybackStatus.Opening) {
                        Text("直播流", color = ArtworkMuted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 5.dp))
                    } else {
                        PlayerTimeline(media.id, model, { dragging = it }, ::reveal)
                    }
                    PlayerActions(
                        media, model, portrait,
                        onRotate = { reveal(); onRotate() },
                        onPanel = { reveal(); panel = it },
                    )
                }
            }
        }
        if (gestureHint.isNotBlank() && !model.pip) {
            Text(gestureHint, color = OnArtwork, fontFamily = NumericFont, fontSize = 19.sp,
                modifier = Modifier.align(Alignment.TopCenter)
                    .padding(top = if (compactHeight) 73.dp else 100.dp)
                    .background(ControlBackground, RoundedCornerShape(11.dp)).padding(horizontal = 14.dp, vertical = 8.dp))
        }
        if (state.status == PlaybackStatus.Opening && error == null && !model.pip) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp), color = PrimaryControl, strokeWidth = 2.dp)
        }
        if (locked && !model.pip) {
            GlyphButton("lock", "解锁控件", { locked = false; reveal() },
                modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.displayCutout).padding(14.dp),
                tint = OnArtwork, background = ControlBackground, border = ControlBorder)
        }
        if (error != null && !model.pip) {
            Column(
                Modifier.align(Alignment.Center).widthIn(max = 330.dp).padding(20.dp)
                    .background(cinema.raised, RoundedCornerShape(15.dp)).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Glyph("error_outline", OnArtwork, 28.sp)
                Text(error, textAlign = TextAlign.Center, color = ArtworkMuted)
                TextButton(onClick = { model.service?.togglePlayback() }) { Text("重试") }
            }
        }
    }

    panel?.let { current ->
        PlayerOptions(current, model, onSubtitle = {
            panel = null
            subtitles.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream", "application/ssa"))
        }, dismiss = {
            panel = null
            reveal()
        })
    }
}

private enum class DragControl { Seek, Brightness, Volume, None }

private fun Modifier.playerDrag(
    activity: Activity?,
    mediaId: String,
    model: PlayerViewModel,
    onBegin: () -> Unit,
    onHint: (String) -> Unit,
    onFinish: () -> Unit,
): Modifier = pointerInput(mediaId) {
    var total = Offset.Zero
    var origin = Offset.Zero
    var start = 0L
    var target = 0L
    var brightness = .5f
    var startVolume = 0
    var control: DragControl? = null
    val audio = activity?.getSystemService(AudioManager::class.java)
    val maxVolume = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1
    val threshold = 24.dp.toPx()
    detectDragGestures(
        onDragStart = { touch ->
            total = Offset.Zero
            origin = touch
            start = model.positionMs
            target = start
            control = null
            startVolume = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            val windowBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
            brightness = if (windowBrightness >= 0) windowBrightness else activity?.let {
                runCatching { Settings.System.getInt(it.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(.5f)
            } ?: .5f
        },
        onDrag = { event, delta ->
            event.consume()
            total += delta
            if (control == null && maxOf(abs(total.x), abs(total.y)) >= threshold) {
                control = when {
                    abs(total.x) >= abs(total.y) && model.playback.seekable -> DragControl.Seek
                    abs(total.y) > abs(total.x) && origin.x < size.width / 3f && activity != null -> DragControl.Brightness
                    abs(total.y) > abs(total.x) && origin.x > size.width * 2 / 3f && audio != null -> DragControl.Volume
                    else -> DragControl.None
                }
                if (control != DragControl.None) onBegin()
            }
            when (control) {
                DragControl.Seek -> {
                    val length = model.playback.duration.coerceAtLeast(0)
                    val span = (length * .6f).coerceIn(30_000f, 600_000f)
                    target = (start + (total.x / size.width * span).toLong()).coerceIn(0, length)
                    onHint(timeText(target))
                }
                DragControl.Brightness -> {
                    val next = (brightness - total.y / size.height).coerceIn(.05f, 1f)
                    activity?.window?.let { window -> window.attributes = window.attributes.apply { screenBrightness = next } }
                    onHint("亮度 ${(next * 100).roundToInt()}%")
                }
                DragControl.Volume -> {
                    val next = (startVolume - (total.y / size.height * maxVolume).roundToInt()).coerceIn(0, maxVolume)
                    if (next != audio?.getStreamVolume(AudioManager.STREAM_MUSIC)) {
                        runCatching { audio?.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0) }
                    }
                    onHint("音量 ${next * 100 / maxVolume}%")
                }
                else -> Unit
            }
        },
        onDragEnd = {
            if (control == DragControl.Seek) model.controller?.seek(target)
            onFinish()
        },
        onDragCancel = onFinish,
    )
}

@Composable
private fun PlayerOptions(panel: PlayerPanel, model: PlayerViewModel, onSubtitle: () -> Unit, dismiss: () -> Unit) {
    val state = model.playback
    val controller = model.controller
    PlayerSheet(panel.title, dismiss) {
        when (panel) {
            PlayerPanel.Speed -> speedOptions.forEach { speed ->
                SheetOption(speed.toString().removeSuffix(".0") + "×", state.rate == speed) {
                    controller?.setRate(speed)
                    dismiss()
                }
            }
            PlayerPanel.Audio -> {
                if (state.audioTracks.isEmpty()) Text("此媒体没有可切换的音轨。", color = cinema.muted, modifier = Modifier.padding(12.dp))
                state.audioTracks.forEach { track ->
                    SheetOption(track.name, state.audioId == track.id) { controller?.setAudio(track.id); dismiss() }
                }
            }
            PlayerPanel.Subtitles -> {
                SheetOption("关闭", state.subtitleId < 0) { controller?.setSubtitles(-1); dismiss() }
                state.subtitleTracks.forEach { track ->
                    SheetOption(track.name, state.subtitleId == track.id) { controller?.setSubtitles(track.id); dismiss() }
                }
                SheetOption("导入外挂字幕", false, onSubtitle)
                Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("字幕延迟 ${state.subtitleDelayMs} ms", color = cinema.muted, modifier = Modifier.weight(1f))
                    TextButton(onClick = { controller?.changeSubtitleDelay(-100) }) { Text("−100") }
                    TextButton(onClick = { controller?.changeSubtitleDelay(100) }) { Text("+100") }
                }
            }
            PlayerPanel.Aspect -> AspectMode.entries.forEach { mode ->
                SheetOption(mode.title, state.aspect == mode) { controller?.setAspect(mode); dismiss() }
            }
            PlayerPanel.Chapters -> state.chapters.forEach { chapter ->
                SheetOption("${chapter.title} · ${timeText(chapter.timeMs)}", state.chapterIndex == chapter.index) {
                    controller?.chapter(chapter.index)
                    dismiss()
                }
            }
            PlayerPanel.Queue -> {
                val repeats = RepeatMode.entries
                TextButton(onClick = { controller?.repeat(repeats[(state.repeat.ordinal + 1) % repeats.size]) }) {
                    Text("循环 · ${state.repeat.title}")
                }
                state.queue.forEachIndexed { index, item ->
                    val active = item.id == state.media?.id
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            SheetOption(item.title, active) { model.service?.choose(item); dismiss() }
                        }
                        GlyphButton("arrow_back", "上移 ${item.title}", { controller?.move(item, -1) }, enabled = index > 0)
                        GlyphButton("arrow_forward", "下移 ${item.title}", { controller?.move(item, 1) }, enabled = index < state.queue.lastIndex)
                        GlyphButton("close", "从队列移除 ${item.title}", { controller?.remove(item) }, enabled = !active)
                    }
                }
            }
        }
    }
}
