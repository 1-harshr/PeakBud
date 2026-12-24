package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.*
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

internal actual object TabSize {
    actual val rail = TrailSize.tabWidth + TrailSpace.lg
    actual val bar = TrailSize.bottomBarClearance
    actual val basicRail = 80.dp
    actual val basicBar = 80.dp
}

@Composable
internal actual fun NavRail(items: List<NavItem>, modifier: Modifier, top: @Composable () -> Unit, bottom: @Composable () -> Unit) {
    NavigationRail(modifier.fillMaxHeight(), containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .6f), contentColor = MaterialTheme.colorScheme.onSurface,
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)) {
        top()
        Spacer(Modifier.weight(1f))
        items.forEach { item ->
            NavigationRailItem(selected = item.selected, onClick = item.onClick,
                icon = { Icon(painterResource(item.icon), contentDescription = null) }, label = { Text(item.label) })
        }
        Spacer(Modifier.weight(1f))
        bottom()
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal actual fun NavBar(items: List<NavItem>, modifier: Modifier) {
    NavigationBar(modifier, containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .6f)) {
        items.forEach { item ->
            NavigationBarItem(selected = item.selected, onClick = item.onClick,
                icon = { Icon(painterResource(item.icon), contentDescription = null) }, label = { Text(item.label) })
        }
    }
}

/**
 * Floating tab bar. A highlight pill springs between tabs; press and slide across the bar to move it with your
 * finger, iOS style, with a tick on each tab you cross. Lifting your finger opens the tab under it.
 * Items are equal width and never change structure, which keeps the slide smooth (and avoids a Compose crash
 * that structural changes caused on rapid switching).
 */
/** Landscape navigation: the same pill style as the bottom bar, stacked vertically on the left edge. */
@Composable
internal actual fun TabRail(selected: Int, overCamera: Boolean, regions: Boolean, onSelect: (Int) -> Unit) {
    val modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)).padding(start = TrailSpace.sm)
    val strings = rememberTrailStrings()
    val tabs = listOf(strings(Str.camera) to Res.drawable.ic_photo_camera, strings(Str.home) to Res.drawable.ic_home, strings(Str.peaks) to Res.drawable.ic_landscape, strings(Str.regions) to Res.drawable.ic_map).take(if (regions) 4 else 3) + (strings(Str.photo_tab) to Res.drawable.ic_image)
    val pill = if (overCamera) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
    val onPill = if (overCamera) Color.White else MaterialTheme.colorScheme.onPrimaryContainer
    // The rail is the theme's inverse surface (dark in light theme, light in dark theme), so its labels take the
    // matching inverse colour; over the camera it is a dark veil with white labels.
    val onRail = if (overCamera) Color.White else MaterialTheme.colorScheme.inverseOnSurface
    Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = if (overCamera) Color.Black.copy(alpha = .55f) else MaterialTheme.colorScheme.inverseSurface,
        contentColor = onRail, shadowElevation = if (overCamera) TrailSpace.none else TrailSpace.md) {
        Column(Modifier.padding(TrailSpace.xs), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
            tabs.forEachIndexed { index, (label, icon) -> key(label) {
                val active = index == selected
                val tint by androidx.compose.animation.animateColorAsState(if (active) onPill else onRail.copy(alpha = .72f), label = "rail")
                Column(Modifier.size(TrailSize.tabWidth, TrailSize.tabHeight).clip(MaterialTheme.shapes.large)
                    .background(if (active) pill else Color.Transparent).clickable { onSelect(index) }
                    .semantics(mergeDescendants = true) { role = Role.Tab; this.selected = active; contentDescription = label },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(painterResource(icon), null, Modifier.size(TrailSize.icon), tint = tint)
                    Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
                }
            } }
        }
    }
}

