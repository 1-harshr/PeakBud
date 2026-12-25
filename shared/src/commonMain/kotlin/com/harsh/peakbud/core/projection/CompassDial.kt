package com.harsh.peakbud.core.projection

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.model.Visibility
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/**
 * Layout of the compass dial: you at the centre, peaks around you by bearing and distance, the direction you face at
 * the top. Distance is squashed (log-like) so a hill 2 km away and a giant 120 km away both fit and stay apart.
 */
object CompassDial {
    /** Distance ([distanceM], up to [reachM]) as a fraction of the dial's radius, 0 at the centre and 1 at the rim. */
    fun radiusFraction(distanceM: Double, reachM: Double): Double {
        if (reachM <= 0.0) return 0.0
        val k = reachM / 50  // the knee: distances below about a fiftieth of the reach spread out the most
        return (ln(1 + distanceM.coerceIn(0.0, reachM) / k) / ln(1 + reachM / k)).coerceIn(0.0, 1.0)
    }

    /**
     * Where a peak at [bearingDeg] sits as (x, y) offsets from the centre, in units of the radius, with [headingDeg]
     * straight up and bearings growing clockwise (east to the right of north).
     */
    fun offset(bearingDeg: Double, headingDeg: Double, fraction: Double): Pair<Double, Double> {
        val angle = (bearingDeg - headingDeg) * PI / 180
        return fraction * sin(angle) to -fraction * cos(angle)
    }

    /** The bearing pointing at ([x], [y]) from the centre (screen axes, y down), with [headingDeg] straight up. */
    fun bearingAt(x: Double, y: Double, headingDeg: Double): Double =
        Geography.wrap360(headingDeg + kotlin.math.atan2(x, -y) * 180 / PI)

    /** How far the dial reaches: just past the farthest peak shown, and never beyond the scene ([sceneRadiusM]). */
    fun reach(peakDistancesM: Iterable<Double>, sceneRadiusM: Double): Double {
        val farthest = peakDistancesM.maxOrNull() ?: return sceneRadiusM
        return (farthest * 1.08).coerceIn(1_000.0, sceneRadiusM.coerceAtLeast(1_000.0))
    }

    /** Peaks closer than this are the one you stand on (or right next to it): the dial leaves them out. */
    const val UNDERFOOT_M = 300.0

    /**
     * [peaks] without the ones underfoot (within [UNDERFOOT_M] of you), which would only crowd "you" at the centre;
     * the [focusedId] peak always stays, so it can be found.
     */
    fun aroundYou(peaks: List<PeakView>, focusedId: String?): List<PeakView> =
        peaks.filter { it.distanceM >= UNDERFOOT_M || it.peak.id == focusedId }

    /** A dial reaches at least this far when there are peaks to show there, even if the ground in view ends sooner. */
    const val NEARBY_M = 60_000.0
    /** Two points this close with one name and height are one mountain listed twice. */
    private const val SAME_MOUNTAIN_M = 3_000.0

    /**
     * Every peak around you that isn't in view (a closer ridge hides it, or its terrain is missing), tallest first: the
     * dial draws them all, marked apart. The [focusedId] peak is not repeated here (it already leads the peaks in view).
     * A mountain listed twice is shown once, and not at all as hidden when its other point is in view.
     */
    fun hiddenAround(peaks: List<PeakView>, focusedId: String?): List<PeakView> {
        fun hidden(view: PeakView) = view.visibility == Visibility.OCCLUDED || view.visibility == Visibility.UNKNOWN
        val kept = peaks.filter { !hidden(it) || it.peak.id == focusedId }.groupByTo(HashMap()) { it.peak.name to it.peak.publishedHeightM }
        return aroundYou(peaks.filter { hidden(it) && it.peak.id != focusedId }, null).inLabelPriority().filter { view ->
            val same = kept.getOrPut(view.peak.name to view.peak.publishedHeightM) { mutableListOf() }
            same.none { Geography.distance(it.peak.point, view.peak.point) < SAME_MOUNTAIN_M }.also { if (it) same += view }
        }
    }

    /**
     * Which [count] of [peaks] (most important first) to name: at most [NAMES_PER_SIDE] in each eighth of the circle, so
     * one crowded range doesn't take every name.
     */
    fun toName(peaks: List<PeakView>, count: Int): List<PeakView> {
        val taken = IntArray(8)
        return peaks.asSequence().filter { taken[(Geography.wrap360(it.bearingDeg) / 45).toInt().coerceIn(0, 7)]++ < NAMES_PER_SIDE }.take(count).toList()
    }
    private const val NAMES_PER_SIDE = 2

    /**
     * Moves dots that would touch apart, a little each, so close peaks stay separate dots. [x] and [y] are offsets from
     * the centre and are changed in place; [size] is each dot's radius, [gap] the room between two. Nothing ends up within
     * [inner] of the centre or beyond [outer].
     */
    fun spread(x: FloatArray, y: FloatArray, size: FloatArray, gap: Float, inner: Float, outer: Float) {
        repeat(6) {
            for (i in x.indices) {
                for (j in i + 1 until x.size) {
                    val apart = size[i] + size[j] + gap
                    val dx = x[j] - x[i]; val dy = y[j] - y[i]
                    if (dx > apart || dx < -apart || dy > apart || dy < -apart) continue
                    val d = kotlin.math.hypot(dx, dy)
                    if (d >= apart) continue
                    val push = (apart - d) / 2
                    val ux = if (d < .01f) 1f else dx / d; val uy = if (d < .01f) 0f else dy / d
                    x[i] -= ux * push; y[i] -= uy * push; x[j] += ux * push; y[j] += uy * push
                }
                val r = kotlin.math.hypot(x[i], y[i])
                val nearest = inner + size[i]
                if (r < .01f) { x[i] = 0f; y[i] = nearest }
                else (if (r < nearest) nearest else if (r > outer) outer else r).let { x[i] *= it / r; y[i] *= it / r }
            }
        }
    }

    /** Round distances for the faint rings: up to three, inside [reachM] and not crowding the centre or the rim. */
    fun rings(reachM: Double): List<Double> {
        val steps = listOf(1, 2, 5, 10, 20, 50, 100, 200, 500).map { it * 1_000.0 }
        return steps.filter { it < reachM * .9 && radiusFraction(it, reachM) in .22..<.88 }.takeLast(3)
    }
}
