package com.bspblueprint.swiftget.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * "Ink and ember": deep ink blue with an ember-orange accent and a mint second colour, on warm
 * paper by day and night ink by dark. Downloads are drawn as shards (slanted pieces), one per
 * part, which is the app's own look.
 */
object Palette {
    val ink = Color(0xFF14213D)
    val inkSoft = Color(0xFF26355A)
    val ember = Color(0xFFFF6B35)
    val emberSoft = Color(0xFFFFB38A)
    val mint = Color(0xFF2EC4B6)
    val gold = Color(0xFFE9B949)
    val sky = Color(0xFF4D9DE0)
    val rose = Color(0xFFE76F8A)
    val paper = Color(0xFFF5F1E8)
    val night = Color(0xFF0B1120)
}

/** The add menu's colours: one per way in. */
object Dial {
    val textFile = Palette.gold
    val clipboard = Palette.mint
    val link = Palette.ember
    val torrent = Palette.sky
    val main = Palette.ink
}

/** A colour per file type, for the shard tile beside each download. */
fun typeColor(category: String): Color = when (category) {
    "Videos" -> Palette.ember
    "Music" -> Palette.rose
    "Images" -> Palette.gold
    "Apps" -> Palette.mint
    "Archives" -> Palette.sky
    "Documents" -> Color(0xFF8E7DBE)
    "Torrents" -> Palette.sky
    else -> Color(0xFF7A8699)
}

private val Light = lightColorScheme(
    primary = Palette.ink,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE4F2),
    onPrimaryContainer = Palette.ink,
    secondary = Palette.ember,
    onSecondary = Color.White,
    tertiary = Palette.mint,
    background = Palette.paper,
    onBackground = Palette.ink,
    surface = Color(0xFFFFFDF9),
    onSurface = Color(0xFF1A2236),
    surfaceVariant = Color(0xFFE9E3D6),
    onSurfaceVariant = Color(0xFF5E6474),
    outline = Color(0xFFD6CFBF),
    error = Color(0xFFC6402B),
)

private val Dark = darkColorScheme(
    primary = Palette.emberSoft,
    onPrimary = Color(0xFF3B1300),
    primaryContainer = Palette.inkSoft,
    onPrimaryContainer = Color(0xFFDCE4F2),
    secondary = Palette.ember,
    onSecondary = Color.White,
    tertiary = Palette.mint,
    background = Palette.night,
    onBackground = Color(0xFFE6E9F0),
    surface = Color(0xFF131B2E),
    onSurface = Color(0xFFE6E9F0),
    surfaceVariant = Color(0xFF222C42),
    onSurfaceVariant = Color(0xFFA3ACBF),
    outline = Color(0xFF2E3A55),
    error = Color(0xFFFF8A75),
)

private val base = Typography()
private val Type = base.copy(
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = base.labelSmall.copy(letterSpacing = 0.4.sp),
)

@Composable
fun SwiftGetTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type, content = content)
}
