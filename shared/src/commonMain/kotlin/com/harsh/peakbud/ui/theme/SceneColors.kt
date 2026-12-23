package com.harsh.peakbud.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Semantic map illustration colors; camera imagery keeps a separate high-contrast treatment. */
data class TrailSceneColors(val skyTop: Color, val skyMiddle: Color, val skyBottom: Color,
    val ridgeTop: Color, val ridgeBottom: Color, val grid: Color, val axis: Color,
    val labelSurface: Color, val labelText: Color, val labelDetail: Color, val leader: Color, val marker: Color)
/** Classic skyline: a cool pale sky, stone-grey ridges with a hint of green, white labels with dark text. */
internal val TrailDayScene = TrailSceneColors(Color(0xFFDCE5EA),Color(0xFFEDF0F0),Color(0xFFF4F4F1),
    Color(0xFF6E7B75),Color(0xFF2F3935),Color(0x1F3A4540),Color(0xFF59645F),
    Color(0xFFFFFFFF),Color(0xFF1C2320),Color(0xFF5B635F),Color(0xFF7A8580),Color(0xFFFFFFFF))
/** Classic at night: a deep night-blue sky, lighter toward the horizon, never flat black. */
internal val TrailNightScene = TrailSceneColors(Color(0xFF0E1A2B),Color(0xFF142338),Color(0xFF1B2D44),
    Color(0xFF3E4A45),Color(0xFF151B19),Color(0x2EB4BEB9),Color(0xFFB4BEB9),
    Color(0xFF242927),Color(0xFFE2E5E3),Color(0xFFAEB6B2),Color(0xFFA0AAA5),Color(0xFFE2E5E3))
/** Classic ridges by distance: near ones dark stone with a little green, far ones fading into the haze of the sky. */
internal object ClassicDepth {
    val Day = com.harsh.peakbud.ui.simple.theme.DepthColors(Color(0xFF52605A), Color(0xFF2D3733), Color(0xFFC3CDCD), Color(0xB3FFFFFF))
    val Night = com.harsh.peakbud.ui.simple.theme.DepthColors(Color(0xFF161D1B), Color(0xFF0B0F0E), Color(0xFF2A3A4D), Color(0x8CB4C2CC))
}
val LocalTrailSceneColors = staticCompositionLocalOf { TrailDayScene }
object TrailCameraColors {
    val content = Color.White
    val scrim = Color.Black.copy(alpha = .72f)
    val labelSurface = Color(0xE6101C16)
    val warningSurface = Color(0xFF633D14)
    val steady = Color(0xFF8DE0AD)
    /** Ring on label anchors placed by camera alignment rather than the compass estimate. */
    val alignedRing = steady
    /** Height half of camera peak pins. */
    val pinHeight = Color(0xFF2E8B6A)
    /** Height half of peak pins on the drawn skyline: a quiet charcoal, so labels don't compete with the view. */
    val skylinePinHeight = Color(0xFF3F4945)
    /** Height half of a "maybe visible" pin on the drawn skyline: a pale sand, with the amber kept for its dot. */
    val skylineUncertain = Color(0xFFEFE3CF)
    /** "Maybe visible" peaks: dot and height half of their pins (with a dashed stick), and the Maybe status. */
    val uncertain = Color(0xFFFFC078)
    val onUncertain = Color(0xFF3D2600)
    /** Ring on the peak chosen in the Peaks list; distinct from the amber "maybe" and green "aligned" cues. */
    val focusRing = Color(0xFF8CC8FF)
}

/** The sun on the drawn skyline. */
object TrailSun {
    val disc = Color(0xFFFFC94D)
    val glow = Color(0x33FFC94D)
}
