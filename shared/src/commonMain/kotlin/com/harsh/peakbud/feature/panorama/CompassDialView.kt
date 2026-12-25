package com.harsh.peakbud.feature.panorama

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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

/** At most this many names of peaks in view on the dial, and as many of peaks a closer ridge hides. */
private const val MAX_DIAL_NAMES = 12
private const val MAX_DIAL_HIDDEN_NAMES = 8
/** How many rings, ever farther from its dot, are tried for a name that has no room beside it. */
private const val FAR_STEPS = 11
/** Holding a finger still this long starts reading names under it; moving sooner turns the dial. */
private const val HOLD_MS = 220L

/**
 * Home's circle view: every peak around you at once, by direction and distance, the way you face at the top. Unlike the
 * skyline it also shows the peaks a closer ridge hides, as hollow dots. The most important ones have their name beside
 * them (never overlapping, with a thin leader when it sits a little away), "maybe" peaks are amber, the rest are small
 * dots without a name. The shaded wedge is what the skyline view shows.
 *
 * Drag around the centre to turn it. Hold a finger and slide it over the dots, or move a mouse over them, to read their
 * names one by one; tapping an unnamed dot names it too. Tap a name, or a dot that has one, for the peak's card.
 *
 * The dial fills the width and the height above [bottomReserve] (below [topReserve]). [avoid] (in this view's pixels)
 * are controls floating over it: no name and no dot is put under them. The whole dial (rim, ticks and letters)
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
    val haptics = LocalHapticFeedback.current
    /** The names and the dots as last drawn, for finding what a finger is on. */
    val names = remember { mutableListOf<Pair<Rect, PeakView>>() }
    val dotsAt = remember { mutableListOf<Pair<Offset, PeakView>>() }
    /** The peak whose name was asked for, and whether a finger is on it now (its name then keeps clear of the finger). */
    var pointedId by remember { mutableStateOf<String?>(null) }
    var pressing by remember { mutableStateOf(false) }
    val fitted = remember { arrayOfNulls<Pair<Any, Triple<Float, Float, Float>>>(1) }
    val centre = remember { floatArrayOf(0f, 0f) }
    val pan by rememberUpdatedState(onPan)
    val select by rememberUpdatedState(onPeak)
    val scene = state.scene
    // Most important first (the focused peak leads, even when hidden), then every peak a ridge hides.
    val namedM = viewRange(state) ?: 0.0
    val candidates = remember(scene, namedM, state.preferences.lowestPeakM, state.preferences.showUncertain, state.preferences.simpleMode, state.focusedPeakId) {
        val all = state.peaksOf(scene)
        val inView = CompassDial.aroundYou(all.toLabel(state.preferences.showUncertain, state.focusedPeakId, state.preferences.simpleMode),
            state.focusedPeakId)
        val hidden = CompassDial.hiddenAround(all, state.focusedPeakId).let { val named = CompassDial.toName(it, MAX_DIAL_HIDDEN_NAMES); named + (it - named.toSet()) }
        // A hidden giant hundreds of kilometres off sits at the rim: reaching for it would squeeze the rest into the centre.
        val farthest = maxOf(namedM, inView.maxOfOrNull { it.distanceM } ?: 0.0, CompassDial.NEARBY_M)
        DialPeaks(inView + hidden, inView.size, CompassDial.reach((inView + hidden).map { it.distanceM }, farthest))
    }
    val reach = if (scene == null) 0.0 else candidates.reachM
    val laidOut = remember(candidates) { arrayOfNulls<Pair<Float, Array<Offset>>>(1) }
    val cardinals = listOf(strings(Str.n), strings(Str.e), strings(Str.s), strings(Str.w))
    Canvas(modifier.clipToBounds()
        .semantics { contentDescription = strings(Str.dial_description) }
        .pointerInput(Unit) {
            fun dotNear(point: Offset): PeakView? = dotsAt.minByOrNull { (it.first - point).getDistanceSquared() }
                ?.takeIf { (it.first - point).getDistance() < 28.dp.toPx() }?.second
            fun point(at: Offset) {
                val id = dotNear(at)?.peak?.id ?: return  // between dots the last name stays
                if (id != pointedId) { pointedId = id; haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                val slop = viewConfiguration.touchSlop
                var moved: PointerInputChange? = null
                val quick = withTimeoutOrNull(HOLD_MS) {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        if (change == null || change.isConsumed || !change.pressed) return@withTimeoutOrNull change
                        if ((change.position - down.position).getDistance() > slop) { moved = change; return@withTimeoutOrNull change }
                    }
                    @Suppress("UNREACHABLE_CODE") null
                }
                val first = moved
                if (first != null) {
                    // Drag around the centre turns the dial: the angle swept, not the distance moved.
                    first.consume()
                    drag(down.id) { change ->
                        val (cx, cy) = centre[0] to centre[1]
                        val before = atan2(change.previousPosition.x - cx, -(change.previousPosition.y - cy))
                        val after = atan2(change.position.x - cx, -(change.position.y - cy))
                        var swept = (after - before) * 180 / kotlin.math.PI
                        if (swept > 180) swept -= 360 else if (swept < -180) swept += 360
                        if (hypot(change.position.x - cx, change.position.y - cy) > 24) pan(-swept)
                        change.consume()
                    }
                } else if (quick != null) {
                    if (quick.isConsumed || quick.pressed) return@awaitEachGesture
                    quick.consume()
                    val named = names.firstOrNull { it.first.contains(down.position) }?.second
                    val dot = dotNear(down.position)
                    when {
                        named != null -> select(named)
                        dot == null -> pointedId = null
                        names.any { it.second.peak.id == dot.peak.id } -> select(dot)
                        else -> point(down.position)
                    }
                } else {
                    pressing = true
                    try {
                        point(down.position)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            point(change.position)
                        }
                    } finally { pressing = false }
                }
            }
        }
        .pointerInput(Unit) {
            // A mouse or trackpad names the dot under the pointer without pressing.
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: continue
                    if (change.type != PointerType.Mouse || change.pressed) continue
                    when (event.type) {
                        PointerEventType.Enter, PointerEventType.Move -> pointedId = names.firstOrNull { it.first.contains(change.position) }?.second?.peak?.id
                            ?: dotsAt.minByOrNull { (it.first - change.position).getDistanceSquared() }?.takeIf { (it.first - change.position).getDistance() < 16.dp.toPx() }?.second?.peak?.id
                        PointerEventType.Exit -> pointedId = null
                        else -> {}
                    }
                }
            }
        }
    ) {
        names.clear(); dotsAt.clear()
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

        // Every peak, apart from those a control covers now (turning the dial brings them out); the focused one always.
        val named = 4.5.dp.toPx(); val plain = 3.dp.toPx(); val halo = 1.5.dp.toPx(); val you = 8.dp.toPx()
        // Worked out once, facing north, and only turned after that: with every peak shown it is too much for each frame.
        val north = laidOut[0]?.takeIf { it.first == radius }?.second ?: candidates.layOut(radius, named + halo, plain + halo, 1.dp.toPx(), you).also { laidOut[0] = radius to it }
        val turn = heading * kotlin.math.PI / 180
        val sin = kotlin.math.sin(turn).toFloat(); val cos = kotlin.math.cos(turn).toFloat()
        val drawn = candidates.peaks.indices.mapNotNull { i ->
            val p = Offset(c.x + north[i].x * cos + north[i].y * sin, c.y - north[i].x * sin + north[i].y * cos)
            if (avoid.any { it.inflate(plain).contains(p) } && !(i == 0 && candidates.peaks[i].peak.id == state.focusedPeakId)) null
            else Triple(candidates.peaks[i], p, candidates.mayBeNamed(i))
        }
        val shown = drawn.map { it.first to it.third }
        val spots = drawn.map { it.second }
        dotsAt += drawn.map { it.second to it.first }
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
        val letters = mutableListOf<Rect>()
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
                letters += Rect(p, 9.dp.toPx())
                text.draw(this, letter, p.x - text.width(letter, type.titlePx) / 2, p.y - (m.ascent + m.descent) / 2, type.titlePx,
                    if (step == 0) accent else palette.axis)
            }
        }

        // Names, most important first, next to their dot if they fit there, else a little away with a leader, else none.
        // Plain arrays, as each name tries many places against every dot in every frame.
        val dotX = FloatArray(spots.size) { spots[it].x }
        val dotY = FloatArray(spots.size) { spots[it].y }
        val dotR = FloatArray(spots.size) { (if (shown[it].second) named else plain) + halo }
        fun overDot(rect: Rect): Boolean {
            for (k in dotX.indices) if (dotX[k] + dotR[k] > rect.left && dotX[k] - dotR[k] < rect.right && dotY[k] + dotR[k] > rect.top && dotY[k] - dotR[k] < rect.bottom) return true
            return false
        }
        val namedDots = shown.indices.filter { shown[it].second }.map { it to Rect(spots[it], named + halo) }
        val pills = mutableListOf<Rect>()
        val blocked = mutableListOf<Rect>().apply {
            addAll(ringLabels); addAll(letters)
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
        for ((i, entry) in shown.withIndex()) {
            val (peak, mayBeNamed) = entry
            if (!mayBeNamed) continue
            val p = spots[i]
            val name = peak.peak.name
            val heightText = (peak.peak.publishedHeightM ?: peak.geometryHeightM)?.let { height(it, state, strings) }
            val nameWidth = text.width(name, nameSize)
            val heightWidth = heightText?.let { text.width(it, heightSize) + gap } ?: 0f
            val pillWidth = nameWidth + heightWidth + pad * 2
            val out = if (p.x >= c.x) 1 else -1
            val directions = listOf(out to 0, -out to 0, 0 to -1, 0 to 1, out to -1, out to 1, -out to -1, -out to 1)
            val r = named + halo
            fun fits(rect: Rect, beside: Boolean): Boolean {
                if (rect.left < 0 || rect.right > size.width || rect.top < topPx || rect.bottom > bottom) return false
                val room = rect.inflate(1.dp.toPx())
                if (blocked.any { it.overlaps(rect) } || pills.any { it.overlaps(room) } || overDot(rect)) return false
                // Nor over an earlier name's leader.
                if (leaders.any { it != null && crosses(it.first, it.second, rect.inflate(2.dp.toPx())) }) return false
                // Right beside its dot only if no other dot is about as close; otherwise a leader says which.
                if (beside) return distance(rect, p).let { own -> spots.withIndex().none { (j, q) -> j != i && distance(rect, q) < own + 10.dp.toPx() } }
                val end = nearest(rect, p)
                // The leader must not cross another name or leader, or run over another named dot (it may pass small ones).
                return pills.none { crosses(p, end, it) } && leaders.none { it != null && meet(p, end, it.first, it.second) } &&
                    namedDots.none { (j, dot) -> j != i && crosses(p, end, dot) }
            }
            val pill = Size(pillWidth, pillHeight)
            var spot = levels.withIndex().firstNotNullOfOrNull { (level, d) ->
                directions.firstNotNullOfOrNull { (dx, dy) ->
                    val left = when (dx) { 1 -> p.x + r + gap + d; -1 -> p.x - r - gap - d - pillWidth; else -> p.x - pillWidth / 2 }
                    val top = when (dy) {
                        -1 -> p.y - r - gap * (if (dx == 0) 1f else .2f) - d * .7f - pillHeight
                        1 -> p.y + r + gap * (if (dx == 0) 1f else .2f) + d * .7f
                        else -> p.y - pillHeight / 2
                    }
                    Rect(Offset(left, top), pill).takeIf { fits(it, beside = level == 0) }?.also { if (level > 0) leaders[i] = p to nearest(it, p) }
                }
            }
            // Among crowded dots there is no room nearby: the closest free place in any direction, with a longer leader.
            if (spot == null) spot = (1..FAR_STEPS).firstNotNullOfOrNull { step ->
                (0 until 24).firstNotNullOfOrNull { k ->
                    val angle = k * kotlin.math.PI / 12
                    val ux = kotlin.math.sin(angle).toFloat(); val uy = -kotlin.math.cos(angle).toFloat()
                    val half = min(if (kotlin.math.abs(ux) < .01f) Float.MAX_VALUE else pillWidth / 2 / kotlin.math.abs(ux), if (kotlin.math.abs(uy) < .01f) Float.MAX_VALUE else pillHeight / 2 / kotlin.math.abs(uy))
                    val away = 30.dp.toPx() + step * 14.dp.toPx() + half
                    Rect(Offset(p.x + ux * away - pillWidth / 2, p.y + uy * away - pillHeight / 2), pill).takeIf { fits(it, beside = false) }?.also { leaders[i] = p to nearest(it, p) }
                }
            }
            spot ?: continue
            pills += spot
            labels[i] = spot to heightText
        }

        // Leaders under everything, then the dots, then the names.
        val leaderColor = palette.axis.copy(alpha = .5f)
        leaders.forEach { it?.let { (from, to) -> drawLine(leaderColor, from, to, 1.dp.toPx()) } }
        for (i in shown.indices.reversed()) {
            val peak = shown[i].first
            val p = spots[i]
            val focused = peak.peak.id == state.focusedPeakId
            val hasName = labels[i] != null
            val fill = if (peak.visibility == Visibility.UNCERTAIN) TrailCameraColors.uncertain else palette.labelText
            val dotRadius = if (hasName || focused) named else plain
            drawCircle(palette.labelSurface, dotRadius + halo, p)
            if (peak.isHidden) drawCircle(palette.labelDetail, dotRadius - halo / 2, p, style = Stroke(halo))
            else drawCircle(if (hasName || focused) fill else fill.copy(alpha = .7f), dotRadius, p)
            if (focused) drawCircle(TrailCameraColors.focusRing, dotRadius + 5.dp.toPx(), p, style = Stroke(2.dp.toPx()))
        }
        for ((i, entry) in shown.withIndex()) {
            val (spot, heightText) = labels[i] ?: continue
            val peak = entry.first
            val name = peak.peak.name
            names += spot to peak
            val hidden = peak.isHidden
            drawRoundRect(palette.labelSurface.copy(alpha = if (hidden) .7f else .94f), spot.topLeft, spot.size, CornerRadius(pillHeight / 2))
            val baseline = spot.top + pad / 2 - nameMetrics.ascent
            text.draw(this, name, spot.left + pad, baseline, nameSize, if (hidden) palette.labelDetail else palette.labelText)
            heightText?.let { text.draw(this, it, spot.left + pad + text.width(name, nameSize) + gap, baseline, heightSize, palette.labelDetail) }
        }

        // You, at the centre.
        drawCircle(palette.labelSurface, you, c)
        drawCircle(accent, 5.5.dp.toPx(), c)

        // Over everything: the name that was asked for, above the finger.
        val at = drawn.firstOrNull { it.first.peak.id == pointedId } ?: return@Canvas
        val (peak, p) = at
        drawCircle(palette.labelSurface, named + halo * 2, p)
        drawCircle(accent, named + halo, p)
        val name = pinName(peak, strings)
        val detail = listOfNotNull((peak.peak.publishedHeightM ?: peak.geometryHeightM)?.let { height(it, state, strings) }, distance(peak.distanceM, state, strings)).joinToString(" · ")
        val detailMetrics = text.metrics(type.detailPx)
        val titleMetrics = text.metrics(type.titlePx)
        val inside = 10.dp.toPx()
        val box = Size(maxOf(text.width(name, type.titlePx), text.width(detail, type.detailPx)) + inside * 2,
            titleMetrics.descent - titleMetrics.ascent + detailMetrics.descent - detailMetrics.ascent + inside * 1.4f)
        val away = (if (pressing) 44.dp else 14.dp).toPx()
        val left = (p.x - box.width / 2).coerceIn(0f, (size.width - box.width).coerceAtLeast(0f))
        val top = if (p.y - away - box.height >= topPx) p.y - away - box.height else p.y + away
        val card = Rect(Offset(left, top), box)
        drawLine(accent, p, nearest(card, p), 1.5.dp.toPx())
        drawRoundRect(palette.labelSurface, card.topLeft, card.size, CornerRadius(12.dp.toPx()))
        drawRoundRect(accent, card.topLeft, card.size, CornerRadius(12.dp.toPx()), style = Stroke(1.dp.toPx()))
        val titleBase = top + inside * .7f - titleMetrics.ascent
        text.draw(this, name, left + inside, titleBase, type.titlePx, palette.labelText)
        text.draw(this, detail, left + inside, titleBase + titleMetrics.descent - detailMetrics.ascent, type.detailPx, palette.labelDetail)
        names.add(0, card to peak)
    }
}

