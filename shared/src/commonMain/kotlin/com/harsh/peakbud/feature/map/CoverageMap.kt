package com.harsh.peakbud.feature.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.harsh.peakbud.platform.NativePageSheet
import com.harsh.peakbud.data.settings.Hint
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.storageSize
import com.harsh.peakbud.platform.LocalPlatformServices
import com.harsh.peakbud.platform.formatUs
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Plurals
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.*
import kotlin.math.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * Colours of the coverage states, from the theme so light and dark both read. The in-use fill is a bright mint rather
 * than the theme's forest green: over the brown and white topographic base map a dark green tint all but disappears.
 */
private class CoverageColors(val inUse: Color, val inUseFill: Color, val downloaded: Color, val selected: Color, val unavailable: Color,
                             val grid: Color, val position: Color, val dim: Color)

@Composable
private fun coverageColors(): CoverageColors {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < .5f
    return CoverageColors(scheme.primary, TrailCameraColors.steady.copy(alpha = if (dark) .4f else .55f), scheme.secondary, scheme.tertiary, scheme.onSurface,
        scheme.onSurface.copy(alpha = .28f), TrailCameraColors.focusRing, if (dark) Color.Black.copy(alpha = .3f) else Color.Transparent)
}

private val cameraSaver = Saver<MapCamera?, List<Double>>(save = { it?.let { c -> listOf(c.x, c.y, c.zoom) } ?: emptyList() },
    restore = { if (it.size == 3) MapCamera(it[0], it[1], it[2]) else null })
private val selectionSaver = Saver<Set<TileCell>, List<Int>>(save = { cells -> cells.flatMap { listOf(it.lat, it.lon) } },
    restore = { flat -> flat.chunked(2).map { TileCell(it[0], it[1]) }.toSet() })

/**
 * The Regions tab's map: an online topographic base map with the 1° terrain grid over it. Tiles Home is drawing from are
 * solid, other downloaded ones muted, unavailable rows hatched. Tap selects a tile (or, on a downloaded one, shows what
 * holds it); long-press then drag selects a rectangle; plain drags pan and pinches zoom. The grid works without the base
 * map, so offline the user still sees and manages coverage.
 */
