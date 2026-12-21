package com.harsh.peakbud.core.projection

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.DepthBands
import com.harsh.peakbud.core.model.HorizonSample

/**
 * The ridge outlines of each depth band, ready for [PanoramaProjector.horizonSegments]: drawn far to near, each filled
 * down to the bottom, a nearer band covers a farther one wherever it is higher.
 */
object DepthLayers {
    /**
     * One list of samples per band of [depth] (index 0 nearest). A band is missing (not complete) where it has no terrain
     * or where the skyline itself is incomplete, so its outline breaks exactly where the skyline's does. Summit nodes that
     * [PanoramaOutline] added to [outline] go into the band they lie in, so the union of the bands keeps the drawn skyline.
     */
    fun bands(horizon: List<HorizonSample>, depth: DepthBands, outline: List<HorizonSample> = horizon): List<List<HorizonSample>> {
        val rays = horizon.toHashSet()
        val nodes = outline.filter { it !in rays && it.distanceM != null && it.elevationDeg != null }
            .groupBy { depth.bandOf(it.distanceM!!) }
        return List(depth.count) { band ->
            val own = nodes[band].orEmpty()
            val replaced = own.mapTo(HashSet()) { Geography.wrap360(it.bearingDeg) }
            horizon.mapIndexedNotNull { i, s ->
                if (Geography.wrap360(s.bearingDeg) in replaced) null
                else {
                    val angle = depth.angleDeg(band, i)
                    HorizonSample(s.bearingDeg, angle, s.distanceM, s.complete && s.elevationDeg != null && angle != null)
                }
            }.plus(own).sortedBy { Geography.wrap360(it.bearingDeg) }
        }
    }
}
