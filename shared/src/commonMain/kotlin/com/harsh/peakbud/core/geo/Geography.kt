package com.harsh.peakbud.core.geo

import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.core.model.GeoPoint
import kotlin.math.*

/** Spherical geometry for the bounded prototype. All external angles are degrees. */
object Geography {
    const val EARTH_RADIUS_M = 6_371_008.8
    fun wrap360(angle: Double): Double = ((angle % 360) + 360) % 360
    fun wrap180(angle: Double): Double = wrap360(angle + 180) - 180
    fun distance(a: GeoPoint, b: GeoPoint): Double {
        val p = toRadians(a.latitude)
        val q = toRadians(b.latitude)
        val dLat = q - p
        val dLon = toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2).pow(2) + cos(p) * cos(q) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
    fun bearing(a: GeoPoint, b: GeoPoint): Double {
        val p = toRadians(a.latitude)
        val q = toRadians(b.latitude)
        val dLon = toRadians(b.longitude - a.longitude)
        return wrap360(toDegrees(atan2(sin(dLon) * cos(q), cos(p) * sin(q) - sin(p) * cos(q) * cos(dLon))))
    }
    fun destination(origin: GeoPoint, bearingDeg: Double, distanceM: Double): GeoPoint {
        val p = toRadians(origin.latitude)
        val l = toRadians(origin.longitude)
        val b = toRadians(bearingDeg)
        val d = distanceM / EARTH_RADIUS_M
        val q = asin((sin(p) * cos(d) + cos(p) * sin(d) * cos(b)).coerceIn(-1.0, 1.0))
        val lon = l + atan2(sin(b) * sin(d) * cos(p), cos(d) - sin(p) * sin(q))
        return GeoPoint(toDegrees(q), wrap180(toDegrees(lon)))
    }
    /** Conservative search rectangle for supported regional packs, away from the poles/dateline. */
    fun viewingBounds(origin: GeoPoint, radiusM: Double): com.harsh.peakbud.core.model.GeoBounds {
        val angular = toDegrees(radiusM / EARTH_RADIUS_M) + 1.0 / 3600
        val longitudeMargin = angular / cos(toRadians(abs(origin.latitude) + angular))
        return com.harsh.peakbud.core.model.GeoBounds(origin.latitude - angular, origin.longitude - longitudeMargin,
            origin.latitude + angular, origin.longitude + longitudeMargin)
    }
    /**
     * Standard terrestrial refraction coefficient. Air bends sight lines down around the Earth, so a distant target
     * drops by d²/2R × (1 − k) rather than the geometric d²/2R: about 100 m less at 100 km, 0.06° at that range.
     */
    const val REFRACTION_K = 0.13
    /** Apparent rise of a target [distanceM] away from refraction [k], added to its height on the true sphere. */
    fun refractionLift(distanceM: Double, k: Double = REFRACTION_K): Double = k * distanceM * distanceM / (2 * EARTH_RADIUS_M)
    /**
     * Spherical line of sight, including curvature once. [refraction] is 0 (purely geometric) unless given; the terrain
     * engine passes [REFRACTION_K] so peaks and the skyline it draws use the same bent sight line.
     */
    fun elevationAngle(observerHeightM: Double, targetHeightM: Double, distanceM: Double, refraction: Double = 0.0): Double {
        val arc = distanceM / EARTH_RADIUS_M
        val targetRadius = EARTH_RADIUS_M + targetHeightM + refractionLift(distanceM, refraction)
        return toDegrees(atan2(targetRadius * cos(arc) - (EARTH_RADIUS_M + observerHeightM), targetRadius * sin(arc)))
    }
}

/**
 * How far terrain can be seen at all, from geometry alone. With refraction coefficient k a sight line curves with the
 * Earth as if its radius were R′ = R / (1 − k), so ground of height h above sea level drops out of sight beyond its
 * horizon distance √(2R′h), and an eye at height e can see ground of height h no farther than √(2R′e) + √(2R′h): the two
 * horizon distances meet at the sea-level horizon between them. Whether that ground actually shows over the nearer
 * terrain is a separate question (see the view-reach and terrain-engine sight lines).
 */
object Horizon {
    /**
     * Earth's highest ground: Mount Everest, 8,848.86 m (China–Nepal survey, 2020). No terrain anywhere can be seen from
     * farther than [limitM] of this, so it is the only hard bound on how far a view is traced.
     */
    const val HIGHEST_GROUND_M = 8_848.86

    /** Radius of the Earth as a sight line bent by refraction [k] sees it. */
    fun effectiveRadiusM(k: Double = Geography.REFRACTION_K): Double = Geography.EARTH_RADIUS_M / (1 - k)

    /** Distance to the sea-level horizon from [heightM] above sea level (0 for heights at or below the sea). */
    fun distanceM(heightM: Double, k: Double = Geography.REFRACTION_K): Double {
        val h = max(heightM, 0.0)
        // Exact tangent length on the effective sphere: √(2R′h + h²); h² is a few metres at mountain heights.
        return sqrt(2 * effectiveRadiusM(k) * h + h * h)
    }

    /** Farthest distance at which ground [targetM] high can rise above the horizon of an eye [eyeM] high. */
    fun reachM(eyeM: Double, targetM: Double, k: Double = Geography.REFRACTION_K): Double = distanceM(eyeM, k) + distanceM(targetM, k)

    /** Farthest distance at which any ground on Earth could be seen from an eye [eyeM] high. */
    fun limitM(eyeM: Double, k: Double = Geography.REFRACTION_K): Double = reachM(eyeM, HIGHEST_GROUND_M, k)
}
