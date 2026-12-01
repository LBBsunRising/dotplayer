package com.dotplayer.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val CardShape = RoundedCornerShape(16.dp)
internal val TileShape = RoundedCornerShape(12.dp)
internal val ContentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)

@Composable
internal fun GalleryArtwork(
    media: MediaItem,
    model: PlayerViewModel,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
) {
    val colors = cinema
    if (media.artwork != 0) {
        Image(painterResource(media.artwork), null, modifier, alignment = alignment, contentScale = ContentScale.Crop)
        return
    }
    val thumbnail by produceState<android.graphics.Bitmap?>(null, media.id) {
        value = model.library.thumbnail(media)
    }
    val bitmap = thumbnail
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), null, modifier, alignment = alignment, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(colors.raised), contentAlignment = Alignment.Center) {
            Glyph(if (media.kind == MediaKind.Audio) "music_note" else "movie", colors.muted, 28.sp)
        }
    }
}

@Composable
internal fun PlayerNavigation(page: Page, onNavigate: (Page) -> Unit) {
    val colors = cinema
    Column(Modifier.fillMaxWidth().background(colors.navigation)) {
        HorizontalDivider(color = colors.line)
        Row(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 5.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Page.entries.forEach { item ->
                val active = item == page
                val tint = if (active) colors.accent else colors.muted
                Column(
                    modifier = Modifier.weight(1f).heightIn(min = 54.dp)
                        .clip(TileShape).background(if (active) colors.wash else Color.Transparent)
                        .selectable(selected = active, role = Role.Tab, onClick = { onNavigate(item) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    Glyph(item.glyph, tint, 22.sp, filled = active)
                    Text(item.title, color = tint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun SectionHeading(title: String, actionTitle: String? = null, onClick: () -> Unit = {}) {
    val colors = cinema
    Row(
        Modifier.fillMaxWidth().heightIn(min = 42.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (actionTitle != null) {
            TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 3.dp)) {
                Text(actionTitle, color = colors.muted, fontSize = 13.sp)
                Glyph("chevron_right", colors.muted, 17.sp)
            }
        }
    }
}

@Composable
internal fun ContinueCard(media: MediaItem, position: Long, model: PlayerViewModel) {
    val liked = model.isFavorite(media)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 254.dp).clip(CardShape)
            .background(Color(0xFF171717)).border(1.dp, Color(0x34FFFFFF), CardShape),
        contentAlignment = Alignment.BottomStart,
    ) {
        GalleryArtwork(media, model, Modifier.matchParentSize(), Alignment.CenterEnd)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color(0xD2090909), Color(0x00090909)))))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE1090909)))))
        Column(Modifier.padding(18.dp).widthIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(media.title, color = OnArtwork, fontSize = 33.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${media.format} · ${media.quality} · ${timeText(media.lengthMs)}", color = ArtworkMuted, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
            Column(Modifier.widthIn(max = 250.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ProgressLine(if (media.lengthMs > 0) position.toFloat() / media.lengthMs else 0f, Color(0x55FFFFFF), Modifier.height(4.dp).clip(CircleShape))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(timeText(position), color = OnArtwork, fontFamily = NumericFont, fontSize = 12.sp)
                    Text("剩余 ${timeText(media.lengthMs - position)}", color = ArtworkMuted, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(3.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryAction(if (position > 0) "继续播放" else "播放") { model.open(media) }
                GlyphButton(
                    "favorite", if (liked) "取消收藏" else "收藏", { model.toggleFavorite(media) },
                    tint = if (liked) PrimaryControl else OnArtwork, background = Color(0x7C090909), border = Color(0x33FFFFFF),
                    filled = liked,
                )
            }
        }
    }
}

@Composable
internal fun ProgressLine(progress: Float, track: Color, modifier: Modifier) {
    Box(modifier.fillMaxWidth().background(track)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(PrimaryControl))
    }
}

@Composable
internal fun MediaThumbnail(media: MediaItem, position: Long, model: PlayerViewModel, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(16f / 9).clip(RoundedCornerShape(8.dp))) {
        GalleryArtwork(media, model, Modifier.matchParentSize())
        Text(
            timeText(media.lengthMs),
            color = OnArtwork, fontFamily = NumericFont, fontSize = 10.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                .background(Color(0xD6090909), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
        )
        if (position > 0 && media.lengthMs > 0) {
            ProgressLine(if (media.lengthMs > 0) position.toFloat() / media.lengthMs else 0f, Color(0x30FFFFFF), Modifier.height(3.dp).align(Alignment.BottomCenter))
        }
    }
}

@Composable
internal fun MediaCard(
    media: MediaItem,
    model: PlayerViewModel,
    list: Boolean = false,
    onOptions: ((MediaItem) -> Unit)? = null,
    selected: Boolean? = null,
    onSelect: (() -> Unit)? = null,
) {
    val colors = cinema
    val position = model.lastPosition(media)
    val liked = model.isFavorite(media)
    val tile = Modifier.fillMaxWidth().clip(CardShape).background(colors.surface)
        .border(1.dp, if (selected == true) colors.accent else colors.line, CardShape)
        .combinedClickable(
            role = Role.Button,
            onClick = onSelect ?: { model.open(media) },
            onLongClickLabel = "媒体操作",
            onLongClick = onOptions?.let { action -> { action(media) } },
        )
    if (list) {
        Row(tile.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            MediaThumbnail(media, position, model, Modifier.width(98.dp))
            MediaDetails(media, Modifier.weight(1f).padding(start = 12.dp))
            if (selected == null) FavoriteButton(media, liked, model)
            else Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.padding(horizontal = 12.dp))
        }
    } else {
        Column(tile) {
            MediaThumbnail(media, position, model, Modifier.fillMaxWidth())
            Row(Modifier.padding(start = 10.dp, top = 7.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                MediaDetails(media, Modifier.weight(1f))
                if (selected == null) FavoriteButton(media, liked, model)
                else Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.padding(12.dp))
            }
        }
    }
}

