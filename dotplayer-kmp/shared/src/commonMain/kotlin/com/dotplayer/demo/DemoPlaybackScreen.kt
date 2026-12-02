package com.dotplayer.demo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dotplayer.demo.resources.Res
import com.dotplayer.demo.resources.dotplayer_logo
import com.dotplayer.demo.resources.mountain_still
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.jetbrains.compose.resources.imageResource
import org.jetbrains.compose.resources.painterResource

private const val controlAlpha = .83f
private val markOffset = IntOffset(501, 429)
private val markSize = IntSize(333, 372)

// This follows the central triangle in the approved launcher art.
private val markOutline = Path().apply {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DemoPlaybackScreen(
    clip: Clip, player: DemoPlayer, back: () -> Unit,
    fullScreen: (() -> Unit)?, isFullScreen: Boolean, modifier: Modifier,
    openSubtitle: () -> Unit, onPlayback: (Playback) -> Unit,
    queue: List<Clip>, playClips: (List<Clip>, Int) -> Unit,
) {
    var snapshot by remember(clip) { mutableStateOf(player.snapshot()) }
    var controls by remember(clip) { mutableStateOf(true) }
    var interaction by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var showOptions by remember(clip) { mutableStateOf(false) }
    val report by rememberUpdatedState(onPlayback)
    LaunchedEffect(clip, player) {
        while (isActive) {
            snapshot = player.snapshot()
            report(snapshot)
            delay(120)
        }
    }
    LaunchedEffect(snapshot.playing, interaction, dragging != null, showOptions) {
        if (!snapshot.playing) controls = true
        if (snapshot.playing && dragging == null && !showOptions) {
            delay(3_000)
            controls = false
        }
    }
    val artwork = imageResource(Res.drawable.dotplayer_logo)
    BoxWithConstraints(modifier.fillMaxSize().background(Color(0xFF050505))) {
        val compact = maxHeight < 480.dp || maxWidth < 650.dp
        if (clip.address == null) {
            Image(painterResource(Res.drawable.mountain_still), null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
        }
        player.Video(Modifier.matchParentSize())
        Box(Modifier.matchParentSize().clickable(
            interactionSource = null, indication = null,
            onClick = { controls = !controls; interaction++ },
        ))
        if (controls || snapshot.issue != null) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(118.dp)
                .background(Brush.verticalGradient(listOf(Color(0xD0000000), Color.Transparent))))
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = if (compact) 10.dp else 21.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconAction("arrow_back", "返回影音墙", Color.White, back)
                Column(Modifier.weight(1f)) {
                    Text(clip.title, color = Color.White, fontWeight = FontWeight.SemiBold,
                        fontSize = if (compact) 17.sp else 23.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val source = when {
                        clip.address == null -> "内置样片"
                        clip.address.startsWith("\\\\") -> "SMB 共享"
                        isStream(clip.address) -> "网络流"
                        else -> "本地文件"
                    }
                    Text(source,
                        color = Color.White.copy(alpha = .7f), fontSize = 12.sp)
                }
                IconAction("settings", "播放设置", Color.White) { showOptions = true; interaction++ }
                if (fullScreen != null) {
                    IconAction(
                        if (isFullScreen) "fullscreen_exit" else "fullscreen",
                        if (isFullScreen) "退出全屏" else "全屏",
                        Color.White,
                    ) { fullScreen(); interaction++ }
                }
            }
            if (snapshot.issue == null) {
                PlayPauseMark(artwork, snapshot.playing, Modifier.align(Alignment.Center).size(if (compact) 66.dp else 83.dp)) {
                    player.toggle()
                    interaction++
                }
            } else {
                Text(snapshot.issue.orEmpty(), color = Color.White,
                    modifier = Modifier.align(Alignment.Center).background(Color(0xBA101010)).padding(12.dp))
            }
            if (snapshot.duration > 0) {
                val progress = dragging ?: (snapshot.position.toFloat() / snapshot.duration).coerceIn(0f, 1f)
                Box(Modifier.align(Alignment.BottomCenter).height(117.dp).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDC000000)))))
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(
                    horizontal = if (compact) 17.dp else 32.dp, vertical = 15.dp,
                )) {
                    Slider(
                        value = progress,
                        onValueChange = { dragging = it; interaction++ },
                        onValueChangeFinished = {
                            dragging?.let { player.seek((snapshot.duration * it).toLong()) }
                            dragging = null
                            interaction++
                        },
                        modifier = Modifier.fillMaxWidth(),
                        thumb = { Box(Modifier.size(11.dp).background(Color.White, CircleShape)) },
                        track = {
                            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape)
                                .background(Color.White.copy(alpha = .36f))) {
                                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color.White))
                            }
                        },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(timeLabel((snapshot.duration * progress).toLong()), color = Color.White, fontFamily = inter(), fontSize = 12.sp)
                        Text(timeLabel(snapshot.duration), color = Color.White.copy(alpha = .8f), fontFamily = inter(), fontSize = 12.sp)
                    }
                }
            }
        }
    }
    if (showOptions) {
        PlayerOptions(clip, player, queue, playClips, openSubtitle) { showOptions = false; interaction++ }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerOptions(
    clip: Clip, player: DemoPlayer, queue: List<Clip>, playClips: (List<Clip>, Int) -> Unit,
    openSubtitle: () -> Unit, dismiss: () -> Unit,
) {
    var options by remember(player) { mutableStateOf(player.options()) }
    var volumeDraft by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        while (isActive) {
            options = player.options()
            delay(600)
        }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("播放设置") },
        text = {
            Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("音量 · ${volumeDraft?.toInt() ?: options.volume}%")
                Slider(
                    value = volumeDraft ?: options.volume.toFloat(),
                    onValueChange = { volumeDraft = it; player.volume(it.toInt()) },
                    onValueChangeFinished = { options = player.options(); volumeDraft = null },
                    valueRange = 0f..100f,
                )
                Text("倍速")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f).forEach { rate ->
                        FilterChip(
                            selected = options.rate == rate,
                            onClick = { player.speed(rate); options = player.options() },
                            label = { Text("${rate}×", fontSize = 11.sp, maxLines = 1) },
                        )
                    }
                }
                HorizontalDivider()
                if (options.audio.isNotEmpty()) {
                    Text("音轨", fontWeight = FontWeight.SemiBold)
                    TrackRows(options.audio, options.selectedAudio) { player.audio(it); options = player.options() }
                }
                Text("字幕", fontWeight = FontWeight.SemiBold)
                TrackRows(options.subtitles, options.selectedSubtitle) { player.subtitles(it); options = player.options() }
                TextButton(onClick = openSubtitle) { Text("加载外挂字幕") }
                if (options.selectedSubtitle >= 0) {
                    Text("字幕延迟 · ${options.subtitleDelayMs} ms")
                    Row {
                        TextButton(onClick = { player.subtitleDelay(options.subtitleDelayMs - 250); options = player.options() }) { Text("−250 ms") }
                        TextButton(onClick = { player.subtitleDelay(0); options = player.options() }) { Text("重置") }
                        TextButton(onClick = { player.subtitleDelay(options.subtitleDelayMs + 250); options = player.options() }) { Text("+250 ms") }
                    }
                }
                if (options.chapters > 1) {
                    HorizontalDivider()
                    Text("光盘章节", fontWeight = FontWeight.SemiBold)
                    TrackRows((0 until options.chapters).map { TrackChoice(it, "第 ${it + 1} 章") }, options.chapter) {
                        player.chapter(it)
                        options = player.options()
                    }
                }
                if (queue.size > 1) {
                    HorizontalDivider()
                    Text("播放队列", fontWeight = FontWeight.SemiBold)
                    queue.forEachIndexed { index, item ->
                        TextButton(onClick = { dismiss(); playClips(queue, index) }, enabled = item != clip) {
                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("完成") } },
    )
}

