package com.harsh.peakbud.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import com.harsh.peakbud.data.settings.ThemeMode
import com.harsh.peakbud.ui.platform.PlatformTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Calm neutrals with forest green as the accent only (filled buttons, the selected tab, active toggles): containers and
 * surfaces are near-neutral so screens never read as "all green". Every surface role is set so no Material default tint
 * leaks in.
 */
internal val TrailLightColors = lightColorScheme(
    primary = Color(0xFF1F4D3A), onPrimary = Color.White,
    primaryContainer = Color(0xFFE3EAE5), onPrimaryContainer = Color(0xFF163A2C),
    secondary = Color(0xFF56615C), onSecondary = Color.White,
    secondaryContainer = Color(0xFFECEEEB), onSecondaryContainer = Color(0xFF232B27),
    tertiary = Color(0xFFA45D36), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF6E0D2), onTertiaryContainer = Color(0xFF3A1A08),
    error = Color(0xFFB3261E), errorContainer = Color(0xFFF9DEDA), onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF6F6F3), onBackground = Color(0xFF1C2320),
    surface = Color(0xFFFFFFFD), onSurface = Color(0xFF1C2320),
    surfaceVariant = Color(0xFFE8E9E6), onSurfaceVariant = Color(0xFF5B635F),
    surfaceTint = Color.Transparent,
    surfaceBright = Color(0xFFFFFEFA), surfaceDim = Color(0xFFE2E1DB),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAF8),
    surfaceContainer = Color(0xFFF1F2EF),
    surfaceContainerHigh = Color(0xFFEBECE9),
    surfaceContainerHighest = Color(0xFFE5E6E3),
    outline = Color(0xFFAFB5B1), outlineVariant = Color(0xFFDADDDA),
    inverseSurface = Color(0xFF2C3A34), inverseOnSurface = Color(0xFFEFF2EC), inversePrimary = Color(0xFF9FD0B5),
    scrim = Color(0xFF000000),
)

internal val TrailDarkColors = darkColorScheme(
    primary = Color(0xFFA1D4B7), onPrimary = Color(0xFF073924),
    primaryContainer = Color(0xFF2A3430), onPrimaryContainer = Color(0xFFCFE6D8),
    secondary = Color(0xFFB9C2BD), onSecondary = Color(0xFF242B28),
    secondaryContainer = Color(0xFF2C3330), onSecondaryContainer = Color(0xFFDCE2DE),
    tertiary = Color(0xFFF0B38E), onTertiary = Color(0xFF4F250D),
    tertiaryContainer = Color(0xFF693B21), onTertiaryContainer = Color(0xFFFFDBC5),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF121514), onBackground = Color(0xFFE2E5E3),
    surface = Color(0xFF161A18), onSurface = Color(0xFFE2E5E3),
    surfaceVariant = Color(0xFF282D2A), onSurfaceVariant = Color(0xFFBEC5C1),
    surfaceTint = Color.Transparent,
    surfaceBright = Color(0xFF363C39), surfaceDim = Color(0xFF121514),
    surfaceContainerLowest = Color(0xFF0D100F), surfaceContainerLow = Color(0xFF191D1B),
    surfaceContainer = Color(0xFF1E2220), surfaceContainerHigh = Color(0xFF282C2A),
    surfaceContainerHighest = Color(0xFF323734),
    outline = Color(0xFF8A928E), outlineVariant = Color(0xFF424845),
    inverseSurface = Color(0xFFE1E7DF), inverseOnSurface = Color(0xFF263129), inversePrimary = Color(0xFF2B6849),
    scrim = Color.Black,
)

private val TrailShapes = Shapes(
    extraSmall = RoundedCornerShape(TrailRadius.small), small = RoundedCornerShape(TrailRadius.medium),
    medium = RoundedCornerShape(TrailRadius.card), large = RoundedCornerShape(TrailRadius.large), extraLarge = RoundedCornerShape(TrailRadius.sheet),
)

@Composable
fun PeakBudTheme(themeMode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (themeMode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    // The skyline draws ridges in calm layers by distance, and no range caption box (the header says how far).
    val chrome = com.harsh.peakbud.ui.simple.theme.SceneChrome.Classic.copy(caption = false,
        depth = if (dark) ClassicDepth.Night else ClassicDepth.Day)
    CompositionLocalProvider(LocalTrailSceneColors provides if (dark) TrailNightScene else TrailDayScene,
        com.harsh.peakbud.ui.simple.theme.LocalSceneChrome provides chrome) {
        PlatformTheme(colorScheme = if (dark) TrailDarkColors else TrailLightColors, typography = Typography, shapes = TrailShapes) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
        }
    }
}
