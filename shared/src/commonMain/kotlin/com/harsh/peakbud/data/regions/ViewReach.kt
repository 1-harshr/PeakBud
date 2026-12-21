package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Terrain
import com.harsh.peakbud.core.model.TerrainSample
import com.harsh.peakbud.core.terrain.TerrainEngine
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.data.terrain.Relief
import kotlin.math.floor
import kotlin.math.max

/** 1° tiles that may be seen from a spot, each with the nearest distance at which it may show, and the farthest of those. */
data class ViewReachResult(val tiles: Map<String, Double>, val reachM: Double)

/**
 * Which terrain could be seen from a spot, out to [RegionStore.FAR_VIEW_M].
 *
 * Sight lines are traced every quarter degree. Along each, ground counts as visible when it rises above everything
 * nearer, allowing for the Earth's curve and normal refraction. Where terrain is downloaded ([known]) its true height
 * is used both ways. Elsewhere only the coarse [Relief] table is known, so a cell is judged by its highest ground when
 * asking "could it show?" and by its lowest when asking "could it block?". Both choices err towards seeing more, so a
 * tile is left out only when nothing in it can rise above the nearer ground, even in the best case.
 */
object ViewReach {
    const val AZIMUTHS = 1440
    /** The 30″ source rounds sharp summits down by up to about 100 m (Everest reads 8,747 m); added to every cell's top. */
    const val SUMMIT_MARGIN_M = 100.0

    /**
     * [eyeM] is the height of the eye above sea level (ground plus phone height). [known] is the downloaded terrain
     * around [observer], if any. Steps grow with distance (1 % of it, 30 m to 1 km); a narrow ridge skipped that way only
     * blocks less, which keeps the answer on the generous side. Ground nearer than [TerrainEngine.NEAR_SKIP_M] is
     * ignored, as the engine ignores it. [onVisible], if given, hears every sample that may show: its distance, the
     * highest ground there and the sight line's slope to it (curve and refraction included; ordered like the angle).
     */
    fun visibleTiles(observer: GeoPoint, eyeM: Double, known: Terrain?, relief: Relief,
                     maxM: Double = RegionStore.FAR_VIEW_M, onVisible: ((distanceM: Double, highestM: Double, slope: Double) -> Unit)? = null,
                     checkpoint: () -> Unit = {}): ViewReachResult {
        require(eyeM.isFinite() && maxM > 0)
        val nearest = HashMap<String, Double>()
        var reach = 0.0
        val error = known?.heightErrorM ?: 0.0
        for (step in 0 until AZIMUTHS) {
            if (step % 32 == 0) checkpoint()
            val bearing = step * 360.0 / AZIMUTHS
            var blocking = Double.NEGATIVE_INFINITY
            // Like the terrain engine, ground within its near-field skip neither shows nor blocks.
            var distance = TerrainEngine.NEAR_SKIP_M
            while (distance <= maxM) {
                val point = Geography.destination(observer, bearing, distance)
                val height = (known?.sample(point) as? TerrainSample.Valid)?.heightM
                // Downloaded heights are known to within the terrain's error; take it in favour of seeing more.
                val highest = height?.plus(error) ?: relief.highestM(point)?.plus(SUMMIT_MARGIN_M)
                val lowest = height?.minus(error) ?: relief.lowestM(point) ?: 0.0  // the sea blocks nothing above sea level
                val slope = highest?.let { angle(eyeM, it, distance) }
                if (highest != null && slope!! > blocking) {
                    onVisible?.invoke(distance, highest, slope)
                    val name = tileName(point)
                    if (name != null) {
                        val previous = nearest[name]
                        if (previous == null || distance < previous) nearest[name] = distance
                        reach = max(reach, distance)
                    }
                }
                blocking = max(blocking, angle(eyeM, lowest, distance))
                distance += (distance * 0.01).coerceIn(30.0, 1_000.0)
            }
        }
        return ViewReachResult(nearest, reach)
    }

    /** Slope of the bent sight line to [heightM] at [distanceM]; ordered like the elevation angle, cheaper to compute. */
    private fun angle(eyeM: Double, heightM: Double, distanceM: Double): Double {
        val drop = distanceM * distanceM * (1 - Geography.REFRACTION_K) / (2 * Geography.EARTH_RADIUS_M)
        return (heightM - drop - eyeM) / distanceM
    }

    private fun tileName(point: GeoPoint): String? {
        val latitude = floor(point.latitude).toInt()
        val longitude = floor(point.longitude).toInt()
        if (latitude !in Relief.SOUTH until Relief.NORTH || longitude !in -180 until 180) return null
        return HgtTerrain.tileName(latitude, longitude)
    }
}