@Composable
private fun TrackRows(tracks: List<TrackChoice>, selected: Int, select: (Int) -> Unit) {
    tracks.forEach { choice ->
        TextButton(onClick = { select(choice.id) }) {
            Text(choice.name, color = if (choice.id == selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (choice.id == selected) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

@Composable
private fun PlayPauseMark(artwork: ImageBitmap, playing: Boolean, modifier: Modifier, toggle: () -> Unit) {
    Canvas(modifier.semantics { contentDescription = if (playing) "暂停" else "播放" }
        .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = toggle)) {
        val height = size.minDimension * .68f
        val top = center.y - height / 2
        if (playing) {
            val bar = height * .22f
            val gap = height * .18f
            val left = center.x - bar - gap / 2
            val color = Color.White.copy(alpha = controlAlpha)
            val corner = CornerRadius(bar * .22f)
            drawRoundRect(color, Offset(left, top), Size(bar, height), corner)
            drawRoundRect(color, Offset(left + bar + gap, top), Size(bar, height), corner)
        } else {
            val factor = height / markSize.height
            withTransform({
                translate(center.x - markSize.width * factor / 2, top)
                scale(factor, factor, Offset.Zero)
            }) {
                clipPath(markOutline) {
                    drawImage(artwork, srcOffset = markOffset, srcSize = markSize, alpha = controlAlpha)
                }
            }
        }
    }
}

private fun timeLabel(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
