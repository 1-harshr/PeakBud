package com.harsh.peakbud.platform

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Draws the tab bar: implemented in Swift by TabBarHostController (iosApp/iosApp/iOSApp.swift) with a system
 * `UITabBar` over the full-screen Compose view.
 */
interface NativeTabBarHost {
    /** [accent] and [darkAccent] (for when the bar looks dark) are ARGB; [dark] asks for the dark appearance (content under the bar is dark). */
    fun render(tabs: List<NativeTab>, selected: Int, visible: Boolean, accent: Int, darkAccent: Int, dark: Boolean)
}

/**
 * The Kotlin side of the iOS tab bar. Screens publish their tabs through [NativeTabBar] (see [nativeTabBar]); Swift
 * draws them via [host] and reports taps with [tabTapped] and the bar's size with [heightChanged].
 */
class NativeTabBarBridge : NativeTabBar {
    var host: NativeTabBarHost? = null
        set(value) { field = value; push() }

    private var measured by mutableStateOf(0.dp)
    override val height: Dp get() = measured

    /** Hides the bar whatever the screen asks, e.g. while the launch splash covers the app. */
    internal var suppressed: Boolean = false
        set(value) { if (field != value) { field = value; push() } }

    private var tabs: List<NativeTab> = emptyList()
    private var selected = 0
    private var visible = false
    private var accent = 0
    private var darkAccent = 0
    private var dark = false
    private var onSelect: (Int) -> Unit = {}

    override fun publish(tabs: List<NativeTab>, selected: Int, visible: Boolean, accent: Int, darkAccent: Int, dark: Boolean, onSelect: (Int) -> Unit) {
        this.onSelect = onSelect
        if (tabs == this.tabs && selected == this.selected && visible == this.visible && accent == this.accent && darkAccent == this.darkAccent && dark == this.dark) return
        this.tabs = tabs; this.selected = selected; this.visible = visible; this.accent = accent; this.darkAccent = darkAccent; this.dark = dark
        push()
    }

    override fun clear() {
        onSelect = {}
        visible = false
        push()
    }

    /** Called by Swift when the person taps tab [index]. */
    fun tabTapped(index: Int) {
        val tab = tabs.getOrNull(index)
        if (tab?.enabled == true) onSelect(index)
        if (tab?.enabled != true || tab.action) push()  // put the selection back where the screen has it
    }

    /** Called by Swift once the system has finished with a tap: the bar shows the tab the screen is on. */
    fun restoreSelection() = push()

    /** Called by Swift whenever the bar is laid out: points from its top edge to the bottom of the screen. */
    fun heightChanged(points: Double) {
        val value = points.coerceAtLeast(0.0).dp
        if (value != measured) measured = value
    }

    private fun push() {
        host?.render(tabs, selected, visible && !suppressed && tabs.isNotEmpty(), accent, darkAccent, dark)
    }
}