@Composable
fun CoverageMap(state: PanoramaState, modifier: Modifier, bottomSpace: Dp, plan: (Set<TileCell>, String) -> CoverageChoice,
                onInstall: (CoverageInstall) -> Unit, onDelete: (RegionPack) -> Unit, onCancel: () -> Unit, onSelectHintUsed: () -> Unit = {}) {
    val strings = rememberTrailStrings()
    val tiles = remember { MapTiles.shared }
    val density = LocalDensity.current
    val tilePx = with(density) { 256.dp.toPx() }
    val haptics = LocalHapticFeedback.current
    val colors = coverageColors()
    var size by remember { mutableStateOf(IntSize.Zero) }
    var camera by rememberSaveable(stateSaver = cameraSaver) { mutableStateOf<MapCamera?>(null) }
    // Until the user pans or zooms, every layout change refits the home view: inside the full-screen dialog the first
    // measured size can be a transient one, and fitting only once left the map showing the whole world.
    var userMoved by rememberSaveable { mutableStateOf(false) }
    var legend by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(stateSaver = selectionSaver) { mutableStateOf(emptySet<TileCell>()) }
    var dragFrom by remember { mutableStateOf<TileCell?>(null) }
    var dragTo by remember { mutableStateOf<TileCell?>(null) }
    var info by remember { mutableStateOf<TileCell?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val holders = remember(state.packs) { Coverage.holders(state.packs) }
    val inUse = state.viewTiles
    fun stateOf(cell: TileCell) = Coverage.state(cell, holders, inUse)
    // Installing turns selected tiles into downloaded ones; only still-downloadable tiles stay selected.
    val selection = selected.filterTo(HashSet()) { stateOf(it) == CellState.DOWNLOADABLE }
    val width = size.width.toFloat(); val height = size.height.toFloat()
    val minZoom = MapCamera.minZoom(width, height, tilePx)
    val maxZoom = MapSource.MAX_ZOOM.toDouble()
    // Padding clears the legend, zoom buttons and hint that float over the map edges.
    fun home(): MapCamera = MapCamera.fit(homeBounds(state), width, height, tilePx, with(density) { (TrailSize.touchTarget + TrailSpace.lg).toPx() }, minZoom, 12.0)
    val homeArea = homeBounds(state)
    LaunchedEffect(size, homeArea) {
        if (size.width > 0 && size.height > 0) camera = camera?.takeIf { userMoved }?.let { it.copy(zoom = it.zoom.coerceIn(minZoom, maxZoom)) } ?: home()
    }
    // Fetch only what is on screen, nearest the centre first; leaving the map abandons queued tiles.
    LaunchedEffect(tiles, tilePx) {
        snapshotFlow { camera to size }.collect { (view, area) ->
            if (view != null && area.width > 0) tiles.request(view.visibleTiles(area.width.toFloat(), area.height.toFloat(), tilePx, MapSource.MAX_ZOOM).map { it.first })
        }
    }
    DisposableEffect(tiles) { onDispose { tiles.request(emptyList()) } }

    val currentCamera by rememberUpdatedState(camera)
    val currentState by rememberUpdatedState(state)
    val currentHolders by rememberUpdatedState(holders)
    fun cellAt(position: Offset) = currentCamera?.cellAt(position, width, height, tilePx)
    val description = strings(Str.map_description, inUse.size, holders.keys.count { it !in inUse }, selection.size)

    Box(modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Canvas(Modifier.fillMaxSize().onSizeChanged { size = it }.semantics { contentDescription = description }
            .pointerInput(tilePx, width, height) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Undecided until the finger lifts (tap), moves or a second finger lands (pan/zoom), or it holds still (rectangle).
                    val outcome = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var result = 0
                        while (result == 0) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            val finger = event.changes.firstOrNull { it.id == down.id }
                            result = when {
                                pressed.isEmpty() -> TAP
                                pressed.size > 1 || finger == null -> TRANSFORM
                                (finger.position - down.position).getDistance() > viewConfiguration.touchSlop -> TRANSFORM
                                else -> 0
                            }
                        }
                        result
                    }
                    when (outcome) {
                        TAP -> cellAt(down.position)?.let { cell ->
                            when (Coverage.state(cell, currentHolders, currentState.viewTiles)) {
                                CellState.DOWNLOADABLE -> selected = Coverage.toggle(selected, cell)
                                else -> info = cell
                            }
                        }
                        null -> {
                            val start = cellAt(down.position) ?: return@awaitEachGesture
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            dragFrom = start; dragTo = start
                            while (true) {
                                val event = awaitPointerEvent()
                                val finger = event.changes.firstOrNull { it.id == down.id }
                                if (finger == null || !finger.pressed) break
                                finger.consume()
                                cellAt(finger.position)?.let { dragTo = it }
                            }
                            val end = dragTo ?: start
                            selected = selected + Coverage.rectangle(start, end).filter { Coverage.state(it, currentHolders, currentState.viewTiles) == CellState.DOWNLOADABLE }
                            dragFrom = null; dragTo = null
                        }
                        else -> do {
                            val event = awaitPointerEvent()
                            val zoom = event.calculateZoom(); val pan = event.calculatePan()
                            val view = currentCamera
                            if (view != null && (zoom != 1f || pan != Offset.Zero)) {
                                userMoved = true
                                camera = view.zoomAround(zoom, event.calculateCentroid(useCurrent = false), width, height, tilePx, minZoom, maxZoom).panBy(pan.x, pan.y, tilePx)
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } while (event.changes.any { it.pressed })
                    }
                }
            }) {
            val view = camera ?: return@Canvas
            tiles.revision // redraw when a tile arrives
            drawBaseMap(view, tiles, tilePx)
            drawRect(colors.dim)
            drawCoverage(view, tilePx, colors, holders, inUse, selection, dragFrom?.let { from -> dragTo?.let { Coverage.rectangle(from, it) } }, state, density.density)
        }

        Column(Modifier.align(Alignment.TopStart).padding(TrailSpace.sm).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
            if (state.importing != null) ImportProgress(state, onCancel)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
                Legend(colors, legend, { legend = !legend }, Modifier.weight(1f, fill = false))
                Column(verticalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
                    MapIconButton(Res.drawable.ic_add, strings(Str.map_zoom_in)) { userMoved = true; camera = camera?.zoomAround(2f, Offset(width / 2, height / 2), width, height, tilePx, minZoom, maxZoom) }
                    MapIconButton(Res.drawable.ic_remove, strings(Str.map_zoom_out)) { userMoved = true; camera = camera?.zoomAround(.5f, Offset(width / 2, height / 2), width, height, tilePx, minZoom, maxZoom) }
                    MapIconButton(Res.drawable.ic_my_location, strings(Str.map_recenter)) { userMoved = false; camera = home() }
                }
            }
            if (tiles.unavailable) Surface(Modifier.align(Alignment.CenterHorizontally), shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
                Text(strings(Str.map_unavailable_offline), Modifier.padding(horizontal = TrailSpace.md, vertical = TrailSpace.xs), style = MaterialTheme.typography.labelMedium)
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = TrailSpace.sm).padding(bottom = bottomSpace), verticalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
            // The how-to hint shows until the first selection, then never again.
            if (selection.isEmpty()) {
                if (state.hintsSeen?.contains(Hint.MAP_SELECT) == false) Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface.copy(alpha = .92f)) {
                    Text(strings(Str.map_hint), Modifier.padding(horizontal = TrailSpace.md, vertical = TrailSpace.sm), style = MaterialTheme.typography.bodySmall)
                }
            } else SelectionBar(selection, plan(selection, strings(Str.coverage_as_area)), state, { selected = emptySet() }) { confirm = true }
            Text(strings(MapSource.attribution), Modifier.align(Alignment.End).background(MaterialTheme.colorScheme.surface.copy(alpha = .8f), MaterialTheme.shapes.extraSmall)
                .padding(horizontal = TrailSpace.xs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }

    val selecting = selection.isNotEmpty()
    LaunchedEffect(selecting) { if (selecting) onSelectHintUsed() }
    if (confirm && selection.isNotEmpty()) CoverageDownloadDialog(selection, state, plan, { confirm = false }) { install ->
        confirm = false; selected = emptySet(); onInstall(install)
    }
    info?.let { cell -> TileInfoDialog(cell, holders[cell.name].orEmpty(), cell.name in inUse, state.importing == null, { info = null }) { info = null; onDelete(it) } }
}

