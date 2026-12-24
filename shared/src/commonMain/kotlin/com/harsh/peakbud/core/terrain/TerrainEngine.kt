package com.harsh.peakbud.core.terrain

import com.harsh.peakbud.platform.monotonicNanos
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import kotlin.math.*

/** Blocking, cancellable calculation. Call on a worker dispatcher, never the UI thread. */
class TerrainEngine(
    /**
     * How close to a summit a ridge counts as the summit's own. Their height errors are then largely shared (as near the
     * observer, see [ridgeError]), so a summit that tops its own ridge is called visible with a smaller margin: online
     * tiles round crests off enough to leave Dhaulagiri from Poon Hill "borderline" against its own summit ridge. It never
     * hides anything. 0, the default, keeps the full margin everywhere, as downloaded areas have always been judged.
     */
    private val ownRidgeM: Double = 0.0,
) {
    fun calculate(
        observer: Observer,
        terrain: Terrain,
        peaks: List<Peak>,
        settings: CalculationSettings = CalculationSettings(),
        /** Receives partial scenes (skyline plus the peaks finished so far) about every [progressMs]; results are unchanged. */
        onProgress: ((MountainScene) -> Unit)? = null,
        progressMs: Long = 1_500,
        checkpoint: () -> Unit = {},
    ): MountainScene {
        require(observer.datum == terrain.datum) { "Your height and the map use different references, so this is approximate." }
        require(terrain.resolutionM > 0 && terrain.resolutionM.isFinite())
        val count = ceil(360 / settings.angularStepDeg).toInt()
        // Depth bands: the highest terrain inside each distance band, per azimuth, recorded on the same march.
        val bandStarts = DepthBands.startsFor(settings.radiusM)
        val bandAngles = List(bandStarts.size) { FloatArray(count) { Float.NaN } }
        // Where a band's highest terrain is its last sample, the slope continues across the boundary: not a ridge.
        val bandEdges = List(bandStarts.size) { BooleanArray(count) }
        // How far each band's crest is, so a tap on a layer can say exactly how far that ridge is.
        val bandDistances = List(bandStarts.size) { FloatArray(count) { Float.NaN } }
        val horizon = List(count) { index ->
            checkpoint()
            val bearing = index * 360.0 / count
            val ray = TerrainRay(observer, bearing)
            var highest = Double.NEGATIVE_INFINITY
            var distance: Double? = null
            var complete = true
            var band = 0
            var nextBandM = bandStarts.getOrNull(1) ?: Double.POSITIVE_INFINITY
            var bandHighest = Double.NEGATIVE_INFINITY
            var bandHighestM = Double.NaN
            var bandLast = Double.NEGATIVE_INFINITY
            // Same near-field skip as the per-peak sight lines, so the drawn skyline never hides a peak judged visible.
            var d = max(terrain.resolutionM / 2, NEAR_SKIP_M)
            while (d <= settings.radiusM) {
                if ((d / terrain.resolutionM).toInt() % 128 == 0) checkpoint()
                while (d >= nextBandM) {
                    if (bandHighest.isFinite()) {
                        bandAngles[band][index] = toDegrees(atan(bandHighest)).toFloat()
                        bandDistances[band][index] = bandHighestM.toFloat()
                        bandEdges[band][index] = bandLast >= bandHighest
                    }
                    band++; bandHighest = Double.NEGATIVE_INFINITY; bandHighestM = Double.NaN; bandLast = Double.NEGATIVE_INFINITY
                    nextBandM = bandStarts.getOrNull(band + 1) ?: Double.POSITIVE_INFINITY
                }
                when (val sample = terrain.sample(ray.pointAt(d))) {
                    is TerrainSample.Valid -> {
                        val slope = ray.slope(sample.heightM)
                        if (slope > highest) { highest = slope; distance = d }
                        if (slope > bandHighest) { bandHighest = slope; bandHighestM = d }
                        bandLast = slope
                    }
                    // Past the area's own coverage the view reaches only as far as downloaded terrain does.
                    TerrainSample.TileMissing, TerrainSample.OutsideCoverage -> if (d > settings.coverageM) break else complete = false
                    TerrainSample.NoData -> complete = false
                }
                // Draft skyline only. Named targets use a finer, independent ray.
                d += max(terrain.resolutionM, d * 0.004)
            }
            if (bandHighest.isFinite()) {
                bandAngles[band][index] = toDegrees(atan(bandHighest)).toFloat()
                bandDistances[band][index] = bandHighestM.toFloat()
            }
            HorizonSample(bearing, highest.takeIf { it.isFinite() }?.let { toDegrees(atan(it)) }, distance, complete)
        }
        // Tallest summits first (unknown heights last), so progressive results show the peaks people look for early.
        val candidates = peaks.map { it to Geography.distance(observer.point, it.point) }
            .filter { it.second in 1.0..settings.radiusM }
            .sortedWith(compareByDescending<Pair<Peak, Double>> { it.first.publishedHeightM ?: Double.NEGATIVE_INFINITY }.thenBy { it.second })
            .map { it.first }
        val depth = DepthBands(bandStarts, bandAngles, bandEdges, bandDistances)
        val views = ArrayList<PeakView>(candidates.size)
        var lastProgress = monotonicNanos()
        for (peak in candidates) {
            checkpoint()
            val view = visibility(observer, peak, terrain, checkpoint)
            // A far peak whose terrain was never downloaded is not part of this view, rather than an "unknown" one.
            if (view.visibility == Visibility.UNKNOWN && view.distanceM > settings.coverageM) continue
            views += view
            if (onProgress != null && monotonicNanos() - lastProgress > progressMs * 1_000_000) {
                lastProgress = monotonicNanos()
                onProgress(MountainScene(observer, horizon, views.sortedBy { it.bearingDeg }, settings.radiusM, depth))
            }
        }
        return MountainScene(observer, horizon, views.sortedBy { it.bearingDeg }, settings.radiusM, depth)
    }

    fun visibility(observer: Observer, peak: Peak, terrain: Terrain, checkpoint: () -> Unit = {}): PeakView {
        require(observer.datum == terrain.datum)
        // Gazetteer coordinates are often a few hundred metres off the true top. Use the highest terrain nearby as the
        // summit, so the peak is not judged hidden by its own crest.
        val top = snapToSummit(peak.point, terrain)
        val distance = Geography.distance(observer.point, top?.first ?: peak.point)
        val bearing = Geography.bearing(observer.point, top?.first ?: peak.point)
        val ray = TerrainRay(observer, bearing)
        val summit = top?.second
            ?: return PeakView(peak, distance, bearing, null, null, Visibility.UNKNOWN, reason = PeakReason.NO_SUMMIT_DATA)
        val angle = Geography.elevationAngle(observer.heightM, summit.heightM, distance, Geography.REFRACTION_K)
        val step = (terrain.resolutionM / 3).coerceAtLeast(1.0)
        var maximum = Double.NEGATIVE_INFINITY
        var maximumSlope = Double.NEGATIVE_INFINITY
        var blocker: Double? = null
        var missing = false
        var stoppedAtBlocker = false
        val targetError = toDegrees(atan2(terrain.heightErrorM + observer.heightUncertaintyM, max(distance, 1.0)))
        val angularPositionError = toDegrees(atan2(observer.horizontalAccuracyM + terrain.resolutionM / 2, max(distance, 1.0)))
        // Skip the ground at the observer's feet (GPS and 30 m cells make it noise) and the summit's own massif: the last
        // 250 m before the top (the snapping radius) is the peak's flank, not a separate ridge in front of it.
        // Very close peaks keep the original half-cell rule.
        val nearSkip = min(NEAR_SKIP_M, distance / 4)
        val summitSkip = if (distance > 1_000) 250.0 else terrain.resolutionM / 2
        var d = max(step, nearSkip)
        var samples = 0
        while (d < distance - summitSkip) {
            if (++samples % 128 == 0) checkpoint()
            when (val sample = terrain.sample(ray.pointAt(d))) {
                is TerrainSample.Valid -> {
                    val slope = ray.slope(sample.heightM)
                    if (slope > maximumSlope) {
                        maximumSlope = slope
                        maximum = toDegrees(atan(slope))
                        blocker = d
                    }
                    // A proven blocker cannot be undone by more distant terrain. Preserve the
                    // same error budget as the final classification, without scanning the rest
                    // of a 250 km ray for an already hidden summit.
                    if (blocker == d) {
                        if (maximum > angle + targetError + angularPositionError + ridgeError(observer, terrain, d) + 0.02) {
                            stoppedAtBlocker = true
                            break
                        }
                    }
                }
                else -> missing = true
            }
            // A third of a cell up to 20 km; then 0.05% of the distance (75 m at 150 km), where a crest missed by half a
            // step changes its angle by far less than the 0.02° margin, and far tiles are only 90 m cells anyway.
            d += max(step, d * FAR_STEP)
        }
        // Error budget at the limiting ridge and summit, rather than treating a
        // coherent DEM height offset as a new near-field wall at every sample.
        val margin = targetError + ridgeError(observer, terrain, blocker ?: distance) + angularPositionError + 0.02
        val gap = distance - (blocker ?: 0.0)
        val clearMargin = if (gap >= ownRidgeM) margin
            else (margin - angularPositionError - 0.02) * (gap / ownRidgeM) + angularPositionError + 0.02
        val geometricState = when {
            maximum > angle + margin -> Visibility.OCCLUDED
            missing -> Visibility.UNKNOWN
            distance < terrain.resolutionM * 2 -> Visibility.UNCERTAIN
            maximum < angle - clearMargin -> Visibility.TERRAIN_VISIBLE
            else -> Visibility.UNCERTAIN
        }
        val heightDifference = peak.publishedHeightM?.let { abs(it - summit.heightM) }
        // A large discrepancy may mean a clipped summit, bad catalogue coordinates,
        // or a bad published height. Do not silently raise terrain to match a name.
        // 30 m terrain rounds off sharp summits by a few hundred metres; only larger gaps suggest a wrong record.
        val inconsistentHeight = heightDifference != null && heightDifference > max(max(250.0, terrain.heightErrorM * 3), (peak.publishedHeightM ?: 0.0) * .04)
        // Catalogue disagreement may downgrade visibility, but cannot turn a proven blocker
        // into a drawable UNCERTAIN peak at the same (hidden) DEM coordinates.
        val state = if (inconsistentHeight && geometricState == Visibility.TERRAIN_VISIBLE) Visibility.UNCERTAIN else geometricState
        val reason = if (inconsistentHeight && state == Visibility.UNCERTAIN)
            PeakReason.HEIGHT_MISMATCH
        else when (state) {
            Visibility.TERRAIN_VISIBLE -> PeakReason.VISIBLE
            Visibility.OCCLUDED -> PeakReason.OCCLUDED
            Visibility.UNCERTAIN -> PeakReason.BORDERLINE
            Visibility.UNKNOWN -> PeakReason.MISSING_TERRAIN
        }
        return PeakView(peak, distance, bearing, angle, summit.heightM, state,
            (angle - maximum).takeIf { !stoppedAtBlocker && it.isFinite() }, blocker, reason, heightDifference?.toInt())
    }

    /**
     * Angular error of a ridge [distanceM] away. The observer's ground comes from the same terrain model, so their height
     * errors are shared nearby and only become independent over a few kilometres. Using the full absolute error at a
     * ridge 90 m away (±15°) made anything hidden by nearby ground "uncertain" instead of hidden.
     */
    private fun ridgeError(observer: Observer, terrain: Terrain, distanceM: Double): Double {
        val error = (terrain.heightErrorM + observer.heightUncertaintyM) * min(1.0, distanceM / ERROR_CORRELATION_M)
        return toDegrees(atan2(error, max(distanceM, 1.0)))
    }

    companion object {
        /** [ownRidgeM] for online views. */
        const val ONLINE_OWN_RIDGE_M = 2_000.0
        /** Distance over which terrain height errors stop being shared with the observer's own ground. */
        private const val ERROR_CORRELATION_M = 2_000.0
        /** Ground this close to the phone is GPS and 30 m-cell noise, not a ridge. */
        const val NEAR_SKIP_M = 60.0
        /** Named-peak sight lines lengthen their step in proportion to distance beyond about 20 km. */
        private const val FAR_STEP = 0.0005
    }
}

