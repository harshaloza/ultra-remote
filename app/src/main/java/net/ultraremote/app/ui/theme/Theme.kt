package net.ultraremote.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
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

// The blue and the greys of the Windows program (ultraremote/flutter/lib/common.dart, MyTheme).
private val DarkColors = darkColorScheme(
    primary = Color(0xFF4DA3FF),
    onPrimary = Color(0xFF002B5C),
    primaryContainer = Color(0xFF0A4A94),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondaryContainer = Color(0xFF1E3654),
    onSecondaryContainer = Color(0xFFD3E5FB),
    background = Color(0xFF18191E),
    onBackground = Color(0xFFE4E6EB),
    surface = Color(0xFF18191E),
    onSurface = Color(0xFFE4E6EB),
    surfaceVariant = Color(0xFF2F323A),
    onSurfaceVariant = Color(0xFFB0B5C0),
    surfaceContainerLow = Color(0xFF24252B),
    surfaceContainer = Color(0xFF282A31),
    surfaceContainerHigh = Color(0xFF2E3139),
    surfaceContainerHighest = Color(0xFF373A44),
    outline = Color(0xFF868C99),
    outlineVariant = Color(0xFF3E424D),
    error = Color(0xFFFFB4A6),
    onError = Color(0xFF5F1508),
    errorContainer = Color(0xFF7D2A1A),
    onErrorContainer = Color(0xFFFFDAD2),
    inverseSurface = Color(0xFFE4E6EB),
    inverseOnSurface = Color(0xFF1C1E24),
    inversePrimary = Color(0xFF005FD4),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF005FD4),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E6FF),
    onPrimaryContainer = Color(0xFF002C66),
    secondaryContainer = Color(0xFFDCE8F8),
    onSecondaryContainer = Color(0xFF173252),
    background = Color(0xFFEFEFF2),
    onBackground = Color(0xFF1B1D22),
    surface = Color(0xFFEFEFF2),
    onSurface = Color(0xFF1B1D22),
    surfaceVariant = Color(0xFFDFE1E7),
    onSurfaceVariant = Color(0xFF4B505B),
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFE9EAEE),
    surfaceContainerHigh = Color(0xFFE3E4E9),
    surfaceContainerHighest = Color(0xFFDCDEE4),
    outline = Color(0xFF727884),
    outlineVariant = Color(0xFFC9CCD4),
    error = Color(0xFFA83A24),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD2),
    onErrorContainer = Color(0xFF431005),
    inverseSurface = Color(0xFF2F323A),
    inverseOnSurface = Color(0xFFE4E6EB),
    inversePrimary = Color(0xFF4DA3FF),
)

private val UltraShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(16.dp),
)

private val UltraType = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    )
}

/** The one main button of a screen: the Windows program's blue with white, in the dark theme, too. */
@Composable
fun mainButton() = ButtonDefaults.buttonColors(containerColor = Color(0xFF006AF0), contentColor = Color.White)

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
