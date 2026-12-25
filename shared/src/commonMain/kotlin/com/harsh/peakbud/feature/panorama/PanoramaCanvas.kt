package com.harsh.peakbud.feature.panorama

import com.harsh.peakbud.platform.currentTimeMillis
import com.harsh.peakbud.ui.theme.*
import com.harsh.peakbud.ui.text.*
import com.harsh.peakbud.ui.text.Str
import androidx.compose.ui.geometry.Rect
import com.harsh.peakbud.platform.formatUs
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.projection.PanoramaProjector
import com.harsh.peakbud.core.projection.TiltFollow
import com.harsh.peakbud.core.projection.PanoramaOutline
import com.harsh.peakbud.core.projection.toLabel
import com.harsh.peakbud.core.sky.Sun
import kotlin.math.*

@Composable
/**
 * [dragHint] adds "drag to look around" to the caption until the user has dragged once ([onDragged]); after that the
 * caption only says how far peaks are shown. Stretched heights are explained in the info dialog, not the caption.
 */
fun PanoramaCanvas(state: PanoramaState, modifier: Modifier, onPan: (Double) -> Unit, onPeak: (PeakView) -> Unit, onZoom: (Float) -> Unit = {},
                   compassStartInset: androidx.compose.ui.unit.Dp = TrailSpace.none, dragHint: Boolean = false, onDragged: () -> Unit = {},
                   reliefBand: ClosedFloatingPointRange<Float>? = null) {
    val strings = rememberTrailStrings()
    val palette = LocalTrailSceneColors.current
    // Classic draws everything; the Simple UI's theme turns the extras off (see SceneChrome).
    val chrome = com.harsh.peakbud.ui.simple.theme.LocalSceneChrome.current
    // Keeps names and captions clear of the navigation rail and a side camera cutout in landscape.
    val safeLeft = with(androidx.compose.ui.platform.LocalDensity.current) { com.harsh.peakbud.ui.simple.theme.LocalViewStartInset.current.toPx() }
    val safeRight = with(androidx.compose.ui.platform.LocalDensity.current) { com.harsh.peakbud.ui.simple.theme.LocalViewEndInset.current.toPx() }
    val type = peakLabelTypography()
    val hits = remember { mutableListOf<Pair<Rect, PeakView>>() }
    val currentState by rememberUpdatedState(state)
    val pan by rememberUpdatedState(onPan)
    val select by rememberUpdatedState(onPeak)
    val zoom by rememberUpdatedState(onZoom)
    val dragged by rememberUpdatedState(onDragged)
    // Tap on the landscape (not a pin): the ridge under the finger and how far away it is, for a few seconds.
    var ridge by remember(state.scene) { mutableStateOf<com.harsh.peakbud.core.projection.RidgePick.Ridge?>(null) }
    // Held while its marker is slid along the skyline; the few seconds start again when it is let go.
    var sliding by remember { mutableStateOf(false) }
    LaunchedEffect(ridge, sliding) { if (ridge != null && !sliding) { kotlinx.coroutines.delay(RIDGE_LABEL_MS); ridge = null } }
    val ridgeAt = remember { arrayOfNulls<Offset>(1) }  // the marker's dot on screen, written while drawing
    // Screen position to (bearing, angle up), written while drawing so a tap reads the frame that is on screen.
    val unproject = remember { arrayOfNulls<(Offset) -> Pair<Double, Double>>(1) }
    val tapSlopDeg = remember { doubleArrayOf(0.0) }
    val crestsDrawn = remember { booleanArrayOf(false) }
    crestsDrawn[0] = chrome.depth != null
    // A viewport fraction preserves the framing across layout and orientation changes.
    // Re-centred when the area changes and when the view starts following the phone again ("Use my location").
    var verticalOffset by rememberSaveable(state.activePack?.key, state.isDemo, state.followingGps) { mutableFloatStateOf(0f) }
    // Following the phone's direction also follows its tilt while it is held up (TiltFollow), if the setting is on.
    // Turning that off folds the tilt shift into the drag offset, so the view stays where it was instead of jumping.
    val followTilt = state.preferences.followTilt && state.followingCompass
    val tiltGate = remember { androidx.compose.animation.core.Animatable(0f) }
    val lastTiltShift = remember { floatArrayOf(0f) }  // fraction of the height, written while drawing
    LaunchedEffect(followTilt) {
        if (followTilt) tiltGate.animateTo(1f, androidx.compose.animation.core.tween(400))
        else {
            verticalOffset = (verticalOffset + lastTiltShift[0]).coerceIn(-MAX_LOOK, MAX_LOOK)
            lastTiltShift[0] = 0f
            tiltGate.snapTo(0f)
        }
    }
    val outline = remember(state.scene, state.preferences.showUncertain, state.preferences.simpleMode, state.focusedPeakId, state.preferences.heightFilter, state.preferences.lowestPeakM, chrome) {
        PanoramaOutline.build(state.scene?.horizon.orEmpty(),
            // The Simple UI labels the peaks its height filter keeps; Classic its own choice, as before.
            if (chrome.simplePins != null) com.harsh.peakbud.ui.simple.simpleUiLabels(state.scene, state.preferences.heightFilter, state.focusedPeakId)
            else state.peaksOf(state.scene).toLabel(state.preferences.showUncertain, state.focusedPeakId, state.preferences.simpleMode), state.focusedPeakId)
    }
    // Simple UI: ridges by distance band, drawn far to near (core/projection/DepthLayers). Classic keeps one fill.
    val depthLayers = remember(outline, state.scene, chrome) {
        if (chrome.depth == null) emptyList()
        else state.scene?.let { scene -> scene.depth?.let { com.harsh.peakbud.core.projection.DepthLayers.bands(scene.horizon, it, outline.horizon) } }.orEmpty()
    }
    // Per band, the bearings where its top is not a real ridge (a slope running on past the band): no crest line there.
    val notRidges = remember(state.scene, chrome) {
        val scene = state.scene; val depth = scene?.depth
        if (chrome.depth == null || depth == null) emptyList()
        else List(depth.count) { band -> scene.horizon.indices.filter { !depth.isRidge(band, it) }.mapTo(HashSet()) { Geography.wrap360(scene.horizon[it].bearingDeg) } }
    }
    // Fit the terrain, labelled peaks and eye-level horizon together, easing as you pan.
    val target = remember(outline, state.heading, state.fov) {
        PanoramaProjector.window(outline.horizon,
            outline.peaks
                .mapNotNull { p -> p.elevationDeg?.let { p.bearingDeg to it } }, state.heading, state.fov, includeHorizon = true)
    }
    val now = rememberMinuteClock()
    val sun = remember(state.scene?.observer?.point, now) { state.scene?.observer?.point?.let { Sun.position(it, now) } }
    val windowLow by androidx.compose.animation.core.animateFloatAsState((target?.lowDeg ?: 0.0).toFloat(), androidx.compose.animation.core.tween(450), label = "low")
    val windowHigh by androidx.compose.animation.core.animateFloatAsState((target?.highDeg ?: 10.0).toFloat(), androidx.compose.animation.core.tween(450), label = "high")
    Canvas(modifier.clipToBounds()
        .semantics { contentDescription = strings(Str.mountain_panorama_drag_horizontally_to_look_around_peak_details_are_also_ava) }
        // A drag that starts on the ridge marker slides it along the line drawn there, its distance updating, instead
        // of looking around (RidgePick.along).
        .pointerInput(Unit) { awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val dot = ridgeAt[0] ?: return@awaitEachGesture
            if ((down.position - dot).getDistance() > RIDGE_GRAB.toPx()) return@awaitEachGesture
            down.consume()
            sliding = true
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                    val from = ridge ?: break
                    val scene = currentState.scene ?: break
                    val (bearing, _) = unproject[0]?.invoke(change.position) ?: continue
                    com.harsh.peakbud.core.projection.RidgePick.along(scene.horizon, scene.depth, from, bearing, followCrest = crestsDrawn[0])
                        ?.let { ridge = it }
                }
            } finally { sliding = false }
        } }
        // Drag in either direction; two fingers can pan and pinch together.
        .pointerInput(Unit) { detectTransformGestures { _, panBy, zoomBy, _ ->
            if (panBy != Offset.Zero) dragged()
            if (panBy.x != 0f && size.width > 0) pan(-panBy.x / size.width * currentState.fov)
            if (panBy.y != 0f && size.height > 0) {
                verticalOffset = (verticalOffset + panBy.y / size.height).coerceIn(-MAX_LOOK, MAX_LOOK)
            }
            if (zoomBy != 1f) zoom(zoomBy)
        } }
        .pointerInput(Unit) { detectTapGestures { point ->
            val pin = hits.lastOrNull { it.first.contains(point) }
            if (pin != null) { ridge = null; select(pin.second); return@detectTapGestures }
            val scene = currentState.scene
            val (bearing, angle) = unproject[0]?.invoke(point) ?: return@detectTapGestures
            ridge = scene?.let { com.harsh.peakbud.core.projection.RidgePick.at(it.horizon, it.depth, bearing, angle, tapSlopDeg[0]) }
        } }
    ) {
        val w = size.width
        val h = size.height
        hits.clear()
        if (w <= 0 || h <= 0) return@Canvas
        drawRect(Brush.verticalGradient(listOf(palette.skyTop, palette.skyMiddle, palette.skyBottom)))
        // Without a landscape the compass strip, angle lines and range caption mean nothing; show only the sky.
        if (state.scene == null && !state.calculating) return@Canvas
        val text = type.text
        val heading = state.heading
        // Highest point in view sits at 45% of the height (room above for pins), lowest at 75% (ground below).
        val window = PanoramaProjector.VerticalWindow(windowLow.toDouble(), windowHigh.toDouble())
        // Simple UI in landscape: little height, so give the relief more of it (labels need only two short rows above).
        val wideSimple = chrome.simplePins != null && w > h
        // [reliefBand] overrides it, e.g. for the tutorial's short illustration where the names need more room above.
        val topY = h * (reliefBand?.start ?: if (wideSimple) .36f else .45f); val bottomY = h * (reliefBand?.endInclusive ?: if (wideSimple) .76f else .75f)
        // Fit at the default field of view, then magnify both axes together. Refitting at
        // the current zoom would shrink the terrain and cancel vertical magnification.
        // "True heights" (Settings) draws angles at the same scale up as across: no stretch.
        val pxPerDeg = PanoramaProjector.homePxPerDeg(window, topY, bottomY, w, state.fov, state.preferences.trueScale)
        val centreDeg = PanoramaProjector.homeCentreDeg(window, topY, bottomY, pxPerDeg)
        // Looking up moves the drawing down at true angular scale (as panning sideways does), not the stretched height
        // scale: with heights ×8 a 12° tilt would otherwise push the whole skyline off screen. Everything drawn shifts
        // together, so the angle lines stay truthful.
        val tiltShift = if (tiltGate.value == 0f) 0f
            else (TiltFollow.lookDeg(state.pitch) * (w / state.fov) / h * tiltGate.value).toFloat().coerceIn(-.3f, .3f)
        lastTiltShift[0] = tiltShift
        val offsetPx = (verticalOffset + tiltShift).coerceIn(-MAX_LOOK, MAX_LOOK) * h
        fun project(b: Double, e: Double) = PanoramaProjector.project(b, 0.0, heading, 0.0, w, h, state.fov).let {
            com.harsh.peakbud.core.projection.ScreenPoint(it.x, ((topY + bottomY) / 2 + offsetPx - (e - centreDeg) * pxPerDeg).toFloat())
        }
        unproject[0] = { p -> (heading + (p.x - w / 2) / w * state.fov) to (centreDeg + ((topY + bottomY) / 2 + offsetPx - p.y) / pxPerDeg) }
        tapSlopDeg[0] = TrailSpace.md.toPx() / pxPerDeg
        val axisMetrics = text.metrics(type.axisPx)
        val axisHeight = axisMetrics.descent - axisMetrics.ascent
        val axisBaseline = TrailSpace.md.toPx() + TrailSpace.xs.toPx() - axisMetrics.ascent
        val compassBand = max(TrailCanvas.compassBand.toPx(), axisBaseline + axisMetrics.descent + TrailSpace.xs.toPx())
        val footerHeight = axisHeight + TrailSpace.sm.toPx() * 2
        val footerClearance = max(TrailCanvas.footerClearance.toPx(), footerHeight + TrailSpace.md.toPx())
        val compassLabels = mutableListOf<Rect>()
        val elevationLabels = mutableListOf<Pair<Float, String>>()
        // Finer angle lines when heights are stretched, so they keep marking true angles at a readable spacing.
        // Pick the smallest of 2/5/10/20° steps that keeps lines well apart on screen (about 120 dp), so the grid stays a
        // faint reference rather than a ruled page.
        val gridPxPerDeg = abs(project(heading, 1.0).y - project(heading, 0.0).y)
        val stepDeg = listOf(.5, 1.0, 2.0, 5.0, 10.0, 20.0).firstOrNull { it * gridPxPerDeg >= TrailSpace.section.toPx() * 2.5f } ?: 20.0
        var angleIndex = (-20 / stepDeg).toInt()
        while (angleIndex * stepDeg <= 40) {
            val angle = angleIndex * stepDeg; angleIndex++
            if (angle == 0.0 || !chrome.angleGrid) continue // Eye level has its own distinct reference above the terrain layer.
            val y = project(heading, angle).y
            if (y in (compassBand + (TrailSpace.md).toPx())..(h - footerClearance)) {
                drawLine(palette.grid, Offset(0f, y), Offset(w, y), 1f)
                elevationLabels += y to strings(Str.angle_degrees , if (stepDeg < 1) formatUs("%.1f", angle) else angle.toInt().toString())
            }
        }
        for (b in 0 until 360 step 15) {
            if (!chrome.compassRuler) break
            val x = project(b.toDouble(), 0.0).x
            if (x !in compassStartInset.toPx()..w) continue
            drawLine(palette.axis, Offset(x, 0f), Offset(x, (TrailSpace.md).toPx()), 1f)
            val label = when (b) { 0 -> strings(Str.n); 90 -> strings(Str.e); 180 -> strings(Str.s); 270 -> strings(Str.w); else -> strings(Str.angle_degrees , b) }
            val half = text.width(label, type.axisPx) / 2
            if (x - half < compassStartInset.toPx() + TrailCanvas.marker.toPx() || x + half > w - TrailCanvas.marker.toPx()) continue
            val bounds = Rect(x - half, axisBaseline + axisMetrics.ascent, x + half, axisBaseline + axisMetrics.descent)
            if (compassLabels.any { it.overlaps(bounds) }) continue
            compassLabels += Rect(bounds.left - TrailSpace.xs.toPx(), bounds.top, bounds.right + TrailSpace.xs.toPx(), bounds.bottom)
            text.draw(this, label, x - half, axisBaseline, type.axisPx, palette.axis)
        }
        val segments = PanoramaProjector.horizonSegments(outline.horizon, heading, state.fov)
            .map { segment -> segment.map { sample -> sample to project(sample.bearingDeg, sample.elevationDeg!!) } }
        // The sun sits behind the terrain layer, so a ridge covers it exactly as it would outside.
        sun?.takeIf { it.elevationDeg > -1 }?.let { s ->
            val p = project(s.azimuthDeg, s.elevationDeg)
            val r = TrailSpace.md.toPx()
            if (p.x in -r..w + r && p.y in compassBand..h) {
                drawCircle(TrailSun.glow, r * 2.2f, Offset(p.x, p.y))
                drawCircle(TrailSun.disc, r, Offset(p.x, p.y))
            }
        }
        val depthColors = chrome.depth
        if (depthColors == null || depthLayers.isEmpty()) for (segment in segments) {
            if (segment.size < 2) continue
            val path = Path()
            path.moveTo(segment.first().second.x, segment.first().second.y)
            segment.drop(1).forEach { (_, point) -> path.lineTo(point.x, point.y) }
            path.lineTo(segment.last().second.x, h); path.lineTo(segment.first().second.x, h); path.close()
            drawPath(path, Brush.verticalGradient(listOf(palette.ridgeTop, palette.ridgeBottom), startY = h * .3f, endY = h))
        } else {
            val depth = state.scene!!.depth!!
            val radius = state.scene!!.radiusM
            fun bandHaze(band: Int) = com.harsh.peakbud.ui.simple.theme.SimpleDepth.haze(com.harsh.peakbud.ui.simple.theme.SimpleDepth.bandDistance(depth.startsM[band], depth.endM(band, radius)))
            fun fill(ridge: List<List<Pair<HorizonSample, com.harsh.peakbud.core.projection.ScreenPoint>>>, haze: Float, crestBand: Int?) {
                val (top, bottom) = depthColors.fill(haze)
                val skip = crestBand?.let { notRidges.getOrNull(it) }
                val crest = depthColors.crestFor(haze); val stroke = 1.dp.toPx()
                for (segment in ridge) {
                    if (segment.size < 2) continue
                    val path = Path()
                    path.moveTo(segment.first().second.x, segment.first().second.y)
                    segment.drop(1).forEach { (_, point) -> path.lineTo(point.x, point.y) }
                    path.lineTo(segment.last().second.x, h); path.lineTo(segment.first().second.x, h); path.close()
                    drawPath(path, Brush.verticalGradient(listOf(top, bottom), startY = h * .3f, endY = h))
                    // Thin light crest, broken where the band's top is only its far boundary, not a ridge.
                    if (skip != null) segment.zipWithNext { (a, pa), (b, pb) ->
                        if (Geography.wrap360(a.bearingDeg) !in skip && Geography.wrap360(b.bearingDeg) !in skip)
                            drawLine(crest, Offset(pa.x, pa.y), Offset(pb.x, pb.y), stroke, cap = StrokeCap.Round)
                    }
                }
            }
            // The outermost skyline first, so the union of the bands always ends exactly at it.
            fill(segments, bandHaze(depthLayers.lastIndex), crestBand = null)
            for (band in depthLayers.indices.reversed()) fill(PanoramaProjector.horizonSegments(depthLayers[band], heading, state.fov)
                .map { segment -> segment.map { sample -> sample to project(sample.bearingDeg, sample.elevationDeg!!) } }, bandHaze(band), crestBand = band)
        }
        // Simple UI: the "your height" line at eye level; peaks above it are higher than you.
        chrome.eyeLine?.let { eye ->
            val y = project(heading, 0.0).y
            if (state.scene != null && y in compassBand..h) com.harsh.peakbud.ui.simple.theme.SimplePins.drawEyeLine(this, text, Offset(0f, y), Offset(w, y),
                com.harsh.peakbud.ui.simple.eyeLineLabel(state, strings), eye, type.axisPx, inset = safeLeft)
        }
        if (state.scene != null && chrome.levelHorizon) {
            val horizonY = project(heading, 0.0).y
            if (horizonY in compassBand..(h - footerClearance)) drawLevelHorizon(
                com.harsh.peakbud.core.projection.ScreenLine(com.harsh.peakbud.core.projection.ScreenPoint(0f, horizonY),
                    com.harsh.peakbud.core.projection.ScreenPoint(w, horizonY)), palette.axis, palette.labelSurface,
                strings(Str.level_horizon), type.axisPx, text, startInset = safeLeft)
        }
        if (w <= TrailCanvas.labelPadding.toPx() * 2) return@Canvas
        if (chrome.compassRuler) drawLine(palette.axis, Offset(w / 2, (TrailSpace.xxl).toPx()), Offset(w / 2, (TrailCanvas.compassBand + TrailSpace.sm).toPx()), (TrailSpace.xxs).toPx())
        val occupied = mutableListOf<Rect>()
        val candidates = outline.peaks
            .mapNotNull { peak -> peak.elevationDeg?.let { e -> project(peak.bearingDeg, e).let { p ->
            pinCandidate(peak, p.x, p.y, if (outline.focusedOffSkyline && peak.peak.id == state.focusedPeakId && peak.visibility == Visibility.UNCERTAIN)
                strings(Str.peak_off_skyline, peak.peak.name) else pinName(peak, strings), state, strings)
        } } }.filter { it.x in max(TrailCanvas.labelMargin.toPx(), safeLeft)..(w - max(TrailCanvas.labelMargin.toPx(), safeRight)) && it.y in compassBand..(h - footerClearance) }
        // Same still pins as the camera: dot on the summit, vertical stick, tilted name/height pill.
        val style = PinStyle(stick = palette.leader, dot = palette.marker, nameSurface = palette.labelSurface, nameText = palette.labelText,
            heightSurface = TrailCameraColors.skylinePinHeight, heightText = Color.White)
        val textSize = type.detailPx * 1.05f; val pinTop = compassBand + TrailSpace.xs.toPx()
        chrome.simplePins?.let { colors ->
            // Simple UI: upright name cards instead of tilted name/height pills.
            val named = com.harsh.peakbud.ui.simple.withHeightDifference(candidates, state, strings)
            com.harsh.peakbud.ui.simple.theme.SimplePins.draw(this, text, named, type.titlePx, pinTop, colors, stickColor = palette.leader,
                scale = { if (chrome.depth != null) com.harsh.peakbud.ui.simple.theme.SimpleDepth.pinTextScale(it.distanceM) else 1f }, start = safeLeft, endInset = safeRight,
                focused = { it.peak.id == state.focusedPeakId }, faded = { needsClearAir(it, state) })
                .forEach { (hit, peak) -> occupied += hit; hits += hit to peak }
        }
        if (chrome.simplePins == null) for (pin in PeakPins.place(this, text, candidates, textSize, pinTop)) {
            val hit = PeakPins.draw(this, text, pin.x, pin.y, pin.name, pin.height, pinStyleFor(pin.item, style, pin.item.peak.id == state.focusedPeakId)
                .let { if (needsClearAir(pin.item, state)) it.copy(nameText = it.nameText.copy(alpha = it.nameText.alpha * .6f)) else it },
                textSize, pinTop, pin.heightEstimated)
            occupied += hit
            hits += hit to pin.item
        }
        ridgeAt[0] = ridge?.let { r -> project(r.bearingDeg, r.elevationDeg).let { p -> Offset(p.x, p.y) } }
        ridge?.let { r -> drawRidgeDistance(project(r.bearingDeg, r.elevationDeg), strings(Str.ridge_distance, distance(r.distanceM, state, strings)),
            text, type.axisPx, palette.labelSurface, palette.labelText, palette.leader, w, occupied) }
        // Simple UI: faint compass letters along the top at their true bearings, skipped where a label or the rail is.
        val quiet = chrome.eyeLine
        if (chrome.compassLetters && quiet != null && state.scene != null) {
            val letters = listOf(Str.n, Str.ne, Str.e, Str.se, Str.s, Str.sw, Str.w, Str.nw)
            val px = type.axisPx * .9f
            val m = text.metrics(px)
            val baseline = TrailSpace.md.toPx() - m.ascent
            val pad = TrailSpace.xs.toPx()
            com.harsh.peakbud.ui.simple.theme.SimplePins.COMPASS_BEARINGS.forEachIndexed { i, bearing ->
                val label = strings(letters[i])
                val tw = text.width(label, px)
                val x = project(bearing, 0.0).x - tw / 2
                val box = Rect(x - pad, baseline + m.ascent - pad, x + tw + pad, baseline + m.descent + pad)
                if (box.left < safeLeft || box.right > w - safeRight || occupied.any { it.overlaps(box) }) return@forEachIndexed
                com.harsh.peakbud.ui.simple.theme.SimplePins.drawQuietText(this, text, label, x, baseline, px, quiet)
            }
        }
        // Labels sit against the sky only: skip any covered by a card or by the terrain at the left edge.
        val edgeX = safeLeft + TrailSpace.md.toPx()
        val skylineAtEdge = segments.firstOrNull { it.first().second.x <= edgeX && it.last().second.x >= edgeX }
            ?.minByOrNull { abs(it.second.x - edgeX) }?.second?.y ?: h
        for ((y, label) in elevationLabels) {
            val baseline = y - TrailSpace.xs.toPx()
            val box = Rect(safeLeft + TrailSpace.xs.toPx(), baseline + axisMetrics.ascent, edgeX + text.width(label, type.axisPx), baseline + axisMetrics.descent)
            if (y > skylineAtEdge - (TrailSpace.xxs).toPx()) continue
            if (occupied.none { it.overlaps(box) }) text.draw(this, label, edgeX, y - (TrailCanvas.marker).toPx(), type.axisPx, palette.axis)
        }
        if (!chrome.caption) return@Canvas
        val range = if (state.isDemo) strings(Str.demo_landscape) else strings(Str.peaks_up_to, wholeDistance(viewRange(state) ?: 0.0, state, strings))
        val bottom = if (dragHint) strings(Str.caption_drag_to_look_around, range) else range
        val footer = text.ellipsize(bottom, type.axisPx, w - TrailCanvas.labelPadding.toPx() * 2)
        val footerTop = h - footerHeight - TrailSpace.xs.toPx()
        drawRoundRect(palette.labelSurface, Offset(TrailSpace.sm.toPx(), footerTop),
            androidx.compose.ui.geometry.Size(w - TrailSpace.lg.toPx(), footerHeight), androidx.compose.ui.geometry.CornerRadius(TrailRadius.small.toPx()))
        text.draw(this, footer, TrailSpace.lg.toPx(), footerTop + TrailSpace.sm.toPx() - axisMetrics.ascent, type.axisPx, palette.labelText)
    }
}