/**
 * Highest valid terrain within [radiusM] of [point], on a grid at the terrain's resolution. Ties keep the point
 * closest to the original; returns null when there is no terrain there at all.
 */
internal fun snapToSummit(point: GeoPoint, terrain: Terrain, radiusM: Double = 250.0): Pair<GeoPoint, TerrainSample.Valid>? {
    val origin = terrain.sample(point) as? TerrainSample.Valid
    var best: Pair<GeoPoint, TerrainSample.Valid>? = origin?.let { point to it }
    val step = terrain.resolutionM.coerceAtLeast(10.0)
    val n = (radiusM / step).toInt()
    val dLat = step / 111_320.0
    val dLon = step / (111_320.0 * cos(toRadians(point.latitude)).coerceAtLeast(.01))
    for (i in -n..n) for (j in -n..n) {
        if (i == 0 && j == 0 || (i * i + j * j) * step * step > radiusM * radiusM) continue
        val candidate = GeoPoint((point.latitude + i * dLat).coerceIn(-90.0, 90.0), Geography.wrap180(point.longitude + j * dLon))
        val sample = terrain.sample(candidate) as? TerrainSample.Valid ?: continue
        // Move only for a clearly higher cell (1 m), so flat or synthetic terrain keeps the catalogue position.
        if (best == null || sample.heightM > best.second.heightM + 1.0) best = candidate to sample
    }
    return best
}

