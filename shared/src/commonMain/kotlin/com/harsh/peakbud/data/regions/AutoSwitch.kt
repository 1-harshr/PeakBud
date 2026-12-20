package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.toRadians
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Picks the downloaded area to use when a GPS fix lands outside the active one.
 *
 * An area's edge is the edge of where a view can be worked out from it ([RegionPack.canStand]): its
 * observer box or its standing area, whichever reaches further. It is deliberately reluctant: a coarse
 * fix never switches, and the phone must be clearly past the active area's edge (by [MIN_MARGIN_M] or
 * the fix's accuracy, whichever is larger), so walking along a border or a GPS wobble does not flip
 * between areas. Among areas the phone can stand in, the one it is deepest inside wins, because it has
 * terrain furthest in every direction.
 */
object AutoSwitch {
    /** Fixes less accurate than this never trigger a switch. */
    const val MAX_ACCURACY_M = 100.0
    /** How far past the active area's edge the phone must be before another area takes over. */
    const val MIN_MARGIN_M = 500.0

    fun choose(point: GeoPoint, accuracyM: Double, active: RegionPack?, packs: List<RegionPack>): RegionPack? {
        if (!accuracyM.isFinite() || accuracyM > MAX_ACCURACY_M) return null
        val margin = max(MIN_MARGIN_M, accuracyM)
        if (active != null && active.kind == PackKind.AREA && standDepthM(active, point) > -margin) return null
        return packs.asSequence()
            .filter { it.kind == PackKind.AREA && it.key != active?.key }
            .map { it to standDepthM(it, point) }
            .filter { (_, depth) -> depth >= 0.0 }
            .maxByOrNull { (_, depth) -> depth }?.first
    }

    /**
     * Metres from [point] to the edge of where [pack] can be stood in: its observer box or its standing area.
     * Positive exactly when [RegionPack.canStand] is true; inside both boxes it is the deeper of the two, a safe
     * lower bound for the union.
     */
    fun standDepthM(pack: RegionPack, point: GeoPoint): Double {
        val observer = depthM(pack.observerBounds, point)
        val standing = pack.standingBounds?.let { depthM(it, point) } ?: return observer
        return max(observer, standing)
    }

    /** Metres from [point] to the nearest edge of [bounds]: positive inside, negative outside. */
    fun depthM(bounds: GeoBounds, point: GeoPoint): Double {
        val perDegLat = 111_320.0
        val perDegLon = perDegLat * cos(toRadians(point.latitude))
        val north = (bounds.north - point.latitude) * perDegLat
        val south = (point.latitude - bounds.south) * perDegLat
        val east = (bounds.east - point.longitude) * perDegLon
        val west = (point.longitude - bounds.west) * perDegLon
        val inside = min(min(north, south), min(east, west))
        if (inside >= 0.0) return inside
        // Outside: distance to the box, so corner cases are measured diagonally rather than by one side.
        val dy = max(0.0, max(-north, -south))
        val dx = max(0.0, max(-east, -west))
        return -kotlin.math.sqrt(dx * dx + dy * dy)
    }
}
