package com.zvpn.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object ZColors {
    val Background = Color(0xFFFFFFFF)
    val Surface = Color(0xFFF6F7F9)
    val Border = Color(0xFFE8EAEF)
    val TextPrimary = Color(0xFF111111)
    val TextSecondary = Color(0xFF666666)
    val TextMuted = Color(0xFF999999)

    val Green = Color(0xFF07C160)
    val GreenSoft = Color(0xFFEBF9F1)

    val Red = Color(0xFFFA5151)
    val RedSoft = Color(0xFFFFF0F0)

    val Amber = Color(0xFFD97706)
}

private val ZLightColorScheme = lightColorScheme(
    primary = ZColors.TextPrimary,
    onPrimary = ZColors.Background,
    secondary = ZColors.Green,
    onSecondary = ZColors.Background,
    background = ZColors.Background,
    onBackground = ZColors.TextPrimary,
    surface = ZColors.Surface,
    onSurface = ZColors.TextPrimary,
    surfaceVariant = ZColors.Surface,
    onSurfaceVariant = ZColors.TextSecondary,
    outline = ZColors.Border,
    error = ZColors.Red,
    onError = ZColors.Background,
)

@Composable
fun ZTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ZLightColorScheme,
        content = content,
    )
}