/** Per-ray constants and arc trig are shared by destination and height projection.
 * Compare slopes before converting to angles; the 300 km domain has a positive horizontal component.
 * Heights are lifted by standard refraction, exactly as [Geography.elevationAngle] does for summits.
 * The cursor is private to one synchronous ray, never shared between calculations.
 */
private class TerrainRay(observer: Observer, bearingDeg: Double) {
    private val latitude = toRadians(observer.point.latitude)
    private val longitude = toRadians(observer.point.longitude)
    private val sinLatitude = sin(latitude)
    private val cosLatitude = cos(latitude)
    private val sinBearing = sin(toRadians(bearingDeg))
    private val cosBearing = cos(toRadians(bearingDeg))
    private val observerRadius = Geography.EARTH_RADIUS_M + observer.heightM
    private var sinArc = 0.0
    private var cosArc = 1.0
    private var lift = 0.0
    fun pointAt(distanceM: Double): GeoPoint {
        val arc = distanceM / Geography.EARTH_RADIUS_M
        sinArc = sin(arc); cosArc = cos(arc)
        lift = Geography.refractionLift(distanceM)
        val sinDestination = (sinLatitude * cosArc + cosLatitude * sinArc * cosBearing).coerceIn(-1.0, 1.0)
        val destinationLatitude = asin(sinDestination)
        val destinationLongitude = longitude + atan2(sinBearing * sinArc * cosLatitude, cosArc - sinLatitude * sinDestination)
        return GeoPoint(toDegrees(destinationLatitude), Geography.wrap180(toDegrees(destinationLongitude)))
    }
    fun slope(heightM: Double): Double {
        val radius = Geography.EARTH_RADIUS_M + heightM + lift
        return (radius * cosArc - observerRadius) / (radius * sinArc)
    }
}
