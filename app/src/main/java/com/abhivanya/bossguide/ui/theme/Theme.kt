package com.abhivanya.bossguide.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Brand = Color(0xFF1E4F46)
val BrandSoft = Color(0xFFD7E8E2)
val Paper = Color(0xFFF6F3EC)
val Ink = Color(0xFF1B1F1D)
val Good = Color(0xFF2E7D4F)
val Warn = Color(0xFFB26A00)
val Bad = Color(0xFFB3261E)

private val Light = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = BrandSoft,
    onPrimaryContainer = Color(0xFF0B2B25),
    secondary = Color(0xFF8A5A2B),
    secondaryContainer = Color(0xFFF2E3CF),
    onSecondaryContainer = Color(0xFF2F1B06),
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE7E2D7),
    onSurfaceVariant = Color(0xFF4A4F4B),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFBF9F4),
    surfaceContainer = Color(0xFFF1EDE4),
    surfaceContainerHigh = Color(0xFFEBE6DC),
    outline = Color(0xFF7A7F7A),
    outlineVariant = Color(0xFFD4CFC4),
    error = Bad,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8CCFBF),
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF1E4F46),
    onPrimaryContainer = Color(0xFFD7E8E2),
    secondary = Color(0xFFE6BE92),
    secondaryContainer = Color(0xFF4A3420),
    onSecondaryContainer = Color(0xFFF2E3CF),
    background = Color(0xFF121412),
    onBackground = Color(0xFFE3E3DE),
    surface = Color(0xFF121412),
    onSurface = Color(0xFFE3E3DE),
    surfaceVariant = Color(0xFF2B302D),
    onSurfaceVariant = Color(0xFFC1C8C3),
    surfaceContainerLowest = Color(0xFF0D0F0D),
    surfaceContainerLow = Color(0xFF1A1C1A),
    surfaceContainer = Color(0xFF1E211F),
    surfaceContainerHigh = Color(0xFF282B29),
    outline = Color(0xFF8B928D),
    outlineVariant = Color(0xFF3F4642),
)

private val Type = Typography().let {
    it.copy(
        headlineSmall = it.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = it.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = it.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = it.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

val Mono = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 13.sp)

@Composable
fun BossGuideTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
}

/** Status colours that work in both themes. */
@Composable
fun toneColor(tone: String): Color = when (tone) {
    "good" -> if (isSystemInDarkTheme()) Color(0xFF7FD3A0) else Good
    "warn" -> if (isSystemInDarkTheme()) Color(0xFFF0B45A) else Warn
    "bad" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Suppress("unused") private val sdk = Build.VERSION.SDK_INT
