package net.ultraremote.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val UltraBlue = Color(0xFF3B82F6)
private val UltraBlueDark = Color(0xFF2563EB)
private val UltraBg = Color(0xFF0E1420)
private val UltraSurface = Color(0xFF162133)

private val DarkColors = darkColorScheme(
    primary = UltraBlue,
    onPrimary = Color.White,
    secondary = UltraBlueDark,
    background = UltraBg,
    surface = UltraSurface,
    onBackground = Color(0xFFE6ECF5),
    onSurface = Color(0xFFE6ECF5),
)

private val LightColors = lightColorScheme(
    primary = UltraBlueDark,
    secondary = UltraBlue,
)

@Composable
fun UltraRemoteTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography(),
        content = content,
    )
}
