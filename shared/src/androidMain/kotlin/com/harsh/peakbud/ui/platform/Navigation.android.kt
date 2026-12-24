package com.harsh.peakbud.ui.platform

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.platform.activity
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.TrailDarkColors
import org.jetbrains.compose.resources.painterResource

internal actual object TabSize {
    actual val rail = 96.dp      // WideNavigationRail, collapsed
    actual val bar = 64.dp       // ShortNavigationBar
    actual val basicRail = rail
    actual val basicBar = 64.dp
}

/** Labels grow with the text size up to here; beyond it five tabs no longer fit side by side. */
private const val MAX_LABEL_SCALE = 1.3f

@Composable
internal actual fun NavRail(items: List<NavItem>, modifier: Modifier, top: @Composable () -> Unit, bottom: @Composable () -> Unit) {
    // Left even where text runs right to left: the view keeps its left side clear.
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Left + WindowInsetsSides.Vertical)
    val width = TabSize.rail + insets.asPaddingValues().calculateLeftPadding(LayoutDirection.Ltr)
    Box(modifier.width(width).fillMaxHeight()) {
        WideNavigationRail(Modifier.fillMaxSize(), windowInsets = insets, arrangement = Arrangement.Center, contentPadding = PaddingValues(vertical = 4.dp),
            colors = WideNavigationRailDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.colorScheme.onSurface)) {
            items.forEach { item ->
                WideNavigationRailItem(selected = item.selected, onClick = item.onClick, railExpanded = false,
                    icon = { NavIcon(item) }, label = { NavLabel(item.label) },
                    colors = WideNavigationRailItemDefaults.colors(selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedTextColorTopIconPosition = MaterialTheme.colorScheme.onSurface, selectedIndicatorColor = MaterialTheme.colorScheme.primaryContainer))
            }
        }
        // On the rail but outside its centred items, so these stay where they are.
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
            Box(Modifier.matchParentSize().windowInsetsPadding(insets).padding(vertical = 4.dp)) {
                Box(Modifier.align(Alignment.TopCenter)) { top() }
                Box(Modifier.align(Alignment.BottomCenter)) { bottom() }
            }
        }
    }
}

@Composable
internal actual fun NavBar(items: List<NavItem>, modifier: Modifier) {
    BarBehindButtons()
    ShortNavigationBar(modifier, containerColor = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.colorScheme.onSurface,
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)) {
        items.forEach { item ->
            ShortNavigationBarItem(selected = item.selected, onClick = item.onClick, icon = { NavIcon(item) }, label = { NavLabel(item.label) },
                colors = ShortNavigationBarItemDefaults.colors(selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColorTopIconPosition = MaterialTheme.colorScheme.onSurface, selectedIndicatorColor = MaterialTheme.colorScheme.primaryContainer))
        }
    }
}

/** The bar runs on under a 3-button navigation bar, so the system needn't lay its own light or dark strip over it. */
@Composable
private fun BarBehindButtons() {
    if (Build.VERSION.SDK_INT < 29) return
    val window = LocalView.current.context.activity()?.window ?: return
    DisposableEffect(window) {
        val before = window.isNavigationBarContrastEnforced
        window.isNavigationBarContrastEnforced = false
        onDispose { window.isNavigationBarContrastEnforced = before }
    }
}

@Composable
private fun NavIcon(item: NavItem) = Icon(painterResource(if (item.selected) item.filled else item.icon), contentDescription = null)

@Composable
private fun NavLabel(text: String) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(MAX_LABEL_SCALE))) { Text(text, maxLines = 1) }
}

@Composable
internal actual fun TabRail(selected: Int, overCamera: Boolean, regions: Boolean, onSelect: (Int) -> Unit) =
    OverCamera(overCamera) { NavRail(tabs(selected, regions, onSelect), Modifier, top = {}, bottom = {}) }

@Composable
internal actual fun TabBar(selected: Int, overCamera: Boolean, regions: Boolean, onSelect: (Int) -> Unit) =
    OverCamera(overCamera) { NavBar(tabs(selected, regions, onSelect), Modifier) }

/** Dark tabs under the camera picture in either theme. */
@Composable
private fun OverCamera(on: Boolean, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (on) TrailDarkColors else MaterialTheme.colorScheme, content = content)

@Composable
private fun tabs(selected: Int, regions: Boolean, onSelect: (Int) -> Unit): List<NavItem> {
    val strings = rememberTrailStrings()
    val shown = listOf(Triple(Str.camera, Res.drawable.ic_photo_camera, Res.drawable.ic_photo_camera_filled), Triple(Str.home, Res.drawable.ic_home, Res.drawable.ic_home_filled),
        Triple(Str.peaks, Res.drawable.ic_landscape, Res.drawable.ic_landscape_filled), Triple(Str.regions, Res.drawable.ic_map, Res.drawable.ic_map_filled)).take(if (regions) 4 else 3) +
        Triple(Str.photo_tab, Res.drawable.ic_image, Res.drawable.ic_image_filled)
    // Photo opens the picker over the tab that is showing, so it is never the selected one.
    return shown.mapIndexed { index, (label, icon, filled) -> NavItem(strings(label), icon, filled, index == selected && index != shown.lastIndex) { onSelect(index) } }
}