@Composable
internal actual fun TabBar(selected: Int, overCamera: Boolean, regions: Boolean, onSelect: (Int) -> Unit) {
    val modifier = Modifier.navigationBarsPadding().padding(bottom = TrailSpace.md)
    val strings = rememberTrailStrings()
    val tabs = listOf(strings(Str.camera) to Res.drawable.ic_photo_camera, strings(Str.home) to Res.drawable.ic_home, strings(Str.peaks) to Res.drawable.ic_landscape, strings(Str.regions) to Res.drawable.ic_map).take(if (regions) 4 else 3) + (strings(Str.photo_tab) to Res.drawable.ic_image)
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val windowWidth = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val labelWidth = with(density) { tabs.maxOf { measurer.measure(it.first, MaterialTheme.typography.labelSmall).size.width }.toDp() }
    val itemWidth = minOf(maxOf(TrailSize.tabWidth, labelWidth + TrailSpace.lg), (windowWidth - TrailSpace.xxl) / tabs.size)
    val itemHeight = TrailSize.tabHeight
    val itemPx = with(androidx.compose.ui.platform.LocalDensity.current) { itemWidth.toPx() }
    val maxPx = itemPx * (tabs.size - 1)
    val scope = rememberCoroutineScope()
    val indicator = remember { androidx.compose.animation.core.Animatable(selected * itemPx) }
    val glide = androidx.compose.animation.core.spring<Float>(dampingRatio = .78f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
    var dragging by remember { mutableStateOf(false) }
    var hover by remember { mutableIntStateOf(selected) }
    val currentSelected by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    LaunchedEffect(selected, itemPx) { if (!dragging) { hover = selected; indicator.animateTo(selected * itemPx, glide) } }
    val lift by androidx.compose.animation.core.animateFloatAsState(if (dragging) 1.08f else 1f, label = "lift")
    val pill = if (overCamera) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
    val onPill = if (overCamera) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
    // Over the camera the bar turns translucent so the scene shows through; elsewhere it is solid forest green.
    Surface(modifier, shape = CircleShape, color = if (overCamera) TrailCameraColors.scrim else MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = if (overCamera) Color.White else MaterialTheme.colorScheme.onSurface, shadowElevation = if (overCamera) TrailElevation.none else TrailElevation.floating) {
        Box(Modifier.padding(TrailSpace.sm).size(itemWidth * tabs.size, itemHeight)
            .pointerInput(itemPx, tabs.size) {
                fun indexAt(x: Float) = (x / itemPx).toInt().coerceIn(0, tabs.size - 1)
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        dragging = true
                        hover = indexAt(start.x)
                        scope.launch { indicator.animateTo((start.x - itemPx / 2).coerceIn(0f, maxPx), androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessHigh)) }
                    },
                    onDragEnd = {
                        dragging = false
                        val target = hover
                        // Photo (last) opens over the tab that is showing, so the highlight goes back to it.
                        if (target == tabs.lastIndex) hover = currentSelected
                        scope.launch { indicator.animateTo(hover * itemPx, glide) }
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
                        select(target)
                    },
                    onDragCancel = { dragging = false; hover = currentSelected; scope.launch { indicator.animateTo(currentSelected * itemPx, glide) } },
                ) { change, dx ->
                    change.consume()
                    val x = (indicator.value + dx).coerceIn(0f, maxPx)
                    scope.launch { indicator.snapTo(x) }
                    val under = indexAt(x + itemPx / 2)
                    if (under != hover) { hover = under; haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick) }
                }
            }) {
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(indicator.value.roundToInt(), 0) }.size(itemWidth, itemHeight)
                .graphicsLayer { scaleX = lift; scaleY = lift }.clip(CircleShape).background(pill))
            Row {
                tabs.forEachIndexed { index, (label, icon) -> key(label) {
                    val lit = index == (if (dragging) hover else selected)
                    val tint by androidx.compose.animation.animateColorAsState(if (lit) onPill else if (overCamera) Color.White.copy(alpha = .85f) else MaterialTheme.colorScheme.onSurfaceVariant, label = "tint")
                    Column(Modifier.size(itemWidth, itemHeight).clip(CircleShape)
                        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { onSelect(index) }
                        .semantics(mergeDescendants = true) { role = Role.Tab; this.selected = index == selected; contentDescription = label },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(painterResource(icon), contentDescription = null, Modifier.size(TrailSize.icon), tint = tint)
                        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } }
            }
        }
    }
}