/**
 * Whether haze hides [peak] on an ordinary day, so it is seen only when the air is clear ([Atmosphere.needsClearAir]):
 * its label is drawn fainter. Uses the summit height the sight line was traced to.
 */
fun needsClearAir(peak: PeakView, state: PanoramaState): Boolean {
    val observer = state.scene?.observer ?: return false
    val summit = peak.geometryHeightM ?: peak.peak.publishedHeightM ?: return false
    return com.harsh.peakbud.core.geo.Atmosphere.needsClearAir(observer.heightM, summit, peak.distanceM)
}

/** Pin name, with "· hidden" for a focused peak behind a ridge. A maybe-visible peak is marked by [pinStyleFor]. */
fun pinName(peak: PeakView, strings: TrailStrings): String = when (peak.visibility) {
    Visibility.OCCLUDED, Visibility.UNKNOWN -> strings(Str.peak_hidden, peak.peak.name)
    else -> peak.peak.name
}

/** A maybe-visible peak gets an amber dot and height with a dashed stick; the focused peak gets a ring. */
fun pinStyleFor(peak: PeakView, base: PinStyle, focused: Boolean): PinStyle =
    (if (peak.visibility == Visibility.UNCERTAIN) base.copy(dot = TrailCameraColors.uncertain,
        heightSurface = if (base.heightSurface == TrailCameraColors.skylinePinHeight) TrailCameraColors.skylineUncertain else TrailCameraColors.uncertain,
        heightText = TrailCameraColors.onUncertain, dashedStick = true) else base)
        .let { if (focused) it.copy(ring = TrailCameraColors.focusRing) else it }

