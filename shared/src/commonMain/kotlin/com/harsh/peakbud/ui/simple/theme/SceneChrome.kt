package com.harsh.peakbud.ui.simple.theme

import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * What the shared skyline ([com.harsh.peakbud.feature.panorama.PanoramaCanvas]) and camera labels draw besides the
 * terrain. The default is Classic, exactly as before; [SimpleTheme] provides [Simple], which drops the angle grid,
 * the level-horizon line, the bearing ruler and the range caption and draws upright [SimplePins] instead of tilted pills.
 */
data class SceneChrome(
    val angleGrid: Boolean = true,
    val levelHorizon: Boolean = true,
    val caption: Boolean = true,
    /** The bearing ruler along the top and its centre tick. */
    val compassRuler: Boolean = true,
    /** Upright labels with these colours, or null for Classic's tilted pins. */
    val simplePins: SimplePinColors? = null,
    /** Layered ridges by distance band with these colours, or null for Classic's single skyline fill. */
    val depth: DepthColors? = null,
    /** A dashed "your height" line at eye level (0°) with a small label, or null for none. */
    val eyeLine: EyeLineColors? = null,
    /** Faint N, NE, E … letters along the top at their true bearings (Simple's stand-in for the ruler). */
    val compassLetters: Boolean = false,
) {
    companion object {
        val Classic = SceneChrome()
        val Simple = SceneChrome(angleGrid = false, levelHorizon = false, caption = false, compassRuler = false, simplePins = SimplePinColors(), compassLetters = true)
    }
}

/** Upright label colours. White cards work on both skyline palettes and over camera photos. */
data class SimplePinColors(
    val card: Color = Color(0xF5FFFFFF),
    val name: Color = Color(0xFF1A1D23),
    val detail: Color = Color(0xFF5A6270),
    val stick: Color = Color(0xE6FFFFFF),
    val dot: Color = Color.White,
    val rim: Color = Color(0x991A1D23),
    val shadow: Color = Color(0x2E000000),
    val focus: Color = Color(0xFF2F5DA8),
)

/**
 * Ridge colours by distance: near bands use [nearTop]→[nearBottom], far ones blend toward [haze] (close to the sky), and
 * each band's ridge gets a thin [crest] line.
 */
data class DepthColors(val nearTop: Color, val nearBottom: Color, val haze: Color, val crest: Color) {
    /** Fill top and bottom for a band with haze fraction [haze] (0 near, 1 far). */
    fun fill(haze: Float): Pair<Color, Color> = androidx.compose.ui.graphics.lerp(nearTop, this.haze, haze) to androidx.compose.ui.graphics.lerp(nearBottom, this.haze, haze * .8f)
    /** Crest line, fainter far away where the haze already separates ridges. */
    fun crestFor(haze: Float): Color = crest.copy(alpha = crest.alpha * (1 - haze * .5f))

    companion object {
        /** Slate by day: dark slate in front, pale blue-grey toward the sky. */
        val Day = DepthColors(Color(0xFF56677D), Color(0xFF34404F), Color(0xFFBCC9D9), Color(0xC0FFFFFF))
        /** Slate at night: near ridges darkest, far ones lifting toward the night sky. */
        val Night = DepthColors(Color(0xFF10151C), Color(0xFF080B0F), Color(0xFF2A3546), Color(0x99A9B8CC))
    }
}

/**
 * Aerial perspective on a log scale of distance, as the eye sees haze (from the depth-layers work): the change between
 * 2 and 5 km is as visible as between 30 and 70 km.
 */
object SimpleDepth {
    const val NEAR_M = 1_000.0
    const val FAR_M = 100_000.0
    const val PIN_NEAR_M = 5_000.0
    const val PIN_FAR_M = 80_000.0
    /** 0 within [NEAR_M], 1 beyond [FAR_M]. */
    fun haze(distanceM: Double): Float = logFraction(distanceM, NEAR_M, FAR_M)
    /** Representative distance of a band (geometric mean, from at least 1 km). */
    fun bandDistance(startM: Double, endM: Double): Double {
        val a = startM.coerceAtLeast(1_000.0); val b = endM.coerceAtLeast(a)
        return kotlin.math.sqrt(a * b)
    }
    /** Label text size factor: 100 % within [PIN_NEAR_M], 85 % beyond [PIN_FAR_M]. */
    fun pinTextScale(distanceM: Double): Float = 1f - .15f * logFraction(distanceM, PIN_NEAR_M, PIN_FAR_M)
    private fun logFraction(d: Double, near: Double, far: Double): Float = when {
        !(d > near) -> 0f
        d >= far -> 1f
        else -> (kotlin.math.ln(d / near) / kotlin.math.ln(far / near)).toFloat()
    }
}

/**
 * The "your height" line: dashed white with a faint dark shadow so it reads on pale sky and dark rock alike.
 * Its label is quiet: small light text with a thin dark halo and a soft shadow, no pill.
 */
data class EyeLineColors(val line: Color, val shadow: Color, val labelText: Color, val labelHalo: Color) {
    companion object {
        val Day = EyeLineColors(Color(0xE6FFFFFF), Color(0x40000000), Color(0xF2FFFFFF), Color(0xCC1A1D23))
        val Night = Day
    }
}

/**
 * Width covered at the view's left edge (the Simple UI's navigation rail, a camera cutout or the Dynamic Island) and at its
 * right edge. The mountains run under both; names and captions keep clear.
 */
val LocalViewStartInset = androidx.compose.runtime.compositionLocalOf { 0.dp }
val LocalViewEndInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** Shows [view] with names and captions clear of the sides of the screen that can't be used; [start] when something else covers the left one. */
@androidx.compose.runtime.Composable
fun ClearOfScreenSides(start: androidx.compose.ui.unit.Dp? = null, view: @androidx.compose.runtime.Composable () -> Unit) {
    val safe = androidx.compose.foundation.layout.WindowInsets.safeDrawing.asPaddingValues()
    androidx.compose.runtime.CompositionLocalProvider(
        LocalViewStartInset provides (start ?: safe.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)),
        LocalViewEndInset provides safe.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr), content = view)
}

val LocalSceneChrome = staticCompositionLocalOf { SceneChrome.Classic }
