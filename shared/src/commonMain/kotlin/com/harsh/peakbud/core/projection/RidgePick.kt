package com.harsh.peakbud.core.projection

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.DepthBands
import com.harsh.peakbud.core.model.HorizonSample
import kotlin.math.roundToInt

/** Which ridge a tap on the drawn landscape lands on, and how far away its crest is. */
object RidgePick {
    /** The crest of [band] (null: the skyline itself) at [sample], [distanceM] away and [elevationDeg] up. */
    data class Ridge(val sample: Int, val band: Int?, val bearingDeg: Double, val elevationDeg: Double, val distanceM: Double)

    /**
     * The ridge whose layer is drawn at [bearingDeg], [elevationDeg]: the nearest band whose crest reaches that high, since
     * nearer layers are drawn over farther ones and each fills down to the bottom. A tap up to [slopDeg] above a crest
     * still picks it, so tapping on the ridge line itself works. Null for a tap in the sky or where distance is unknown.
     */
    fun at(horizon: List<HorizonSample>, depth: DepthBands?, bearingDeg: Double, elevationDeg: Double, slopDeg: Double = 0.0): Ridge? {
        if (horizon.isEmpty()) return null
        val sample = (Geography.wrap360(bearingDeg) / 360 * horizon.size).roundToInt() % horizon.size
        val sky = horizon[sample]
        val reach = elevationDeg - slopDeg
        if (depth != null) for (band in 0 until depth.count) {
            val angle = depth.angleDeg(band, sample) ?: continue
            if (angle < reach) continue
            val distance = depth.crestDistanceM(band, sample) ?: return null
            return Ridge(sample, band, sky.bearingDeg, angle, distance)
        }
        val skyline = sky.elevationDeg ?: return null
        val distance = sky.distanceM ?: return null
        return if (depth == null && skyline >= reach) Ridge(sample, null, sky.bearingDeg, skyline, distance) else null
    }

    /**
     * Where [from] goes when its marker is slid sideways to [bearingDeg], along the line the user sees: the skyline when
     * only the silhouette is drawn, or with [followCrest] (each band's crest drawn) the same band's crest while it is a real
     * ridge, unless a nearer layer is drawn over it there; elsewhere the skyline. Null where nothing is drawn (the marker then stays where it was).
     */
    fun along(horizon: List<HorizonSample>, depth: DepthBands?, from: Ridge, bearingDeg: Double, followCrest: Boolean = false): Ridge? {
        if (horizon.isEmpty()) return null
        val sample = (Geography.wrap360(bearingDeg) / 360 * horizon.size).roundToInt() % horizon.size
        // Off the grabbed crest (where its band's top is only a slope running on, see DepthBands.isRidge), the skyline.
        val crest = if (followCrest && depth != null && from.band != null && depth.isRidge(from.band, sample)) depth.angleDeg(from.band, sample) else null
        val line = crest ?: horizon[sample].elevationDeg
        return at(horizon, depth, bearingDeg, line ?: return null, slopDeg = 1e-6)
    }
}
