package com.apexcut.editor.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object PremiereColors {
    val BgRoot = Color(0xFF121214)
    val BgPanel = Color(0xFF1B1B1F)
    val BgPanelAlt = Color(0xFF222227)
    val BgSurface = Color(0xFF2A2A31)
    val BgTrackLane = Color(0xFF16161A)
    val BgTrackHeader = Color(0xFF1F1F24)
    val Border = Color(0xFF303038)
    val BorderFocused = Color(0xFF2D8CEB)

    val AccentBlue = Color(0xFF2D8CEB)
    val AccentBlueDim = Color(0xFF1A4B7C)
    val AccentCyan = Color(0xFF22D3EE)
    val AccentPurple = Color(0xFF8B5CF6)
    val AccentGreen = Color(0xFF10B981)
    val AccentAmber = Color(0xFFF59E0B)
    val AccentRed = Color(0xFFEF4444)

    val TextPrimary = Color(0xFFF0F0F5)
    val TextSecondary = Color(0xFF9EA0AC)
    val TextMuted = Color(0xFF6B6D7A)

    val Playhead = Color(0xFF38A1FF)
    val ClipSelectedBorder = Color(0xFFFFFFFF)
}

private val ApexCutDarkScheme = darkColorScheme(
    primary = PremiereColors.AccentBlue,
    onPrimary = Color.White,
    secondary = PremiereColors.AccentPurple,
    onSecondary = Color.White,
    background = PremiereColors.BgRoot,
    onBackground = PremiereColors.TextPrimary,
    surface = PremiereColors.BgPanel,
    onSurface = PremiereColors.TextPrimary,
    surfaceVariant = PremiereColors.BgPanelAlt,
    onSurfaceVariant = PremiereColors.TextSecondary,
    outline = PremiereColors.Border,
    error = PremiereColors.AccentRed
)

@Composable
fun ApexCutTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ApexCutDarkScheme,
        content = content
    )
}

fun formatTimecode(timeUs: Long, fps: Float = 30f): String {
    val safeUs = timeUs.coerceAtLeast(0L)
    val totalSec = safeUs / 1_000_000L
    val remUs = safeUs % 1_000_000L
    val frames = ((remUs / 1_000_000.0) * fps.coerceIn(1f, 120f)).toLong()
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return "%02d:%02d:%02d:%02d".format(hours, mins, secs, frames)
}

fun formatDurationShort(timeUs: Long): String {
    val totalSec = (timeUs / 1_000_000.0).coerceAtLeast(0.0)
    val mins = (totalSec / 60).toInt()
    val secs = totalSec % 60
    return if (mins > 0) "%d:%04.1f".format(mins, secs) else "%.1fs".format(secs)
}