private const val TAP = 1
private const val TRANSFORM = 2

/**
 * What the map opens on: the whole 1° tiles the view reads (so their in-use fill and the grid lines show), the active
 * area's view circle and the user's position, or whichever of those exist.
 */
private fun homeBounds(state: PanoramaState): GeoBounds {
    val points = ArrayList<GeoPoint>()
    for (name in state.viewTiles) TileCell.of(name).let { cell ->
        points += GeoPoint(cell.lat.toDouble().coerceIn(-85.0, 85.0), cell.lon.toDouble())
        points += GeoPoint((cell.lat + 1.0).coerceIn(-85.0, 85.0), (cell.lon + 1.0).coerceAtMost(180.0))
    }
    state.activePack?.let { pack ->
        val radius = state.scene?.radiusM ?: pack.radiusM
        val box = Geography.viewingBounds(state.point, radius)
        points += GeoPoint(box.south.coerceIn(-85.0, 85.0), box.west.coerceIn(-180.0, 180.0))
        points += GeoPoint(box.north.coerceIn(-85.0, 85.0), box.east.coerceIn(-180.0, 180.0))
    }
    state.gpsFix?.point?.let { here -> points += here; if (state.activePack == null) {
        points += GeoPoint((here.latitude - 1).coerceAtLeast(-85.0), (here.longitude - 1).coerceAtLeast(-180.0))
        points += GeoPoint((here.latitude + 1).coerceAtMost(85.0), (here.longitude + 1).coerceAtMost(180.0))
    } }
    if (points.isEmpty()) return GeoBounds(-50.0, -170.0, 70.0, 170.0)
    return GeoBounds(points.minOf { it.latitude }, points.minOf { it.longitude }, points.maxOf { it.latitude }, points.maxOf { it.longitude })
}

