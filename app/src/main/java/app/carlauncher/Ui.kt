package app.carlauncher

import android.graphics.Typeface
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class Palette(
    val dark: Boolean,
    val bg: Color,
    val card: Color,
    val tile: Color,
    val ink: Color,
    val dim: Color,
    val border: Color,
    val pressed: Color,
)

val DarkPalette = Palette(
    dark = true,
    bg = Color(0xFF08090B),
    card = Color(0xFF15161A),
    tile = Color(0xFF212329),
    ink = Color(0xFFF3F3F5),
    dim = Color(0xFFB4B7C0),
    border = Color(0x12FFFFFF),
    pressed = Color(0x24FFFFFF),
)

val LightPalette = Palette(
    dark = false,
    bg = Color(0xFFE9EFF6),
    card = Color(0xFFFFFFFF),
    tile = Color(0xFFE2E8F0),
    ink = Color(0xFF111827),
    dim = Color(0xFF526074),
    border = Color(0x180F172A),
    pressed = Color(0x180F172A),
)

val LocalPalette = staticCompositionLocalOf { DarkPalette }

// Reactive palette tokens: every screen automatically adapts between Dark and Light dashboard themes.
val Ink: Color @Composable get() = LocalPalette.current.ink
val Dim: Color @Composable get() = LocalPalette.current.dim
val Night: Color @Composable get() = LocalPalette.current.bg
val CardFill: Color @Composable get() = LocalPalette.current.card
val Tile: Color @Composable get() = LocalPalette.current.tile

val Digits = FontFamily(Typeface.create("sans-serif-condensed", Typeface.BOLD))

@Composable
fun Txt(text: String, size: Int, color: Color = Ink, modifier: Modifier = Modifier, bold: Boolean = false) =
    BasicText(
        text, modifier,
        style = TextStyle(color = color, fontSize = size.sp, lineHeight = (size * 1.35f).sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )

@Composable
fun Glyph(icon: ImageVector, label: String?, size: Int, tint: Color = Ink) =
    Image(icon, label, Modifier.size(size.dp), colorFilter = ColorFilter.tint(tint))

@Composable
fun Modifier.card(radius: Int = 36, fill: Color = CardFill): Modifier {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(radius.dp)
    val base = clip(shape).background(fill)
    return if (!p.dark && fill == p.card) base.border(1.5.dp, p.border, shape) else base
}

/** Tap with a visible pressed state; glances need the feedback more than an animation. */
@Composable
fun Modifier.tap(radius: Int = 24, label: String? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressColor = LocalPalette.current.pressed
    return this.clip(RoundedCornerShape(radius.dp))
        .background(if (pressed) pressColor else Color.Transparent)
        .combinedClickable(source, null, onClickLabel = label, role = Role.Button, onLongClick = onLong, onClick = onClick)
}

@Composable
fun Pill(text: String, fill: Color = Tile, ink: Color = Ink, onClick: () -> Unit) =
    Box(Modifier.height(92.dp).clip(RoundedCornerShape(24.dp)).background(fill).tap(onClick = onClick).padding(horizontal = 36.dp), Alignment.Center) {
        Txt(text, 30, ink, bold = true)
    }

/** The app's own icon, or a plus when there is no app behind the button. */
@Composable
private fun AppIcon(app: AppEntry?, size: Int) {
    val shape = Modifier.size(size.dp).clip(RoundedCornerShape((size * .27f).dp))
    if (app?.icon != null) Image(app.icon, null, shape)
    else Box(shape.background(Tile), Alignment.Center) { Glyph(Icons.Add, null, size * 9 / 16) }
}

@Composable
private fun Tile(label: String, labelSize: Int, gap: Int, modifier: Modifier, onLong: (() -> Unit)?, onClick: () -> Unit, picture: @Composable () -> Unit) =
    Column(modifier.tap(26, label, onLong, onClick), Arrangement.spacedBy(gap.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        picture()
        Txt(label, labelSize)
    }

@Composable
fun AppTile(app: AppEntry, onClick: () -> Unit) = Tile(app.label, 32, 12, Modifier.height(230.dp), null, onClick) { AppIcon(app, 128) }

/** Compact bottom dock button: smaller footprint to maximize the map area above. */
@Composable
fun BarTile(label: String, glyph: ImageVector, app: AppEntry?, modifier: Modifier, fill: Color = CardFill, compact: Boolean = false, onLong: (() -> Unit)? = null, onClick: () -> Unit) =
    Tile(label, if (compact) 21 else 24, if (compact) 4 else 6, modifier.card(if (compact) 20 else 24, fill), onLong, onClick) {
        val sz = if (compact) 46 else 54
        if (app != null) AppIcon(app, sz) else Glyph(glyph, null, sz)
    }