private val PeakView.isHidden get() = visibility == Visibility.OCCLUDED || visibility == Visibility.UNKNOWN

/** What the dial shows: the first [inView] of [peaks] are in view, the rest hidden, each part with the ones to name first. */
private class DialPeaks(val peaks: List<PeakView>, private val inView: Int, val reachM: Double) {
    fun mayBeNamed(i: Int) = if (i < inView) i < MAX_DIAL_NAMES else i - inView < MAX_DIAL_HIDDEN_NAMES

    /** Offsets from the centre with north up, dots that would touch moved apart. */
    fun layOut(radius: Float, big: Float, small: Float, gap: Float, you: Float): Array<Offset> {
        val at = peaks.map { CompassDial.offset(it.bearingDeg, 0.0, CompassDial.radiusFraction(it.distanceM, reachM)) }
        val x = FloatArray(at.size) { (at[it].first * radius).toFloat() }
        val y = FloatArray(at.size) { (at[it].second * radius).toFloat() }
        CompassDial.spread(x, y, FloatArray(at.size) { if (mayBeNamed(it)) big else small }, gap, you + gap, radius)
        return Array(at.size) { Offset(x[it], y[it]) }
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

/** Whether the segments [a]-[b] and [c]-[d] cross. */
private fun meet(a: Offset, b: Offset, c: Offset, d: Offset): Boolean {
    fun side(p: Offset, q: Offset, r: Offset) = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
    return side(a, b, c) * side(a, b, d) < 0 && side(c, d, a) * side(c, d, b) < 0
}

/** Whether the segment from [a] to [b] passes through [rect] (sampled; fine at these sizes). */
private fun crosses(a: Offset, b: Offset, rect: Rect): Boolean =
    (1..9).any { k -> rect.contains(a + (b - a) * (k / 10f)) }