/** Base-map tiles, each falling back to a scaled part of a cached ancestor while it loads. */
private fun DrawScope.drawBaseMap(view: MapCamera, tiles: MapTiles, tilePx: Float) {
    for ((key, rect) in view.visibleTiles(size.width, size.height, tilePx, MapSource.MAX_ZOOM)) {
        val dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt())
        val dstSize = IntSize(rect.right.roundToInt() - dstOffset.x, rect.bottom.roundToInt() - dstOffset.y)
        tiles.cached(key)?.let { image ->
            drawImage(image, dstOffset = dstOffset, dstSize = dstSize, filterQuality = FilterQuality.Low)
            continue
        }
        for (up in 1..3) {
            if (key.z - up < 0) break
            val ancestor = TileKey(key.z - up, key.x shr up, key.y shr up)
            val image = tiles.cached(ancestor) ?: continue
            val part = image.width shr up
            drawImage(image, IntOffset((key.x - (ancestor.x shl up)) * part, (key.y - (ancestor.y shl up)) * part), IntSize(part, part),
                dstOffset, dstSize, filterQuality = FilterQuality.Low)
            break
        }
    }
}

/** The terrain grid and its states, the active area, the view circle and the user's position. */
private fun DrawScope.drawCoverage(view: MapCamera, tilePx: Float, colors: CoverageColors, holders: Map<String, List<RegionPack>>,
                                   inUse: Set<String>, selection: Set<TileCell>, dragging: List<TileCell>?, state: PanoramaState, density: Float) {
    val w = size.width; val h = size.height
    val degree = (view.worldPx(tilePx) / 360).toFloat()
    // Unavailable rows as two hatched bands rather than thousands of cells.
    val north = view.toScreen(GeoPoint(Coverage.SUPPORTED_ROWS.last + 1.0, 0.0), w, h, tilePx).y
    val south = view.toScreen(GeoPoint(Coverage.SUPPORTED_ROWS.first.toDouble(), 0.0), w, h, tilePx).y
    if (north > 0) hatched(Rect(0f, 0f, w, north), colors.unavailable, density)
    if (south < h) hatched(Rect(0f, south, w, h), colors.unavailable, density)
    // Grid lines only once a degree is wide enough to aim at.
    if (degree >= 10 * density) {
        val west = view.fromScreen(Offset(0f, h / 2), w, h, tilePx)?.longitude ?: -180.0
        val firstLon = floor(west).toInt()
        val lines = ceil(w / degree).toInt() + 1
        val top = max(north, 0f); val bottom = min(south, h)
        for (i in 0..lines) {
            val x = view.cellRect(TileCell(0, (firstLon + i + 180).mod(360) - 180), w, h, tilePx).left
            if (top < bottom) drawLine(colors.grid, Offset(x, top), Offset(x, bottom), strokeWidth = density * .75f)
        }
        for (lat in Coverage.SUPPORTED_ROWS.first..Coverage.SUPPORTED_ROWS.last + 1) {
            val y = view.toScreen(GeoPoint(lat.toDouble(), 0.0), w, h, tilePx).y
            if (y in 0f..h) drawLine(colors.grid, Offset(0f, y), Offset(w, y), strokeWidth = density * .75f)
        }
    }
    fun visible(rect: Rect) = rect.right >= 0 && rect.left <= w && rect.bottom >= 0 && rect.top <= h
    val dashed = PathEffect.dashPathEffect(floatArrayOf(6 * density, 4 * density))
    for (name in holders.keys) {
        val rect = view.cellRect(TileCell.of(name), w, h, tilePx)
        if (!visible(rect)) continue
        if (name in inUse) {
            drawRect(colors.inUseFill, rect.topLeft, rect.size)
            drawRect(colors.inUse, rect.topLeft, rect.size, style = Stroke(2.5f * density))
        } else {
            drawRect(colors.downloaded.copy(alpha = .2f), rect.topLeft, rect.size)
            drawRect(colors.downloaded.copy(alpha = .7f), rect.topLeft, rect.size, style = Stroke(density))
        }
    }
    for (cell in selection) {
        val rect = view.cellRect(cell, w, h, tilePx)
        if (!visible(rect)) continue
        drawRect(colors.selected.copy(alpha = .35f), rect.topLeft, rect.size)
        drawRect(colors.selected, rect.topLeft, rect.size, style = Stroke(2 * density, pathEffect = dashed))
    }
    dragging?.forEach { cell ->
        val rect = view.cellRect(cell, w, h, tilePx)
        if (visible(rect)) drawRect(colors.selected.copy(alpha = .2f), rect.topLeft, rect.size)
    }
    state.activePack?.let { pack ->
        val b = pack.observerBounds
        val corner = view.toScreen(GeoPoint(b.north, b.west), w, h, tilePx)
        val bottomY = view.toScreen(GeoPoint(b.south, b.west), w, h, tilePx).y
        drawRect(colors.inUse, corner, Size(((b.east - b.west) * degree).toFloat().coerceAtLeast(2 * density), (bottomY - corner.y).coerceAtLeast(2 * density)), style = Stroke(2.5f * density))
        val radius = state.scene?.radiusM ?: pack.radiusM
        val centre = view.toScreen(state.point, w, h, tilePx)
        drawCircle(colors.inUse, (radius * view.pxPerMetre(state.point.latitude, tilePx)).toFloat(), centre, style = Stroke(1.5f * density, pathEffect = dashed))
        drawCircle(colors.inUse, 3.5f * density, centre)
    }
    state.gpsFix?.point?.let { here ->
        val at = view.toScreen(here, w, h, tilePx)
        drawCircle(Color.White, 8 * density, at)
        drawCircle(colors.position, 6 * density, at)
    }
}

