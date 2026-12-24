package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.geo.Atmosphere
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.geo.Horizon
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Terrain
import com.harsh.peakbud.core.model.TerrainSample
import com.harsh.peakbud.core.terrain.TerrainEngine
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.data.terrain.Relief
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 1° tiles that may be seen from a spot, each with the nearest distance at which it may show, and the farthest of those. */
data class ViewReachResult(val tiles: Map<String, Double>, val reachM: Double)

/**
 * Which terrain could be seen from a spot. There is no fixed range: how far to look is worked out per direction from
 * the horizon geometry ([Horizon]) and the bundled relief table, and then sight lines decide what actually shows.
 * Ground counts only if it would also stand out through the air on a clear day ([Atmosphere], [rangeM]); without that,
 * a plain at 200 m would plan Himalayan tiles 300 km away that only exceptionally clean air ever reveals.
 *
 * Sight lines are traced every quarter degree. Along each, ground counts as visible when it rises above everything
 * nearer, allowing for the Earth's curve and normal refraction. Where terrain is downloaded ([known]) its true height
 * is used both ways. Elsewhere only the coarse [Relief] table is known, so a cell is judged by its highest ground when
 * asking "could it show?" and by its lowest when asking "could it block?". Both choices err towards seeing more, so a
 * tile is left out only when nothing in it can rise above the nearer ground.
 */
object ViewReach {
    const val AZIMUTHS = 1440
    /** The 30″ source rounds sharp summits down by up to about 100 m (Everest reads 8,747 m); added to every cell's top. */
    const val SUMMIT_MARGIN_M = 100.0

