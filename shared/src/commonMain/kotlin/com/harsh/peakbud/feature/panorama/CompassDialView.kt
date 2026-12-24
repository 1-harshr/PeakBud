package com.harsh.peakbud.feature.panorama

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.model.Visibility
import com.harsh.peakbud.core.projection.CompassDial
import com.harsh.peakbud.core.projection.toLabel
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.LocalTrailSceneColors
import com.harsh.peakbud.ui.theme.TrailCameraColors
import com.harsh.peakbud.ui.theme.peakLabelTypography
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** At most this many names on the dial. */
private const val MAX_DIAL_NAMES = 12
/** At most this many more peaks as small unnamed dots, the tallest of the rest. */
private const val MAX_DIAL_EXTRA_DOTS = 8
/** At most this many peaks a closer ridge hides, drawn hollow and named only where the peaks in view leave room. */
private const val MAX_DIAL_HIDDEN = 8

/**
 * Home's circle view: the main peaks around you at once, by direction and distance, the way you face at the top. Named
 * peaks are dots with a name (most important first, never overlapping, with a thin leader when the name sits a little
 * away), "maybe" peaks amber, and a few more of the tallest as small unnamed dots. The shaded wedge is what the skyline
 * view shows. Unlike the skyline, the dial also shows the tallest peaks a closer ridge hides, as hollow dots with
 * fainter names. Drag around the centre to turn it; tap a peak for its card.
 *
 * The dial fills the width and the height above [bottomReserve] (below [topReserve]). [avoid] (in this view's pixels)
 * are controls floating over it: no name and no unnamed dot is put under them. The whole dial (rim, ticks and letters)
 * keeps clear of [keepClear], shrinking or moving up or aside only as much as it must.
 */