/** A tinted rectangle with diagonal lines, so "not available" reads without colour. */
private fun DrawScope.hatched(rect: Rect, color: Color, density: Float) {
    drawRect(color.copy(alpha = .14f), rect.topLeft, rect.size)
    clipRect(rect.left, rect.top, rect.right, rect.bottom) {
        val step = 8 * density
        var x = rect.left - rect.height
        while (x < rect.right) {
            drawLine(color.copy(alpha = .35f), Offset(x, rect.bottom), Offset(x + rect.height, rect.top), strokeWidth = density)
            x += step
        }
    }
}

/** A small "Legend" chip that opens into the key on tap, so the key does not sit on the map all the time. */
@Composable
private fun Legend(colors: CoverageColors, open: Boolean, onToggle: () -> Unit, modifier: Modifier) {
    val strings = rememberTrailStrings()
    Surface(onClick = onToggle, modifier = modifier,
        shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surface.copy(alpha = .92f)) {
        Column(Modifier.heightIn(min = TrailSize.touchTarget).padding(horizontal = TrailSpace.sm, vertical = TrailSpace.xs), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
            Row(Modifier.heightIn(min = TrailSize.touchTarget - TrailSpace.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
                Text(strings(Str.legend), style = MaterialTheme.typography.labelLarge)
                Icon(painterResource(if (open) Res.drawable.ic_expand_less else Res.drawable.ic_expand_more), null, Modifier.size(TrailSize.iconSmall))
            }
            if (open) LegendRows(colors)
        }
    }
}

@Composable
private fun LegendRows(colors: CoverageColors) {
    val strings = rememberTrailStrings()
    LegendRow(strings(Str.legend_in_use)) { drawRect(colors.inUseFill); drawRect(colors.inUse, style = Stroke(2 * density)) }
    LegendRow(strings(Str.legend_downloaded)) { drawRect(colors.downloaded.copy(alpha = .2f)); drawRect(colors.downloaded.copy(alpha = .7f), style = Stroke(density)) }
    LegendRow(strings(Str.legend_downloadable)) { drawRect(colors.grid, style = Stroke(density)) }
    LegendRow(strings(Str.legend_selected)) {
        drawRect(colors.selected.copy(alpha = .35f))
        drawRect(colors.selected, style = Stroke(2 * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * density, 2 * density))))
    }
    LegendRow(strings(Str.legend_unavailable)) { hatched(Rect(Offset.Zero, size), colors.unavailable, density) }
}