    /**
     * [eyeM] is the height of the eye above sea level (ground plus phone height). [known] is the downloaded terrain
     * around [observer], if any. [maxM] may shorten the search; by default it is the farthest any ground on Earth could
     * be seen from [eyeM] ([Horizon.limitM]), the only hard bound.
     *
     * Each direction first scans the relief table every half cell (taking each cell with its neighbours, so no cell the
     * line crosses is missed) for how far it needs tracing: past √(2R′·eye) + √(2R′·highest) nothing there can rise
     * above the horizon. The scan also bounds the highest ground still ahead, so a sight line stops as soon as nothing
     * beyond can clear what is already in front. The trace itself steps 1 % of the distance (at least 30 m), at most
     * 1 km over downloaded terrain and a quarter relief cell elsewhere, where finer steps would only re-read one value.
     * Skipping a narrow ridge that way only blocks less, which keeps the answer generous. Ground nearer than
     * [TerrainEngine.NEAR_SKIP_M] is ignored, as the engine ignores it. [onVisible], if given, hears every sample that
     * may show (in clear air, when [rangeM] is given): its distance, the highest ground there and the sight line's slope
     * to it (curve and refraction included; ordered like the angle).
     */
    fun visibleTiles(observer: GeoPoint, eyeM: Double, known: Terrain?, relief: Relief,
                     maxM: Double = Horizon.limitM(eyeM), onVisible: ((distanceM: Double, highestM: Double, slope: Double) -> Unit)? = null,
                     rangeM: Double? = Atmosphere.CLEAR_RANGE_M,
                     /** Hears where each sample that may show (in clear air, when [rangeM] is given) lies, and how far. */
                     onVisibleAt: ((point: GeoPoint, distanceM: Double) -> Unit)? = null,
                     /** The sight lines to trace, of [AZIMUTHS]; parts of the circle can be traced side by side and joined. */
                     azimuths: IntRange = 0 until AZIMUTHS,
                     checkpoint: () -> Unit = {}): ViewReachResult {
        require(eyeM.isFinite() && maxM > 0)
        val limit = min(maxM, Horizon.limitM(eyeM))
        val eyeHorizon = Horizon.distanceM(eyeM)
        val start = TerrainEngine.NEAR_SKIP_M
        // Relief cells are 1/8° tall and narrower east–west by cos(latitude); size the scan for the narrowest one in reach.
        val farthestLatitude = min(abs(observer.latitude) + toDegrees(limit / Geography.EARTH_RADIUS_M), Relief.NORTH.toDouble())
        val cellM = Geography.EARTH_RADIUS_M * toRadians(1.0 / Relief.CELLS) * cos(toRadians(farthestLatitude))
        val scanStep = cellM / 2
        val reliefStep = cellM / 4
        val scanCount = ceil((limit - start) / scanStep).toInt() + 1
        val ahead = DoubleArray(scanCount)
        val nearest = HashMap<String, Double>()
        var reach = 0.0
        val error = known?.heightErrorM ?: 0.0
        for (azimuth in azimuths) {
            if (azimuth % 32 == 0) checkpoint()
            val bearing = azimuth * 360.0 / AZIMUTHS
            // Scan: how far this direction needs tracing, and the highest ground still ahead of each scan point.
            var traceTo = 0.0
            for (i in 0 until scanCount) {
                val distance = start + i * scanStep
                val top = relief.highestNearM(Geography.destination(observer, bearing, distance))?.plus(SUMMIT_MARGIN_M)
                ahead[i] = top ?: Double.NEGATIVE_INFINITY
                if (top != null && distance - scanStep <= eyeHorizon + Horizon.distanceM(top)) traceTo = distance + scanStep
            }
            for (i in scanCount - 2 downTo 0) ahead[i] = max(ahead[i], ahead[i + 1])
            traceTo = min(traceTo, limit)
            var blocking = Double.NEGATIVE_INFINITY
            var distance = start
            while (distance <= traceTo) {
                val highestAhead = ahead[((distance - start) / scanStep).toInt().coerceIn(0, scanCount - 1)]
                if (maxAngleFrom(eyeM, highestAhead, distance) <= blocking) break
                val point = Geography.destination(observer, bearing, distance)
                val height = (known?.sample(point) as? TerrainSample.Valid)?.heightM
                // Downloaded heights are known to within the terrain's error; take it in favour of seeing more.
                val highest = height?.plus(error) ?: relief.highestM(point)?.plus(SUMMIT_MARGIN_M)
                val lowest = height?.minus(error) ?: relief.lowestM(point) ?: 0.0  // the sea blocks nothing above sea level
                val slope = highest?.let { angle(eyeM, it, distance) }
                if (highest != null && slope!! > blocking) {
                    if ((onVisible != null || onVisibleAt != null) && (rangeM == null || Atmosphere.visible(eyeM, highest, distance, rangeM))) {
                        onVisible?.invoke(distance, highest, slope)
                        onVisibleAt?.invoke(point, distance)
                    }
                    val name = tileName(point)
                    // Sight lines run outward, so only a new tile or a new farthest point can change the answer; only
                    // then is the haze along the line worth integrating.
                    if (name != null && (name !in nearest || distance > reach) &&
                        (rangeM == null || Atmosphere.visible(eyeM, highest, distance, rangeM))) {
                        val previous = nearest[name]
                        if (previous == null || distance < previous) nearest[name] = distance
                        reach = max(reach, distance)
                    }
                }
                blocking = max(blocking, angle(eyeM, lowest, distance))
                distance += (distance * 0.01).coerceIn(30.0, if (height != null) 1_000.0 else reliefStep)
            }
        }
        return ViewReachResult(nearest, reach)
    }

    /** Slope of the bent sight line to [heightM] at [distanceM]; ordered like the elevation angle, cheaper to compute. */
    private fun angle(eyeM: Double, heightM: Double, distanceM: Double): Double {
        val drop = distanceM * distanceM / (2 * Horizon.effectiveRadiusM())
        return (heightM - drop - eyeM) / distanceM
    }

    /**
     * The largest [angle] ground at most [heightM] high can reach anywhere from [distanceM] on. (h − e)/d − d/2R′ falls
     * with distance for ground above the eye; for lower ground it peaks at d = √(2R′(e − h)).
     */
    internal fun maxAngleFrom(eyeM: Double, heightM: Double, distanceM: Double): Double {
        if (heightM == Double.NEGATIVE_INFINITY) return Double.NEGATIVE_INFINITY
        if (heightM >= eyeM) return angle(eyeM, heightM, distanceM)
        val peak = sqrt(2 * Horizon.effectiveRadiusM() * (eyeM - heightM))
        return angle(eyeM, heightM, max(distanceM, peak))
    }

    private fun tileName(point: GeoPoint): String? {
        val latitude = floor(point.latitude).toInt()
        val longitude = floor(point.longitude).toInt()
        if (latitude !in Relief.SOUTH until Relief.NORTH || longitude !in -180 until 180) return null
        return HgtTerrain.tileName(latitude, longitude)
    }
}
