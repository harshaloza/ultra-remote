package net.ultraremote.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val DarkColors = darkColorScheme(
    primary = Color(0xFF6FD8C8),
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF0C4F46),
    onPrimaryContainer = Color(0xFFB5F2E6),
    secondaryContainer = Color(0xFF24403B),
    onSecondaryContainer = Color(0xFFCBE9E2),
    background = Color(0xFF0E1514),
    onBackground = Color(0xFFDEE6E3),
    surface = Color(0xFF0E1514),
    onSurface = Color(0xFFDEE6E3),
    surfaceVariant = Color(0xFF24302D),
    onSurfaceVariant = Color(0xFFA9B8B3),
    surfaceContainerLow = Color(0xFF151E1C),
    surfaceContainer = Color(0xFF192321),
    surfaceContainerHigh = Color(0xFF212C29),
    surfaceContainerHighest = Color(0xFF2B3734),
    outline = Color(0xFF7D8C87),
    outlineVariant = Color(0xFF36433F),
    error = Color(0xFFFFB4A6),
    onError = Color(0xFF5F1508),
    errorContainer = Color(0xFF7D2A1A),
    onErrorContainer = Color(0xFFFFDAD2),
    inverseSurface = Color(0xFFDEE6E3),
    inverseOnSurface = Color(0xFF161D1B),
    inversePrimary = Color(0xFF0B6B5E),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0B6B5E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFBFEBE1),
    onPrimaryContainer = Color(0xFF00302A),
    secondaryContainer = Color(0xFFD3E8E2),
    onSecondaryContainer = Color(0xFF1B3732),
    background = Color(0xFFF3F6F4),
    onBackground = Color(0xFF161D1B),
    surface = Color(0xFFF3F6F4),
    onSurface = Color(0xFF161D1B),
    surfaceVariant = Color(0xFFDCE5E1),
    onSurfaceVariant = Color(0xFF45524E),
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEBF0ED),
    surfaceContainerHigh = Color(0xFFE4EAE7),
    surfaceContainerHighest = Color(0xFFDDE4E1),
    outline = Color(0xFF6D7B76),
    outlineVariant = Color(0xFFC4CFCA),
    error = Color(0xFFA83A24),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD2),
    onErrorContainer = Color(0xFF431005),
    inverseSurface = Color(0xFF2B3734),
    inverseOnSurface = Color(0xFFDEE6E3),
    inversePrimary = Color(0xFF6FD8C8),
)

private val UltraShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
)

private val UltraType = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    )
}

@Composable
fun UltraRemoteTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = UltraShapes,
        typography = UltraType,
        content = content,
    )
}
