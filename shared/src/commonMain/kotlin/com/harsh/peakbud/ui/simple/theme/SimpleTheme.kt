package com.harsh.peakbud.ui.simple.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.harsh.peakbud.data.settings.ThemeMode
import com.harsh.peakbud.ui.platform.PlatformTheme
import com.harsh.peakbud.ui.theme.LocalTrailSceneColors
import com.harsh.peakbud.ui.theme.TrailSceneColors

/**
 * The Simple UI's theme ("Slate"): cool neutral greys, white cards and one slate-blue accent. See docs/redesign.md.
 * It sits beside the Classic [com.harsh.peakbud.ui.theme.PeakBudTheme] and changes nothing there.
 */
internal val SlateLightColors = lightColorScheme(
    primary = Color(0xFF2F5DA8), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6F7), onPrimaryContainer = Color(0xFF0F2A57),
    secondary = Color(0xFF4E5B6E), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3E8EF), onSecondaryContainer = Color(0xFF1C2633),
    tertiary = Color(0xFF8A5A00), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFBEBC8), onTertiaryContainer = Color(0xFF3A2600),
    error = Color(0xFFB42318), onError = Color.White,
    errorContainer = Color(0xFFFDE3E1), onErrorContainer = Color(0xFF5A0F0A),
    background = Color(0xFFF5F6F8), onBackground = Color(0xFF1A1D23),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF1A1D23),
    surfaceVariant = Color(0xFFE8EBEF), onSurfaceVariant = Color(0xFF5A6270),
    surfaceTint = Color.Transparent,
    surfaceBright = Color(0xFFFFFFFF), surfaceDim = Color(0xFFE1E5EA),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF8F9FA),
    surfaceContainer = Color(0xFFEEF0F3), surfaceContainerHigh = Color(0xFFE8EBEF),
    surfaceContainerHighest = Color(0xFFE1E5EA),
    outline = Color(0xFF8A93A0), outlineVariant = Color(0xFFDDE1E7),
    inverseSurface = Color(0xFF2A2E35), inverseOnSurface = Color(0xFFF0F2F5), inversePrimary = Color(0xFF9DB8EE),
    scrim = Color.Black,
)

internal val SlateDarkColors = darkColorScheme(
    primary = Color(0xFF9DB8EE), onPrimary = Color(0xFF0E2A5A),
    primaryContainer = Color(0xFF26437A), onPrimaryContainer = Color(0xFFDCE6F7),
    secondary = Color(0xFFB7C2D2), onSecondary = Color(0xFF1C2633),
    secondaryContainer = Color(0xFF333B47), onSecondaryContainer = Color(0xFFE3E8EF),
    tertiary = Color(0xFFF0C36A), onTertiary = Color(0xFF3A2600),
    tertiaryContainer = Color(0xFF5A3E00), onTertiaryContainer = Color(0xFFFBEBC8),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF8C1D18), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF111317), onBackground = Color(0xFFE6E8EC),
    surface = Color(0xFF181B20), onSurface = Color(0xFFE6E8EC),
    surfaceVariant = Color(0xFF262A31), onSurfaceVariant = Color(0xFFA7AFBB),
    surfaceTint = Color.Transparent,
    surfaceBright = Color(0xFF2F343C), surfaceDim = Color(0xFF111317),
    surfaceContainerLowest = Color(0xFF0C0E11), surfaceContainerLow = Color(0xFF15181C),
    surfaceContainer = Color(0xFF1E2228), surfaceContainerHigh = Color(0xFF262A31),
    surfaceContainerHighest = Color(0xFF2F343C),
    outline = Color(0xFF6F7884), outlineVariant = Color(0xFF353A42),
    inverseSurface = Color(0xFFE6E8EC), inverseOnSurface = Color(0xFF262A31), inversePrimary = Color(0xFF2F5DA8),
    scrim = Color.Black,
)

/** The drawn skyline in Slate: pale blue sky, slate ridges, white labels. */
internal val SlateDayScene = TrailSceneColors(Color(0xFFDCE8F5), Color(0xFFEEF3F9), Color(0xFFF6F8FB),
    Color(0xFF9AA9BC), Color(0xFF55657A), Color(0x224A5363), Color(0xFF4A5363),
    Color(0xFFFFFFFF), Color(0xFF1A1D23), Color(0xFF5A6270), Color(0xFF5A6270), Color(0xFFFFFFFF))
internal val SlateNightScene = TrailSceneColors(Color(0xFF141A24), Color(0xFF1A2230), Color(0xFF202A38),
    Color(0xFF46546A), Color(0xFF1E2734), Color(0x33B5BECB), Color(0xFFB5BECB),
    Color(0xFF262A31), Color(0xFFE6E8EC), Color(0xFFA7AFBB), Color(0xFFA7AFBB), Color(0xFFE6E8EC))

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

/** One step larger than Classic throughout, for reading outdoors at arm's length. */
internal val SlateTypography = Typography(
    displayLarge = style(57, 64), displayMedium = style(45, 52), displaySmall = style(36, 44),
    headlineLarge = style(32, 40, FontWeight.SemiBold), headlineMedium = style(30, 36, FontWeight.SemiBold), headlineSmall = style(26, 32, FontWeight.SemiBold),
    titleLarge = style(22, 28, FontWeight.SemiBold), titleMedium = style(17, 24, FontWeight.SemiBold), titleSmall = style(15, 20, FontWeight.SemiBold),
    bodyLarge = style(17, 24), bodyMedium = style(15, 22), bodySmall = style(13, 18),
    labelLarge = style(15, 20, FontWeight.Medium), labelMedium = style(13, 18, FontWeight.Medium), labelSmall = style(12, 16, FontWeight.Medium),
)

private val SlateShapes = Shapes(
    extraSmall = RoundedCornerShape(SimpleRadius.small), small = RoundedCornerShape(SimpleRadius.small),
    medium = RoundedCornerShape(SimpleRadius.medium), large = RoundedCornerShape(SimpleRadius.card), extraLarge = RoundedCornerShape(SimpleRadius.sheet),
)

/** Simple UI theme: Slate colours, scene palette and the light skyline/camera chrome ([SceneChrome.Simple]). */
@Composable
fun SimpleTheme(themeMode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (themeMode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    CompositionLocalProvider(LocalTrailSceneColors provides if (dark) SlateNightScene else SlateDayScene, LocalSceneChrome provides SceneChrome.Simple.copy(depth = if (dark) DepthColors.Night else DepthColors.Day, eyeLine = if (dark) EyeLineColors.Night else EyeLineColors.Day)) {
        PlatformTheme(colorScheme = if (dark) SlateDarkColors else SlateLightColors, typography = SlateTypography, shapes = SlateShapes) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
        }
    }
}