/** Published height, else the terrain map's height there (drawn outlined, as an estimate). */
fun pinCandidate(peak: PeakView, x: Float, y: Float, name: String, state: PanoramaState, strings: TrailStrings): PinCandidate<PeakView> {
    val published = peak.peak.publishedHeightM
    return PinCandidate(peak, x, y, name, (published ?: peak.geometryHeightM)?.let { height(it, state, strings) },
        heightEstimated = published == null && peak.geometryHeightM != null)
}

/** Wall-clock time, refreshed every minute while shown. */
@Composable
internal fun rememberMinuteClock(): Long {
    var now by remember { mutableLongStateOf(currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000 - currentTimeMillis() % 60_000); now = currentTimeMillis() } }
    return now
}

/** How far from the ridge marker's dot a drag still picks it up to slide it. */
private val RIDGE_GRAB = 32.dp

/** How long a tapped ridge's distance stays on screen. */
private const val RIDGE_LABEL_MS = 4_000L

/** A dot on the tapped crest with a small "18 km away" card just above it, kept inside the view. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRidgeDistance(point: com.harsh.peakbud.core.projection.ScreenPoint, label: String,
    text: com.harsh.peakbud.ui.theme.CanvasText, px: Float, surface: Color, onSurface: Color, ring: Color, w: Float, occupied: List<Rect>) {
    if (point.x !in 0f..w) return
    val m = text.metrics(px)
    val padX = TrailSpace.sm.toPx(); val padY = TrailSpace.xs.toPx()
    val boxW = text.width(label, px) + padX * 2; val boxH = m.descent - m.ascent + padY * 2
    val left = (point.x - boxW / 2).coerceIn(TrailSpace.xs.toPx(), w - boxW - TrailSpace.xs.toPx())
    val r = TrailSpace.xs.toPx() * 1.6f
    // Above the crest, or below it where that would cover a peak's label.
    val above = point.y - TrailSpace.md.toPx() - boxH
    val clear = occupied.none { it.overlaps(Rect(left, above, left + boxW, above + boxH)) }
    val top = if (clear) above else point.y + TrailSpace.md.toPx()
    drawCircle(surface, r, Offset(point.x, point.y))
    drawCircle(ring, r, Offset(point.x, point.y), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
    if (clear) drawLine(ring, Offset(point.x, point.y - r), Offset(point.x, top + boxH), 1.dp.toPx())
    else drawLine(ring, Offset(point.x, point.y + r), Offset(point.x, top), 1.dp.toPx())
    drawRoundRect(surface, Offset(left, top), androidx.compose.ui.geometry.Size(boxW, boxH), androidx.compose.ui.geometry.CornerRadius(boxH / 2))
    text.draw(this, label, left + padX, top + padY - m.ascent, px, onSurface)
}

/** How far the view can be dragged up or down, as a fraction of its height: far enough to look, never so far that the skyline leaves the screen. */
private const val MAX_LOOK = .3f