@Composable
private fun LegendRow(label: String, swatch: DrawScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
        Canvas(Modifier.size(TrailSize.iconSmall), onDraw = swatch)
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun MapIconButton(icon: DrawableResource, description: String, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(TrailSize.touchTarget)) { Icon(painterResource(icon), contentDescription = description) }
}

/** The running download in words, with how far it is once that is known. */
internal fun downloadText(state: PanoramaState, strings: TrailStrings): String = state.importing.orEmpty().let { text -> state.importPercent?.let { strings(Str.progress_percent, text, it) } ?: text }

/** The running download with its cancel button. */
@Composable
internal fun ImportProgress(state: PanoramaState, onCancel: () -> Unit) {
    val strings = rememberTrailStrings()
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(TrailSpace.lg), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            com.harsh.peakbud.ui.DownloadLine(state)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(downloadText(state, strings), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(enabled = !state.cancelling, onClick = onCancel, contentPadding = PaddingValues(horizontal = TrailSpace.sm)) { Text(strings(Str.cancel)) }
            }
        }
    }
}

internal fun sizeText(install: CoverageInstall, strings: TrailStrings): String = strings(if (install.exactSize) Str.map_selection_size else Str.map_selection_size_estimate,
    storageSize(install.downloadBytes, strings), storageSize(install.installedBytes, strings))

internal fun problemText(problem: CoverageProblem, state: PanoramaState, strings: TrailStrings): String = when (problem) {
    CoverageProblem.NOTHING_SELECTED -> strings(Str.map_hint)
    CoverageProblem.CROSSES_ANTIMERIDIAN -> strings(Str.coverage_problem_antimeridian)
    CoverageProblem.NEEDS_AREA -> strings(Str.coverage_problem_needs_area)
    CoverageProblem.OUT_OF_REACH -> strings(Str.coverage_problem_out_of_reach, state.activePack?.name.orEmpty())
    CoverageProblem.TOO_LARGE -> strings(Str.coverage_problem_too_large)
}

@Composable
private fun SelectionBar(selection: Set<TileCell>, choice: CoverageChoice, state: PanoramaState, onClear: () -> Unit, onDownload: () -> Unit) {
    val strings = rememberTrailStrings()
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface, shadowElevation = TrailElevation.thumb) {
        Row(Modifier.padding(start = TrailSpace.lg, end = TrailSpace.sm, top = TrailSpace.sm, bottom = TrailSpace.sm), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
                Text(strings.quantity(Plurals.map_selected_count, selection.size, selection.size), style = MaterialTheme.typography.titleSmall)
                Text(choice.options.firstOrNull()?.let { sizeText(it, strings) } ?: problemText(choice.problem!!, state, strings),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onClear) { Text(strings(Str.map_clear_selection)) }
            Button(enabled = choice.options.isNotEmpty() && state.importing == null, onClick = onDownload) { Text(strings(Str.map_download_selection)) }
        }
    }
}