@Composable
fun CompassDialView(state: PanoramaState, modifier: Modifier, onPan: (Double) -> Unit, onPeak: (PeakView) -> Unit, bottomReserve: Dp = 0.dp,
                    topReserve: Dp = 0.dp, avoid: List<Rect> = emptyList(), keepClear: List<Rect> = emptyList()) {
    val strings = rememberTrailStrings()
    val palette = LocalTrailSceneColors.current
    val accent = MaterialTheme.colorScheme.primary
    val type = peakLabelTypography()
    val density = LocalDensity.current
    val reservePx = with(density) { bottomReserve.toPx() }
    val topPx = with(density) { topReserve.toPx() }
    val hits = remember { mutableListOf<Pair<Rect, PeakView>>() }
    val fitted = remember { arrayOfNulls<Pair<Any, Triple<Float, Float, Float>>>(1) }
    val centre = remember { floatArrayOf(0f, 0f) }
    val pan by rememberUpdatedState(onPan)
    val select by rememberUpdatedState(onPeak)
    val scene = state.scene
    // The candidates, most important first (the focused peak leads, even when hidden): the names and the extra dots.
    // Hidden peaks only as far as the header says peaks are named, or as the farthest peak in view.
    val namedM = viewRange(state) ?: 0.0
    val candidates = remember(scene, namedM, state.preferences.showUncertain, state.preferences.simpleMode, state.focusedPeakId) {
        val all = scene?.peaks.orEmpty()
        val inView = CompassDial.aroundYou(all.toLabel(state.preferences.showUncertain, state.focusedPeakId, state.preferences.simpleMode),
            state.focusedPeakId).take(MAX_DIAL_NAMES + MAX_DIAL_EXTRA_DOTS)
        inView + CompassDial.hiddenAround(all, state.focusedPeakId, MAX_DIAL_HIDDEN, maxOf(namedM, inView.maxOfOrNull { it.distanceM } ?: 0.0))
    }
    val reach = remember(scene, candidates) { scene?.let { CompassDial.reach(candidates.map { it.distanceM }, it.radiusM) } ?: 0.0 }
    val cardinals = listOf(strings(Str.n), strings(Str.e), strings(Str.s), strings(Str.w))
    Canvas(modifier.clipToBounds()
        .semantics { contentDescription = strings(Str.dial_description) }
        // Drag around the centre turns the dial: the angle swept, not the distance moved.
        .pointerInput(Unit) { detectDragGestures { change, _ ->
            val (cx, cy) = centre[0] to centre[1]
            val before = atan2(change.previousPosition.x - cx, -(change.previousPosition.y - cy))
            val after = atan2(change.position.x - cx, -(change.position.y - cy))
            var swept = (after - before) * 180 / kotlin.math.PI
            if (swept > 180) swept -= 360 else if (swept < -180) swept += 360
            if (hypot(change.position.x - cx, change.position.y - cy) > 24) pan(-swept)
        } }
        .pointerInput(Unit) { detectTapGestures { point ->
            hits.firstOrNull { it.first.contains(point) }?.let { select(it.second); return@detectTapGestures }
            // Otherwise the nearest dot within a finger's width.
            hits.minByOrNull { hypot(it.first.center.x - point.x, it.first.center.y - point.y) }
                ?.takeIf { hypot(it.first.center.x - point.x, it.first.center.y - point.y) < 28.dp.toPx() }?.let { select(it.second) }
        } }
    ) {
        hits.clear()
        drawRect(Brush.verticalGradient(listOf(palette.skyTop, palette.skyMiddle, palette.skyBottom)))
        if (scene == null || reach <= 0.0) return@Canvas
        val text = type.text
        val small = type.axisPx
        val bottom = size.height - reservePx
        val edge = 26.dp.toPx()  // room outside the rim for the N, E, S, W letters
        val key = listOf(size, topPx, bottom, keepClear)
        val (cx, cy, radius) = fitted[0]?.takeIf { it.first == key }?.second
            ?: fitDial(size.width, topPx, bottom, edge, 40.dp.toPx(), 2.dp.toPx(), keepClear).also { fitted[0] = key to it }
        val c = Offset(cx, cy)
        centre[0] = c.x; centre[1] = c.y
        val heading = state.heading
        fun at(bearing: Double, fraction: Double): Offset = CompassDial.offset(bearing, heading, fraction).let { (x, y) -> Offset(c.x + (x * radius).toFloat(), c.y + (y * radius).toFloat()) }

        // The disc and what the skyline view shows (the wedge straight ahead).
        drawCircle(palette.skyBottom, radius, c)
        val fov = state.fov.toFloat().coerceIn(10f, 180f)
        drawArc(Brush.radialGradient(listOf(accent.copy(alpha = .22f), accent.copy(alpha = .06f)), c, radius), -90f - fov / 2, fov, useCenter = true,
            topLeft = Offset(c.x - radius, c.y - radius), size = Size(radius * 2, radius * 2))
        drawCircle(palette.axis.copy(alpha = .55f), radius, c, style = Stroke(1.5.dp.toPx()))

        // The peaks shown: the focused one always; the rest only where no control covers them.
        val named = 4.5.dp.toPx(); val plain = 3.dp.toPx(); val halo = 1.5.dp.toPx(); val you = 8.dp.toPx()
        val shown = candidates.mapIndexedNotNull { i, peak ->
            val p = at(peak.bearingDeg, CompassDial.radiusFraction(peak.distanceM, reach))
            val covered = avoid.any { it.inflate(named).contains(p) }
            if (covered && !(i == 0 && peak.peak.id == state.focusedPeakId)) null else peak to p
        }
        // Nudge dots that would touch apart (and off "you"), a few px at most, so two close peaks stay two dots.
        val spots = shown.map { it.second }.toTypedArray()
        val apart = named * 2 + halo * 2 + 2.dp.toPx()
        repeat(6) {
            for (i in spots.indices) {
                val fromYou = spots[i] - c
                val d0 = fromYou.getDistance()
                if (d0 < you + named + halo + 2.dp.toPx()) {
                    val dir = if (d0 < .01f) Offset(0f, 1f) else fromYou / d0
                    spots[i] = c + dir * (you + named + halo + 2.dp.toPx())
                }
                for (j in i + 1 until spots.size) {
                    val v = spots[j] - spots[i]
                    val d = v.getDistance()
                    if (d >= apart) continue
                    val dir = if (d < .01f) Offset(1f, 0f) else v / d
                    val push = dir * ((apart - d) / 2)
                    spots[i] -= push; spots[j] += push
                }
            }
        }
        // Distance rings, labelled along the upper right (names keep clear of these labels).
        val ringLabels = mutableListOf<Rect>()
        val smallMetrics = text.metrics(small)
        for (ring in CompassDial.rings(reach)) {
            val r = (CompassDial.radiusFraction(ring, reach) * radius).toFloat()
            drawCircle(palette.grid, r, c, style = Stroke(1.dp.toPx()))
            val label = roundedDistance(ring, state, strings)
            val x = c.x + r * .7071f + 3.dp.toPx(); val baseline = c.y - r * .7071f - 3.dp.toPx()
            val box = Rect(x, baseline + smallMetrics.ascent, x + text.width(label, small), baseline + smallMetrics.descent)
            // Left out where a peak sits on it: the ring itself still shows the distance band.
            if (spots.any { box.inflate(named + halo).contains(it) }) continue
            text.draw(this, label, x, baseline, small, palette.axis)
            ringLabels += box
        }
        // Ticks every 15 degrees, longer at the cardinals, and the letters outside the rim (north in the accent colour).
        for (step in 0 until 24) {
            val bearing = step * 15.0
            val major = step % 6 == 0
            val outer = at(bearing, 1.0)
            val inner = at(bearing, 1.0 - (if (major) 10.dp else 5.dp).toPx() / radius)
            drawLine(palette.axis.copy(alpha = if (major) .8f else .45f), inner, outer, (if (major) 2.dp else 1.dp).toPx())
            if (major) {
                val letter = cardinals[step / 6]
                val p = at(bearing, 1.0 + 14.dp.toPx() / radius)
                val m = text.metrics(type.titlePx)
                text.draw(this, letter, p.x - text.width(letter, type.titlePx) / 2, p.y - (m.ascent + m.descent) / 2, type.titlePx,
                    if (step == 0) accent else palette.axis)
            }
        }

        // Names, most important first, next to their dot if they fit there, else a little away with a leader, else none.
        val dots = spots.map { Rect(it.x - named - halo, it.y - named - halo, it.x + named + halo, it.y + named + halo) }
        val pills = mutableListOf<Rect>()
        val blocked = mutableListOf<Rect>().apply {
            addAll(ringLabels)
            val clear = 28.dp.toPx()  // nothing near "you"
            add(Rect(c.x - clear, c.y - clear, c.x + clear, c.y + clear))
            addAll(avoid)
        }
        val pad = 6.dp.toPx(); val gap = 5.dp.toPx()
        val nameSize = type.titlePx * .92f; val heightSize = type.detailPx
        val nameMetrics = text.metrics(nameSize)
        val pillHeight = nameMetrics.descent - nameMetrics.ascent + pad
        val levels = listOf(0f, 12.dp.toPx(), 24.dp.toPx(), 38.dp.toPx())
        val labels = arrayOfNulls<Pair<Rect, String?>>(shown.size)
        val leaders = arrayOfNulls<Pair<Offset, Offset>>(shown.size)
        var namedInView = 0
        for ((i, entry) in shown.withIndex()) {
            val (peak, _) = entry
            val focused = peak.peak.id == state.focusedPeakId
            // Hidden peaks come last and have their own room (their number is already capped).
            val hidden = peak.visibility == Visibility.OCCLUDED
            if (!hidden && namedInView >= MAX_DIAL_NAMES && !focused) continue
            val p = spots[i]
            val name = peak.peak.name
            val heightText = (peak.peak.publishedHeightM ?: peak.geometryHeightM)?.let { height(it, state, strings) }
            val nameWidth = text.width(name, nameSize)
            val heightWidth = heightText?.let { text.width(it, heightSize) + gap } ?: 0f
            val pillWidth = nameWidth + heightWidth + pad * 2
            val out = if (p.x >= c.x) 1 else -1
            val directions = listOf(out to 0, -out to 0, 0 to -1, 0 to 1, out to -1, out to 1, -out to -1, -out to 1)
            val r = named + halo
            var spot: Rect? = null
            search@ for ((level, d) in levels.withIndex()) for ((dx, dy) in directions) {
                val left = when (dx) { 1 -> p.x + r + gap + d; -1 -> p.x - r - gap - d - pillWidth; else -> p.x - pillWidth / 2 }
                val top = when (dy) {
                    -1 -> p.y - r - gap * (if (dx == 0) 1f else .2f) - d * .7f - pillHeight
                    1 -> p.y + r + gap * (if (dx == 0) 1f else .2f) + d * .7f
                    else -> p.y - pillHeight / 2
                }
                val rect = Rect(Offset(left, top), Size(pillWidth, pillHeight))
                if (rect.left < 0 || rect.right > size.width || rect.top < topPx || rect.bottom > bottom) continue
                if (dots.any { it.overlaps(rect) } || pills.any { it.overlaps(rect.inflate(1.dp.toPx())) } || blocked.any { it.overlaps(rect) }) continue
                // Nor over an earlier name's leader.
                if (leaders.any { it != null && crosses(it.first, it.second, rect.inflate(2.dp.toPx())) }) continue
                val own = distance(rect, p)
                if (level == 0) {
                    // Right beside its dot only if no other dot is about as close; otherwise a leader says which.
                    if (spots.withIndex().any { (j, q) -> j != i && distance(rect, q) < own + 10.dp.toPx() }) continue
                } else {
                    val end = nearest(rect, p)
                    // The leader must not cross another name or run over another dot.
                    if (pills.any { crosses(p, end, it) } || dots.withIndex().any { (j, it) -> j != i && crosses(p, end, it) }) continue
                }
                spot = rect
                if (level > 0) leaders[i] = p to nearest(rect, p)
                break@search
            }
            spot ?: continue
            pills += spot
            if (!hidden) namedInView++
            labels[i] = spot to heightText
        }

        // Leaders under everything, then the dots, then the names.
        val leaderColor = palette.axis.copy(alpha = .5f)
        leaders.forEach { it?.let { (from, to) -> drawLine(leaderColor, from, to, 1.dp.toPx()) } }
        for ((i, entry) in shown.withIndex()) {
            val peak = entry.first
            val p = spots[i]
            val focused = peak.peak.id == state.focusedPeakId
            val hasName = labels[i] != null
            val fill = if (peak.visibility == Visibility.UNCERTAIN) TrailCameraColors.uncertain else palette.labelText
            val dotRadius = if (hasName || focused) named else plain
            drawCircle(palette.labelSurface, dotRadius + halo, p)
            if (peak.visibility == Visibility.OCCLUDED) drawCircle(palette.labelDetail, dotRadius - halo / 2, p, style = Stroke(halo))
            else drawCircle(if (hasName || focused) fill else fill.copy(alpha = .7f), dotRadius, p)
            if (focused) drawCircle(TrailCameraColors.focusRing, dotRadius + 5.dp.toPx(), p, style = Stroke(2.dp.toPx()))
            hits += Rect(p.x - 12.dp.toPx(), p.y - 12.dp.toPx(), p.x + 12.dp.toPx(), p.y + 12.dp.toPx()) to peak
        }
        for ((i, entry) in shown.withIndex()) {
            val (spot, heightText) = labels[i] ?: continue
            val peak = entry.first
            val name = peak.peak.name
            hits.add(0, spot to peak)
            val hidden = peak.visibility == Visibility.OCCLUDED
            drawRoundRect(palette.labelSurface.copy(alpha = if (hidden) .7f else .94f), spot.topLeft, spot.size, CornerRadius(pillHeight / 2))
            val baseline = spot.top + pad / 2 - nameMetrics.ascent
            text.draw(this, name, spot.left + pad, baseline, nameSize, if (hidden) palette.labelDetail else palette.labelText)
            heightText?.let { text.draw(this, it, spot.left + pad + text.width(name, nameSize) + gap, baseline, heightSize, palette.labelDetail) }
        }

        // You, at the centre.
        drawCircle(palette.labelSurface, you, c)
        drawCircle(accent, 5.5.dp.toPx(), c)
    }
}

