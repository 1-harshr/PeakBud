package com.harsh.peakbud.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import org.jetbrains.compose.resources.DrawableResource

/** Space the tabs take beside or above the system bars. */
internal expect object TabSize {
    /** Width of Classic's rail in landscape. */
    val rail: Dp
    /** Height of Classic's bar in portrait. */
    val bar: Dp
    /** Width of Basic's rail in landscape. */
    val basicRail: Dp
    /** Height of Basic's bar in portrait. */
    val basicBar: Dp
}

/** One destination; [filled] is its icon while selected. */
internal class NavItem(val label: String, val icon: DrawableResource, val filled: DrawableResource, val selected: Boolean, val onClick: () -> Unit)

/** Basic's destinations beside the view, with [top] above and [bottom] below them. */
@Composable
internal expect fun NavRail(items: List<NavItem>, modifier: Modifier, top: @Composable () -> Unit, bottom: @Composable () -> Unit)

/** Basic's destinations under the view. */
@Composable
internal expect fun NavBar(items: List<NavItem>, modifier: Modifier)

/** Classic's tabs beside the view (landscape): Camera, Home, Peaks, Regions while there are any, and Photo, which opens the photo picker and is never selected. */
@Composable
internal expect fun TabRail(selected: Int, overCamera: Boolean, regions: Boolean, onSelect: (Int) -> Unit)

/** The same tabs under the view (portrait). */
@Composable
internal expect fun TabBar(selected: Int, overCamera: Boolean, regions: Boolean, onSelect: (Int) -> Unit)
