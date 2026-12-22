package com.pixelbridge.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme

object BridgeColors {
    val Background = Color(0xFF000000)
    val Surface = Color(0xFF171A21)
    val Primary = Color(0xFF38BDF8)      // crisp sky blue
    val Connected = Color(0xFF22C55E)    // green
    val Warning = Color(0xFFF59E0B)      // amber
    val Danger = Color(0xFFEF4444)       // red
    val TextPrimary = Color(0xFFF8FAFC)
    val TextMuted = Color(0xFF94A3B8)
}

private val wearColors = Colors(
    primary = BridgeColors.Primary,
    primaryVariant = Color(0xFF0284C7),
    secondary = BridgeColors.Connected,
    background = BridgeColors.Background,
    surface = BridgeColors.Surface,
    error = BridgeColors.Danger,
    onPrimary = Color.Black,
    onSecondary = Color.Black,
    onBackground = BridgeColors.TextPrimary,
    onSurface = BridgeColors.TextPrimary,
    onSurfaceVariant = BridgeColors.TextMuted,
    onError = Color.White
)

@Composable
fun BridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colors = wearColors, content = content)
}