/**
 * The biggest dial (centre x, centre y, radius) that fits across [width] between [top] and [bottom] with [edge] to
 * spare all round, and whose outer edge stays clear of every rect in [keepClear]: centred if it can be, else moved as
 * little as needed, else a little smaller.
 */
private fun fitDial(width: Float, top: Float, bottom: Float, edge: Float, minRadius: Float, step: Float, keepClear: List<Rect>): Triple<Float, Float, Float> {
    val largest = (min(width, bottom - top) / 2 - edge).coerceAtLeast(minRadius)
    val midX = width / 2; val midY = (top + bottom) / 2
    var r = largest
    while (r > minRadius) {
        val reach = r + edge
        // Centre positions nearest the middle first.
        val xs = generateSequence(0f) { it + step }.takeWhile { it <= width / 2 }.flatMap { sequenceOf(midX - it, midX + it) }
            .filter { it - reach >= 0 && it + reach <= width }.take(200).toList()
        val ys = generateSequence(0f) { it + step }.takeWhile { it <= (bottom - top) / 2 }.flatMap { sequenceOf(midY - it, midY + it) }
            .filter { it - reach >= top && it + reach <= bottom }.toList()
        val best = ys.asSequence().flatMap { y -> xs.asSequence().map { x -> x to y } }
            .filter { (x, y) -> keepClear.none { distance(it, Offset(x, y)) < reach } }
            .minByOrNull { (x, y) -> hypot(x - midX, y - midY) }
        if (best != null) return Triple(best.first, best.second, r)
        r -= step
    }
    return Triple(midX, midY, minRadius)
}

/** The point of [rect] nearest to [p]. */
private fun nearest(rect: Rect, p: Offset) = Offset(p.x.coerceIn(rect.left, rect.right), p.y.coerceIn(rect.top, rect.bottom))

/** How far [p] is from [rect] (0 inside it). */
private fun distance(rect: Rect, p: Offset) = (nearest(rect, p) - p).getDistance()

/** Whether the segment from [a] to [b] passes through [rect] (sampled; fine at these sizes). */
private fun crosses(a: Offset, b: Offset, rect: Rect): Boolean =
    (1..9).any { k -> rect.contains(a + (b - a) * (k / 10f)) }
