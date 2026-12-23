package com.harsh.peakbud.core.projection

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.PeakView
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

    /** Round distances for the faint rings: up to three, inside [reachM] and not crowding the centre or the rim. */
    fun rings(reachM: Double): List<Double> {
        val steps = listOf(1, 2, 5, 10, 20, 50, 100, 200, 500).map { it * 1_000.0 }
        return steps.filter { it < reachM * .9 && radiusFraction(it, reachM) in .22..<.88 }.takeLast(3)
    }
}