@Composable
internal fun MediaDetails(media: MediaItem, modifier: Modifier = Modifier) {
    val colors = cinema
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(media.title, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(media.info, color = colors.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun FavoriteButton(media: MediaItem, liked: Boolean, model: PlayerViewModel) {
    GlyphButton(
        "favorite",
        (if (liked) "取消收藏" else "收藏") + media.title,
        { model.toggleFavorite(media) },
        iconSize = 19.sp,
        tint = if (liked) cinema.accent else cinema.muted,
        filled = liked,
    )
}

@Composable
internal fun ThemePreview(mode: ThemeMode) {
    val dark = Color(0xFF0B0B0B)
    val light = Color(0xFFF6F6F6)
    val darkCard = Color(0xFF242424)
    val lightCard = Color(0xFFE1E1E1)
    val background = when (mode) {
        ThemeMode.Dark -> Brush.horizontalGradient(listOf(dark, dark))
        ThemeMode.Light -> Brush.horizontalGradient(listOf(light, light))
        ThemeMode.System -> Brush.horizontalGradient(0f to dark, .5f to dark, .5f to light, 1f to light)
    }
    val tile = if (mode == ThemeMode.Light) lightCard else darkCard
    Row(
        Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(7.dp)).background(background).padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.fillMaxHeight().weight(.25f).background(tile, RoundedCornerShape(3.dp)))
        Column(Modifier.fillMaxHeight().weight(.75f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.fillMaxWidth().weight(1f).background(tile, RoundedCornerShape(3.dp)))
            Box(Modifier.fillMaxWidth(.43f).height(8.dp).background(if (mode == ThemeMode.Light) OnPrimaryControl else PrimaryControl, RoundedCornerShape(3.dp)))
        }
    }
}

@Composable
internal fun PreferenceRow(glyph: String, title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = cinema
    Row(
        Modifier.fillMaxWidth().heightIn(min = 66.dp).padding(horizontal = 13.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Glyph(glyph, colors.muted, 22.sp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = colors.muted, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Switch(
            checked, onChange,
            modifier = Modifier.semantics { contentDescription = title },
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = cinema
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        containerColor = colors.raised,
        contentColor = colors.text,
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 9.dp, top = 7.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                GlyphButton("close", "关闭面板", onDismiss)
            }
            HorizontalDivider(color = colors.line)
            Column(
                Modifier.fillMaxWidth().heightIn(max = 450.dp).verticalScroll(rememberScrollState())
                    .padding(top = 7.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                content = content,
            )
        }
    }
}

@Composable
fun SheetOption(title: String, selected: Boolean, onClick: () -> Unit) {
    val colors = cinema
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(TileShape)
            .background(if (selected) colors.wash else Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = if (selected) colors.accent else colors.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (selected) Glyph("check", colors.accent, 21.sp)
    }
}
