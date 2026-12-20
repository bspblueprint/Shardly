package com.bspblueprint.swiftget.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Speed-dial colours, from the add-menu design. */
object Dial {
    val textFile = Color(0xFF8EA23A)
    val clipboard = Color(0xFFF26E3A)
    val link = Color(0xFF3D5AF1)
    val torrent = Color(0xFF16A394)
    val main = Color(0xFF7E57C2)
}

private val Light = lightColorScheme(
    primary = Color(0xFF5B3FC4),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE7DEFF),
    onPrimaryContainer = Color(0xFF1B0063),
    secondary = Color(0xFF3D5AF1),
    tertiary = Color(0xFF16A394),
    background = Color(0xFFF7F6FB),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFECEAF3),
    error = Color(0xFFC62828),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFC9B8FF),
    onPrimary = Color(0xFF2E0F8E),
    primaryContainer = Color(0xFF4428A8),
    onPrimaryContainer = Color(0xFFE7DEFF),
    secondary = Color(0xFFB9C3FF),
    tertiary = Color(0xFF5ED8C6),
    background = Color(0xFF121118),
    surface = Color(0xFF1B1A22),
    surfaceVariant = Color(0xFF2A2833),
    error = Color(0xFFFF8A80),
)

@Composable
fun SwiftGetTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
