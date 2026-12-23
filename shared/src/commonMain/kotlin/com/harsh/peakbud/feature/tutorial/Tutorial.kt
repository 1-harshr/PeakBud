package com.harsh.peakbud.feature.tutorial

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.window.Dialog
import com.harsh.peakbud.platform.fullScreenDialogProperties
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.StringRes
import com.harsh.peakbud.resources.Res
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.core.alignment.TerrainSkyline
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.terrain.TerrainEngine
import com.harsh.peakbud.data.settings.Preferences
import com.harsh.peakbud.data.terrain.DemoTerrain
import com.harsh.peakbud.feature.panorama.PanoramaCanvas
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.distance
import com.harsh.peakbud.feature.panorama.height
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.*

/**
 * Walkthrough opened from Settings. Every illustration is demo material: a rendered "camera" scene and the real skyline
 * renderer fed by the built-in fictional terrain, so nothing depends on the phone's camera, location or downloads.
 * Simple mode gets its own shorter walk through only what Simple has (no alignment, Peaks list or Regions tab).
 * Landscape (Simple's default) puts the illustration and the text side by side; portrait stacks them. The text scrolls
 * if it ever runs out of room, so it is never cut off.
 */
@Composable
fun TutorialScreen(preferences: Preferences, onClose: () -> Unit) {
    val strings = rememberTrailStrings()
    val scene = rememberDemoScene().let { demo ->
        // The made-up summits are smooth domes, so the engine calls every one "maybe". Simple names only peaks in view,
        // which would leave its skyline illustration without a single name; there they count as in view.
        remember(demo, preferences.simpleMode) {
            if (!preferences.simpleMode) demo
            else demo?.let { it.copy(peaks = it.peaks.map { p -> if (p.visibility == Visibility.UNCERTAIN) p.copy(visibility = Visibility.TERRAIN_VISIBLE) else p }) }
        }
    }
    val pages = if (preferences.simpleMode) listOf(
        TutorialPage(TutorialArt.CAMERA, Str.tutorial_camera_title, Str.tutorial_camera_body),
        TutorialPage(TutorialArt.SKYLINE, Str.tutorial_skyline_title_simple, Str.tutorial_skyline_body_simple),
        TutorialPage(TutorialArt.AREAS, Str.tutorial_regions_title, Str.tutorial_areas_body_simple),
        TutorialPage(TutorialArt.READY, Str.tutorial_ready_title, Str.tutorial_ready_body),
    ) else listOf(
        TutorialPage(TutorialArt.CAMERA, Str.tutorial_camera_title, Str.tutorial_camera_body),
        TutorialPage(TutorialArt.ALIGN, Str.tutorial_align_title, Str.tutorial_align_body),
        TutorialPage(TutorialArt.SKYLINE, Str.tutorial_home_title, Str.tutorial_home_body),
        TutorialPage(TutorialArt.PEAKS, Str.tutorial_peaks_title, Str.tutorial_peaks_body),
        TutorialPage(TutorialArt.AREAS, Str.tutorial_regions_title, Str.tutorial_regions_body),
        TutorialPage(TutorialArt.READY, Str.tutorial_ready_title, Str.tutorial_ready_body),
    )
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onClose, properties = fullScreenDialogProperties()) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                // Side by side whenever the screen is wider than tall: a stacked illustration would be a thin strip.
                val wide = maxWidth > maxHeight
                val barPadding = if (wide) TrailSpace.xs else TrailSpace.sm
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = TrailSpace.lg, vertical = barPadding), verticalAlignment = Alignment.CenterVertically) {
                        Text(strings(Str.tutorial), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        // The last page has Done; Skip there would be a second way to say the same. Its room stays so the bar doesn't jump.
                        if (pager.currentPage < pages.lastIndex) TextButton(onClick = onClose) { Text(strings(Str.tutorial_skip)) }
                        else Box(Modifier.minimumInteractiveComponentSize())
                    }
                    HorizontalPager(pager, Modifier.weight(1f)) { index ->
                        val page = pages[index]
                        val art = @Composable { modifier: Modifier ->
                            Box(modifier.clip(MaterialTheme.shapes.large)) {
                                when (page.art) {
                                    TutorialArt.CAMERA -> DemoCamera(scene, Modifier.fillMaxSize(), mode = CameraDemo.LABELS, useFeet = preferences.useFeet, pinTop = TrailSpace.sm)
                                    TutorialArt.ALIGN -> DemoCamera(scene, Modifier.fillMaxSize(), mode = CameraDemo.ALIGN, useFeet = preferences.useFeet, pinTop = TrailSpace.sm)
                                    TutorialArt.SKYLINE -> DemoHome(scene, preferences, Modifier.fillMaxSize())
                                    TutorialArt.PEAKS -> DemoPeaks(scene, preferences, Modifier.fillMaxSize())
                                    TutorialArt.AREAS -> DemoRegions(preferences.simpleMode, Modifier.fillMaxSize())
                                    TutorialArt.READY -> DemoReady(preferences.simpleMode, Modifier.fillMaxSize())
                                }
                            }
                        }
                        val words = @Composable { modifier: Modifier ->
                            Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                                Text(strings(page.title), style = MaterialTheme.typography.headlineSmall)
                                Text(strings(page.body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (wide) Row(Modifier.fillMaxSize().padding(horizontal = TrailSpace.lg), horizontalArrangement = Arrangement.spacedBy(TrailSpace.xl)) {
                            art(Modifier.weight(1.2f).fillMaxHeight())
                            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) { words(Modifier.fillMaxWidth()) }
                        } else Column(Modifier.fillMaxSize().padding(horizontal = TrailSpace.lg), verticalArrangement = Arrangement.spacedBy(TrailSpace.lg)) {
                            art(Modifier.fillMaxWidth().weight(1f))
                            // At most half the page, so the illustration always keeps room; longer text scrolls.
                            words(Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * .4f))
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = TrailSpace.lg, vertical = if (wide) TrailSpace.sm else TrailSpace.lg),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.widthIn(min = TrailSize.sidePanel / 3)) {
                            if (pager.currentPage > 0) TextButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }) { Text(strings(Str.tutorial_back)) }
                        }
                        Row(Modifier.weight(1f).semantics { contentDescription = strings(Str.tutorial_step, pager.currentPage + 1, pages.size) },
                            horizontalArrangement = Arrangement.Center) {
                            repeat(pages.size) { i ->
                                val active = i == pager.currentPage
                                Box(Modifier.padding(horizontal = TrailSpace.xxs).size(if (active) TrailSpace.lg else TrailSpace.sm, TrailSpace.sm).clip(CircleShape)
                                    .background(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
                            }
                        }
                        Box(Modifier.widthIn(min = TrailSize.sidePanel / 3), contentAlignment = Alignment.CenterEnd) {
                            val last = pager.currentPage == pages.lastIndex
                            Button(onClick = { if (last) onClose() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) {
                                Text(strings(if (last) Str.tutorial_done else Str.tutorial_next))
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class TutorialArt { CAMERA, ALIGN, SKYLINE, PEAKS, AREAS, READY }

private class TutorialPage(val art: TutorialArt, val title: StringRes, val body: StringRes)

/** The fictional demo landscape, calculated by the real terrain engine once per tutorial. */
@Composable
private fun rememberDemoScene(): MountainScene? {
    var scene by remember { mutableStateOf<MountainScene?>(null) }
    LaunchedEffect(Unit) {
        scene = withContext(Dispatchers.Default) {
            val terrain = DemoTerrain()
            val ground = (terrain.sample(DemoTerrain.VIEWPOINT) as TerrainSample.Valid).heightM
            TerrainEngine().calculate(Observer(DemoTerrain.VIEWPOINT, ground, datum = VerticalDatum.SYNTHETIC), terrain, DemoTerrain.peaks,
                CalculationSettings(50_000.0, .5))
        }
    }
    return scene
}

internal enum class CameraDemo { LABELS, ALIGN }

/**
 * Rendered stand-in for camera footage: sky, distant range, nearer ridge and haze drawn from the demo skyline, with a
 * gentle hand-held sway. ALIGN mode loops the alignment story: labels start a few degrees off (compass estimate), the
 * skyline is traced, then the labels settle onto the summits with green rings.
 */
/**
 * [storyProgress] drives the alignment story from outside (0..1, held at 1 once aligned) for the Camera tab in Demo
 * mode; null loops it, as in the tutorial. [showPill] draws the tutorial's own status pill. [useFeet] picks the
 * heights' unit; [pinTop] is the highest a name may reach (below the screen chrome on the Camera tab).
 */
@Composable
internal fun DemoCamera(scene: MountainScene?, modifier: Modifier, mode: CameraDemo, storyProgress: Float? = null, showPill: Boolean = true,
                        useFeet: Boolean = false, pinTop: Dp = TrailSpace.xxl * 2) {
    val strings = rememberTrailStrings()
    val sway = rememberInfiniteTransition(label = "sway")
    val swing by sway.animateFloat(-4f, 4f, infiniteRepeatable(tween(7_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "heading")
    val looping by sway.animateFloat(0f, 1f, infiniteRepeatable(tween(7_500, easing = LinearEasing)), label = "story")
    val story = storyProgress ?: looping
    val labelType = peakLabelTypography()
    val units = remember(useFeet) { PanoramaState(preferences = Preferences(useFeet = useFeet)) }
    if (scene == null) { Box(modifier.background(TrailCameraColors.labelSurface)); return }
    val skyline = remember(scene) { TerrainSkyline(scene.horizon) }
    val visible = remember(scene) { scene.peaks.filter { it.visibility != Visibility.OCCLUDED && it.elevationDeg != null } }
    val centre = remember(scene) { visible.maxByOrNull { it.peak.publishedHeightM ?: 0.0 }?.bearingDeg ?: 0.0 }
    val labels = remember(scene, useFeet) { visible.associateWith { p -> p.peak.publishedHeightM?.let { height(it, units, strings) } } }
    // What the sway (and the alignment offset) can bring into a wide frame.
    val near = remember(scene) { visible.filter { abs(Geography.wrap180(it.bearingDeg - centre)) < 45 } }
    // Alignment story phases: compass estimate, tracing the skyline, settling, aligned.
    val aligning = mode == CameraDemo.ALIGN
    val offset = if (!aligning) 0.0 else when {
        story < .3f -> 5.0
        story < .55f -> 5.0
        story < .7f -> 5.0 * (1 - (story - .55f) / .15f)
        else -> 0.0
    }
    val scan = if (aligning && story >= .3f && story < .55f) (story - .3f) / .25f else null
    val aligned = aligning && story >= .7f
    Box(modifier) {
        Canvas(modifier.fillMaxSize().semantics { contentDescription = strings(Str.tutorial_demo_footage_description) }) {
            val w = size.width; val h = size.height
            if (w <= 0 || h <= 0) return@Canvas
            val textSize = labelType.detailPx * 1.05f; val top = pinTop.toPx()
            // A telephoto-like view and a horizon below centre make the range fill the frame like a real photo. A short,
            // wide frame (the tutorial in landscape) would push the summits and their names off the top, so there the
            // horizon drops and the view widens until the highest summit leaves room for its name.
            val pitch = 2.5
            val rise = (near.maxOfOrNull { it.elevationDeg!! } ?: pitch) - pitch
            val headroom = top + (near.maxOfOrNull { PeakPins.headroom(this, labelType.text, textSize, it.peak.name, labels[it], TrailSpace.lg.toPx()) } ?: 0f)
            var pxPerDegree = w / 56.0
            val horizon = (headroom + rise * pxPerDegree).toFloat().coerceIn(h * .62f, h * .8f)
            if (rise > 0 && horizon - rise * pxPerDegree < headroom) pxPerDegree = max(w / 150.0, (horizon - headroom) / rise)
            val hfov = w / pxPerDegree
            val heading = centre + swing
            fun x(bearing: Double) = (w / 2 + Geography.wrap180(bearing - heading) * pxPerDegree).toFloat()
            fun y(elevation: Double) = (horizon - (elevation - pitch) * pxPerDegree).toFloat()
            drawRect(Brush.verticalGradient(listOf(Color(0xFF5E9FD6), Color(0xFFB9D7EC), Color(0xFFE6EEF0))))
            fun ridge(scale: Double, lift: Double, parallax: Double, top: Color, bottom: Color) {
                val path = Path(); var started = false
                var px = 0f
                while (px <= w + 4) {
                    val bearing = heading + (px / w - .5) * hfov * parallax
                    val e = (skyline.elevation(Geography.wrap360(bearing)) ?: 0.0) * scale + lift
                    if (!started) { path.moveTo(px, y(e)); started = true } else path.lineTo(px, y(e))
                    px += 3f
                }
                path.lineTo(w, h); path.lineTo(0f, h); path.close()
                drawPath(path, Brush.verticalGradient(listOf(top, bottom), startY = h * .25f, endY = h))
            }
            ridge(1.0, 0.0, 1.0, Color(0xFF8FA4B8), Color(0xFF55697A))       // distant range
            ridge(.45, -2.6, 1.6, Color(0xFF4F6B4E), Color(0xFF243A2B))      // nearer forested ridge, moves faster
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = .10f), Color.Transparent), startY = horizon - h * .22f, endY = horizon))
            val horizonY = y(0.0)
            if (horizonY in 0f..h) drawLevelHorizon(
                com.harsh.peakbud.core.projection.ScreenLine(com.harsh.peakbud.core.projection.ScreenPoint(0f, horizonY),
                    com.harsh.peakbud.core.projection.ScreenPoint(w, horizonY)), Color.White, TrailCameraColors.scrim,
                strings(Str.level_horizon), labelType.axisPx, labelType.text)
            scan?.let { f ->
                var px = 0f
                while (px <= w * f) {
                    val bearing = heading + (px / w - .5) * hfov
                    skyline.elevation(Geography.wrap360(bearing))?.let { drawCircle(TrailCameraColors.uncertain, 2.2f * density, Offset(px, y(it))) }
                    px += 5f
                }
            }
            // Same still pins as the real camera.
            val style = PinStyle(stick = Color.White, dot = Color.White, nameSurface = Color.White, nameText = Color(0xFF1B2B25),
                heightSurface = TrailCameraColors.pinHeight, heightText = Color.White, ring = if (aligned) TrailCameraColors.alignedRing else null)
            val candidates = visible.sortedByDescending { it.peak.publishedHeightM ?: 0.0 }
                .map { PinCandidate(it, x(it.bearingDeg + offset), y(it.elevationDeg!!), it.peak.name, labels[it]) }
                .filter { it.x in 0f..w }
            for (pin in PeakPins.place(this, labelType.text, candidates, textSize, top)) {
                PeakPins.draw(this, labelType.text, pin.x, pin.y, pin.name, pin.height, style, textSize, top)
            }
        }
        if (showPill) DemoBadge(Modifier.align(Alignment.TopStart).padding(TrailSpace.md))
        if (aligning && showPill) Surface(Modifier.align(Alignment.BottomCenter).padding(TrailSpace.lg), shape = CircleShape,
            color = TrailCameraColors.scrim, contentColor = Color.White) {
            Row(Modifier.padding(horizontal = TrailSpace.lg, vertical = TrailSpace.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                when {
                    aligned -> { Box(Modifier.size(TrailSpace.sm).clip(CircleShape).background(TrailCameraColors.alignedRing)); Text(strings(Str.aligned_with_camera), style = MaterialTheme.typography.labelLarge) }
                    scan != null -> { CircularProgressIndicator(Modifier.size(TrailSize.iconSmall), color = Color.White, strokeWidth = TrailStroke.selected); Text(strings(Str.aligning), style = MaterialTheme.typography.labelLarge) }
                    else -> Text(strings(Str.align_with_camera), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun DemoBadge(modifier: Modifier) {
    val strings = rememberTrailStrings()
    Surface(modifier, shape = CircleShape, color = TrailCameraColors.scrim, contentColor = Color.White) {
        Text(strings(Str.tutorial_demo_footage), Modifier.padding(horizontal = TrailSpace.md, vertical = TrailSpace.xs), style = MaterialTheme.typography.labelMedium)
    }
}

/** The real Home skyline renderer showing the demo landscape, slowly panning. */
@Composable
private fun DemoHome(scene: MountainScene?, preferences: Preferences, modifier: Modifier) {
    val pan = rememberInfiniteTransition(label = "pan")
    val heading by pan.animateFloat(300f, 420f, infiniteRepeatable(tween(16_000, easing = LinearEasing), RepeatMode.Reverse), label = "heading")
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        // The canvas puts the highest summit at 45 % of the height; a short frame (landscape) leaves too little room
        // above it for the tilted names, so there the relief sits lower, keeping about [HomeNameRoom] above it.
        // Simple's upright name cards need little room and its canvas already lifts the relief in landscape.
        val simpleChrome = com.harsh.peakbud.ui.simple.theme.LocalSceneChrome.current.simplePins != null
        val top = if (simpleChrome) .45f else (HomeNameRoom / maxHeight).coerceIn(.45f, .7f)
        if (scene != null) PanoramaCanvas(PanoramaState(scene = scene, initialized = true, heading = Geography.wrap360(heading.toDouble()), fov = 90.0,
            preferences = preferences.copy(demoMode = true)), Modifier.fillMaxSize(), onPan = {}, onPeak = {}, dragHint = true,
            reliefBand = if (top > .45f) top..(top + .18f).coerceAtMost(.88f) else null)
        // The canvas caption already reads "Demo landscape"; a badge here would cover the compass scale.
    }
}

/** Room the demo skyline keeps above its highest summit: the compass strip plus a tilted name and height. */
private val HomeNameRoom = 190.dp

/** Peaks as Full's Peaks tab lists them, from the demo landscape: as many rows as fit, up to five. */
@Composable
private fun DemoPeaks(scene: MountainScene?, preferences: Preferences, modifier: Modifier) {
    val strings = rememberTrailStrings()
    val state = PanoramaState(preferences = preferences)
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        val rows = ((maxHeight - TrailSpace.md * 2) / PeakRowHeight).toInt().coerceIn(1, 5)
        Column(Modifier.fillMaxSize().padding(TrailSpace.md), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs, Alignment.CenterVertically)) {
            scene?.peaks?.sortedWith(compareBy<PeakView> { it.visibility.ordinal }.thenBy { it.distanceM })
                ?.take(rows)?.forEach { peak ->
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = TrailSpace.lg, vertical = TrailSpace.md), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(peak.peak.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(listOfNotNull(peak.peak.publishedHeightM?.let { height(it, state, strings) }, distance(peak.distanceM, state, strings)).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        // As on the Peaks tab, only exceptions get a pill; peaks in view need none.
                        val pill = when (peak.visibility) {
                            Visibility.TERRAIN_VISIBLE -> null
                            Visibility.UNCERTAIN -> strings(Str.maybe) to MaterialTheme.colorScheme.tertiary
                            else -> strings(Str.hidden) to MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        pill?.let { (label, tone) ->
                            Surface(shape = CircleShape, color = tone.copy(alpha = .12f), contentColor = tone) {
                                Text(label, Modifier.padding(horizontal = TrailSpace.sm, vertical = TrailSpace.xxs), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One row of [DemoPeaks] with its gap: two lines of text and their padding. */
private val PeakRowHeight = 68.dp

/**
 * An example of the Regions tab (Simple: Settings › Hiking areas): a small download around you, then other areas.
 * Centred, and scrolls rather than cuts a card off if the frame is very short.
 */
@Composable
private fun DemoRegions(simple: Boolean, modifier: Modifier) {
    val strings = rememberTrailStrings()
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(TrailSpace.md), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Text(strings(if (simple) Str.simple_download_around_you else Str.near_you).uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DemoRegionCard(strings(Str.tutorial_example_nearby), strings(Str.tutorial_example_nearby_detail), highlighted = true)
            Text(strings(if (simple) Str.simple_browse_areas else Str.closest_first).uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DemoRegionCard(strings(Str.tutorial_example_area), strings(Str.tutorial_example_area_detail), highlighted = false)
        }
    }
}

@Composable
private fun DemoRegionCard(title: String, detail: String, highlighted: Boolean) {
    val strings = rememberTrailStrings()
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth(),
        border = androidx.compose.foundation.BorderStroke(if (highlighted) TrailStroke.selected else TrailStroke.thin,
            if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(TrailSpace.lg), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Never squeezed: the button keeps its whole label and the text beside it wraps instead.
            if (highlighted) Button(onClick = {}, contentPadding = PaddingValues(horizontal = TrailSpace.lg)) { Text(strings(Str.download_action), maxLines = 1, softWrap = false) }
            else FilledTonalIconButton(onClick = {}) { Icon(painterResource(Res.drawable.ic_download), null) }
        }
    }
}

/** A few tips. Simple's only mention what Simple has; centred, and they scroll rather than get cut off. */
@Composable
private fun DemoReady(simple: Boolean, modifier: Modifier) {
    val strings = rememberTrailStrings()
    val tips = if (simple) listOf(Res.drawable.ic_landscape to Str.tutorial_tip_tap_simple, Res.drawable.ic_tune to Str.tutorial_tip_peaks_to_show_simple,
        Res.drawable.ic_settings to Str.tutorial_tip_classic_simple)
    else listOf(Res.drawable.ic_photo_camera to Str.tutorial_tip_nudge, Res.drawable.ic_landscape to Str.tutorial_tip_tap,
        Res.drawable.ic_settings to Str.tutorial_tip_demo)
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(TrailSpace.lg), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
            tips.forEach { (icon, text) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
                    Box(Modifier.size(TrailSize.touchTarget).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Text(strings(text), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Start)
                }
            }
        }
    }
}
