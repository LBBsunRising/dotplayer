package com.dotplayer.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val PrimaryControl = Color(0xFFF2F2F2)
val OnPrimaryControl = Color(0xFF111111)
val OnArtwork = Color(0xFFF8F8F8)
val ArtworkMuted = Color(0xFFD6D6D6)
val NumericFont = FontFamily(Font(R.font.inter_semibold))
private val Symbols = FontFamily(Font(R.font.material_symbols))
private val FilledSymbols = FontFamily(Font(R.font.material_symbols_filled))

@Immutable
data class CinemaColors(
    val base: Color,
    val navigation: Color,
    val surface: Color,
    val raised: Color,
    val hover: Color,
    val selection: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val line: Color,
    val wash: Color,
)

private val darkPalette = CinemaColors(
    base = Color(0xFF0B0B0B),
    navigation = Color(0xFF111111),
    surface = Color(0xFF151515),
    raised = Color(0xFF1B1B1B),
    hover = Color(0xFF202020),
    selection = Color(0xFF2A2A2A),
    text = Color(0xFFF2F2F2),
    muted = Color(0xFFAAAAAA),
    accent = PrimaryControl,
    line = Color(0x14FFFFFF),
    wash = Color(0x18FFFFFF),
)

private val lightPalette = CinemaColors(
    base = Color(0xFFF6F6F6),
    navigation = Color(0xFFEFEFEF),
    surface = Color.White,
    raised = Color(0xFFFAFAFA),
    hover = Color(0xFFEEEEEE),
    selection = Color(0xFFE4E4E4),
    text = Color(0xFF161616),
    muted = Color(0xFF565656),
    accent = Color(0xFF222222),
    line = Color(0x18141414),
    wash = Color(0x13222222),
)

private val LocalCinema = staticCompositionLocalOf { darkPalette }
val cinema: CinemaColors
    @Composable get() = LocalCinema.current

@Composable
fun CinemaTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) darkPalette else lightPalette
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = OnPrimaryControl,
            secondaryContainer = colors.selection,
            onSecondaryContainer = colors.text,
            background = colors.base,
            surface = colors.surface,
            surfaceContainer = colors.raised,
            surfaceVariant = colors.hover,
            onSurface = colors.text,
            onSurfaceVariant = colors.muted,
            outlineVariant = colors.line,
            error = Color(0xFFE8E8E8),
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = Color.White,
            secondaryContainer = colors.selection,
            onSecondaryContainer = colors.text,
            background = colors.base,
            surface = colors.surface,
            surfaceContainer = colors.raised,
            surfaceVariant = colors.hover,
            onSurface = colors.text,
            onSurfaceVariant = colors.muted,
            outlineVariant = colors.line,
        )
    }
    CompositionLocalProvider(LocalCinema provides colors) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
fun Glyph(name: String, tint: Color = cinema.text, size: TextUnit = 24.sp, filled: Boolean = false) {
    Text(
        text = name,
        color = tint,
        style = TextStyle(
            fontFamily = if (filled) FilledSymbols else Symbols,
            fontSize = size,
            lineHeight = size,
            fontFeatureSettings = "liga",
        ),
        modifier = Modifier.clearAndSetSemantics {},
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
fun GlyphButton(
    name: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: TextUnit = 24.sp,
    tint: Color = cinema.text,
    background: Color = Color.Transparent,
    border: Color = Color.Transparent,
    filled: Boolean = false,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier.size(size).clip(CircleShape)
            .background(background)
            .border(1.dp, border, CircleShape)
            .semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(name, tint = if (enabled) tint else tint.copy(alpha = .38f), size = iconSize, filled = filled)
    }
}

@Composable
fun PrimaryAction(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = PrimaryControl, contentColor = OnPrimaryControl),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph("play_arrow", OnPrimaryControl, 21.sp, filled = true)
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}