/** Confirms how to install the selection, with its size; offers both ways when both make sense. */
@Composable
private fun CoverageDownloadDialog(selection: Set<TileCell>, state: PanoramaState, plan: (Set<TileCell>, String) -> CoverageChoice,
                                   onDismiss: () -> Unit, onInstall: (CoverageInstall) -> Unit) {
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    val centre = remember(selection) {
        GeoPoint(selection.map { it.lat + .5 }.average(), selection.map { it.lon + .5 }.average())
    }
    val fallback = remember(centre) {
        strings(Str.coverage_default_name, formatUs("%.1f° %s", abs(centre.latitude), strings(if (centre.latitude >= 0) Str.n else Str.s)),
            formatUs("%.1f° %s", abs(centre.longitude), strings(if (centre.longitude >= 0) Str.e else Str.w)))
    }
    var name by rememberSaveable(selection) { mutableStateOf(fallback) }
    LaunchedEffect(centre) { runCatching { platform.placeName(centre) }.getOrNull()?.let { place -> if (name == fallback) name = place.take(100) } }
    val choice = remember(selection, name, state.packs, state.activePack, state.gpsFix?.point) { plan(selection, name.ifBlank { fallback }) }
    var chosen by remember(choice.options.size) { mutableIntStateOf(0) }
    val option = choice.options.getOrNull(chosen)
    val summary = strings.quantity(Plurals.map_selected_count, selection.size, selection.size) + (option?.let { " · " + sizeText(it, strings) } ?: "")
    if (NativePageSheet(strings(Str.coverage_download_title), onDismiss) {
        section(footer = if (option == null) problemText(choice.problem!!, state, strings) else null) { text("size", summary, strong = true) }
        section { choice.options.forEachIndexed { index, install -> val (title, detail) = wayText(install, strings); item("way $index", title, detail, on = index == chosen, onTap = { chosen = index }) } }
        if (option is CoverageInstall.Area) section(strings(Str.coverage_area_name)) { field("name", strings(Str.coverage_area_name), name) { name = it.take(100) } }
        section { action("download", strings(Str.map_download_selection), enabled = option != null && state.importing == null && name.isNotBlank(), strong = true) { option?.let(onInstall) } }
    }) return
    AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, title = { Text(strings(Str.coverage_download_title)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
            Text(summary,
                style = MaterialTheme.typography.titleSmall)
            if (option == null) Text(problemText(choice.problem!!, state, strings), style = MaterialTheme.typography.bodyMedium)
            choice.options.forEachIndexed { index, install ->
                val (title, detail) = wayText(install, strings)
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).selectable(index == chosen, role = Role.RadioButton) { chosen = index }
                    .heightIn(min = TrailSize.touchTarget).padding(vertical = TrailSpace.xs), verticalAlignment = Alignment.Top) {
                    if (choice.options.size > 1) RadioButton(index == chosen, onClick = null, modifier = Modifier.padding(end = TrailSpace.sm, top = TrailSpace.xxs))
                    Column(verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (option is CoverageInstall.Area) OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(strings(Str.coverage_area_name)) })
        }
    }, confirmButton = {
        TextButton(enabled = option != null && state.importing == null && name.isNotBlank(), onClick = { option?.let(onInstall) }) { Text(strings(Str.map_download_selection)) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text(strings(Str.cancel)) } })
}

private fun wayText(install: CoverageInstall, strings: TrailStrings): Pair<String, String> = when (install) {
    is CoverageInstall.Area -> strings(Str.coverage_as_area) to strings(Str.coverage_as_area_detail)
    is CoverageInstall.Far -> strings(Str.coverage_as_far, install.plan.name) to strings(Str.coverage_as_far_detail, install.plan.name)
}

/** What holds a downloaded tile, with each pack's delete action; or why a tile can't be downloaded. */
@Composable
private fun TileInfoDialog(cell: TileCell, packs: List<RegionPack>, inUse: Boolean, canDelete: Boolean, onDismiss: () -> Unit, onDelete: (RegionPack) -> Unit) {
    val strings = rememberTrailStrings()
    if (NativePageSheet(strings(Str.tile_title, cell.name.removeSuffix(".hgt")), onDismiss, brief = true) {
        if (packs.isEmpty()) section { body("none", strings(Str.tile_unavailable)) }
        else section(strings(Str.tile_held_by), footer = strings(Str.tile_in_use).takeIf { inUse }) {
            packs.forEach { pack -> item(pack.key, if (pack.kind == PackKind.FAR) strings(Str.far_view_name, pack.name) else pack.name, storageSize(pack.terrainBytes, strings), delete = strings(Str.delete, pack.name),
                enabled = canDelete, onDelete = { onDelete(pack) }) }
        }
    }) return
    AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface, title = { Text(strings(Str.tile_title, cell.name.removeSuffix(".hgt"))) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            if (packs.isEmpty()) Text(strings(Str.tile_unavailable), style = MaterialTheme.typography.bodyMedium)
            else {
                if (inUse) Text(strings(Str.tile_in_use), style = MaterialTheme.typography.bodyMedium)
                Text(strings(Str.tile_held_by), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                packs.forEach { pack ->
                    val name = if (pack.kind == PackKind.FAR) strings(Str.far_view_name, pack.name) else pack.name
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(storageSize(pack.terrainBytes, strings), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(enabled = canDelete, onClick = { onDelete(pack) }) { Text(strings(Str.delete_2)) }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text(strings(Str.close)) } })
}
