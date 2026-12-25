package com.harsh.peakbud.platform

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp

/** One item of the platform's tab bar: its label, an SF Symbol name (iOS), and whether it can be chosen now. An [action] opens something over the screen, so the selection stays where it was. */
data class NativeTab(val title: String, val symbol: String, val enabled: Boolean = true, val action: Boolean = false)

/**
 * A tab bar drawn by the platform over the Compose UI instead of a Compose one: on iOS the system `UITabBar` (Liquid
 * Glass on iOS 26), hosted by iosApp/iosApp/iOSApp.swift. Provided through [LocalNativeTabBar]; Android has none
 * and keeps its Material bars.
 */
@Stable
interface NativeTabBar {
    /** The space the bar covers at the bottom of the screen, home-indicator area included (whether or not it is shown). */
    val height: Dp

    /**
     * Shows [tabs] with [selected] chosen, in [accent] while the bar looks light and [darkAccent] while it looks dark; taps
     * on an enabled tab call [onSelect]. `visible = false` hides the bar.
     */
    fun publish(tabs: List<NativeTab>, selected: Int, visible: Boolean, accent: Int, darkAccent: Int, dark: Boolean, onSelect: (Int) -> Unit)

    /** No screen shows tabs any more (for example the interface was swapped for the other mode). */
    fun clear()
}

/**
 * [accent], as much darker as it takes to be read on the light bar: its glass takes on the ridges behind it, and on a mid
 * grey small text needs a luminance this low for a contrast of 4.5.
 */
internal fun readableOnGlass(accent: Color): Color = generateSequence(0f) { it + .05f }.map { lerp(accent, Color.Black, it) }.first { it.luminance() <= .05f }

val LocalNativeTabBar = staticCompositionLocalOf<NativeTabBar?> { null }

/**
 * Hands this screen's tabs to the platform tab bar, if there is one. Returns the bottom space it covers (lay content
 * out to scroll under it), or null when there is no platform bar and the screen draws its own.
 * [dark] says whether what sits under the bar is dark (the camera, or a dark theme), so the bar's glass matches it. The
 * glass also turns dark or light by itself with what is under it, so the selected tab's colour comes for both looks.
 */
@Composable
fun nativeTabBar(tabs: List<NativeTab>, selected: Int, visible: Boolean, accent: Color, darkAccent: Color, onSelect: (Int) -> Unit,
                 dark: Boolean = MaterialTheme.colorScheme.background.luminance() < .5f): Dp? {
    val bar = LocalNativeTabBar.current ?: return null
    val select by rememberUpdatedState(onSelect)
    SideEffect { bar.publish(tabs, selected, visible, readableOnGlass(accent).toArgb(), darkAccent.toArgb(), dark) { select(it) } }
    DisposableEffect(bar) { onDispose { bar.clear() } }
    return bar.height
}
