package com.harsh.peakbud.core.model

data class GeoPoint(val latitude: Double, val longitude: Double) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
    }
}

data class GeoBounds(val south: Double, val west: Double, val north: Double, val east: Double) {
    init {
        require(south >= -90 && north <= 90 && south <= north)
        require(west in -180.0..180.0 && east in -180.0..180.0)
    }
    fun contains(point: GeoPoint): Boolean = point.latitude in south..north &&
        if (west <= east) point.longitude in west..east else point.longitude >= west || point.longitude <= east
}

enum class VerticalDatum { EGM96, EGM2008, SYNTHETIC }

data class Observer(
    val point: GeoPoint,
    val groundHeightM: Double,
    val phoneHeightM: Double = 1.6,
    val datum: VerticalDatum = VerticalDatum.EGM96,
    val horizontalAccuracyM: Double = 0.0,
    val heightUncertaintyM: Double = 10.0,
) {
    init {
        require(groundHeightM.isFinite())
        require(phoneHeightM.isFinite() && phoneHeightM in 0.0..100.0)
        require(horizontalAccuracyM.isFinite() && horizontalAccuracyM >= 0)
        require(heightUncertaintyM.isFinite() && heightUncertaintyM >= 0)
    }
    val heightM: Double get() = groundHeightM + phoneHeightM
}

data class Peak(
    val id: String,
    val name: String,
    val point: GeoPoint,
    val publishedHeightM: Double? = null,
    val source: String,
) {
    init { require(publishedHeightM == null || publishedHeightM.isFinite()) }
}

sealed interface TerrainSample {
    data class Valid(val heightM: Double) : TerrainSample {
        init { require(heightM.isFinite()) }
    }
    data object NoData : TerrainSample
    data object TileMissing : TerrainSample
    data object OutsideCoverage : TerrainSample
}

interface Terrain : AutoCloseable {
    val datum: VerticalDatum
    val resolutionM: Double
    val heightErrorM: Double
    fun sample(point: GeoPoint): TerrainSample
    override fun close() {}
}

enum class Visibility { TERRAIN_VISIBLE, OCCLUDED, UNCERTAIN, UNKNOWN }

enum class PeakReason { NO_SUMMIT_DATA, HEIGHT_MISMATCH, VISIBLE, OCCLUDED, BORDERLINE, MISSING_TERRAIN }

data class PeakView(
    val peak: Peak,
    val distanceM: Double,
    val bearingDeg: Double,
    val elevationDeg: Double?,
    val geometryHeightM: Double?,
    val visibility: Visibility,
    val clearanceDeg: Double? = null,
    val blockerDistanceM: Double? = null,
    val reason: PeakReason,
    val heightDifferenceM: Int? = null,
)

data class HorizonSample(val bearingDeg: Double, val elevationDeg: Double?, val distanceM: Double?, val complete: Boolean)
/**
 * [depth] holds, per azimuth of [horizon], the highest terrain inside each distance band, for drawing nearer ridges in
 * front of the skyline. Null for scenes built without it.
 */
data class MountainScene(val observer: Observer, val horizon: List<HorizonSample>, val peaks: List<PeakView>, val radiusM: Double,
                         val depth: DepthBands? = null)

/**
 * The highest elevation angle of terrain inside each distance band, per sample of the scene's horizon (same order).
 * Band [i] covers [startsM][i] up to the next start (the last band reaches the scene radius). The highest band at an
 * azimuth equals that azimuth's skyline angle. NaN where a band has no terrain (no data, or the sight line ended first).
 */
class DepthBands(val startsM: List<Double>, private val angles: List<FloatArray>, private val edges: List<BooleanArray>? = null,
                 private val distances: List<FloatArray>? = null) {
    init { require(startsM.size == angles.size && angles.map { it.size }.distinct().size <= 1 && (edges == null || edges.size == angles.size)
        && (distances == null || distances.size == angles.size)) }
    /** How far away band [band]'s highest terrain (its crest) is at horizon sample [sample], in metres; null where unknown. */
    fun crestDistanceM(band: Int, sample: Int): Double? = distances?.get(band)?.get(sample)?.takeIf { !it.isNaN() }?.toDouble()
    /**
     * Whether band [band]'s top at [sample] is a real ridge: false where the band's highest terrain is at its far edge,
     * i.e. one slope runs on across the band boundary. A crest line drawn there would be an artefact of the fixed bands.
     */
    fun isRidge(band: Int, sample: Int): Boolean = edges?.get(band)?.get(sample) != true
    val count: Int get() = startsM.size
    /** Highest angle in band [band] at horizon sample [sample], in degrees; null where the band has no terrain. */
    fun angleDeg(band: Int, sample: Int): Double? = angles[band][sample].takeIf { !it.isNaN() }?.toDouble()
    /** The band a point [distanceM] away falls in. */
    fun bandOf(distanceM: Double): Int = startsM.indexOfLast { distanceM >= it }.coerceAtLeast(0)
    /** End of band [band], or [radiusM] for the last one. */
    fun endM(band: Int, radiusM: Double): Double = startsM.getOrNull(band + 1) ?: radiusM
    override fun equals(other: Any?) = other is DepthBands && startsM == other.startsM &&
        angles.size == other.angles.size && angles.indices.all { angles[it].contentEquals(other.angles[it]) } &&
        (edges == null) == (other.edges == null) && (edges == null || edges.indices.all { edges[it].contentEquals(other.edges!![it]) }) &&
        (distances == null) == (other.distances == null) && (distances == null || distances.indices.all { distances[it].contentEquals(other.distances!![it]) })
    override fun hashCode() = 31 * startsM.hashCode() + angles.sumOf { it.contentHashCode() }

    companion object {
        /** Starts of the distance bands: 0–2, 2–5, 5–12, 12–30, 30–70 and beyond 70 km. */
        val BAND_STARTS_M = listOf(0.0, 2_000.0, 5_000.0, 12_000.0, 30_000.0, 70_000.0)
        /** The bands that begin inside a scene of [radiusM]. */
        fun startsFor(radiusM: Double): List<Double> = BAND_STARTS_M.filter { it < radiusM }
    }
}

/**
 * [coverageM] is the distance up to which terrain is known to be downloaded all around (the active area's radius).
 * Beyond it, the view extends only as far as installed terrain reaches: a missing tile ends a sight line there instead of
 * marking it incomplete, and distant peaks whose terrain is missing are left out rather than listed as unknown.
 * [radiusM] may be anything up to [com.harsh.peakbud.core.geo.Horizon.limitM] of the highest ground: a far view from a
 * high spot reaches well past 300 km (its tiles' corners farther still).
 */
data class CalculationSettings(val radiusM: Double = 50_000.0, val angularStepDeg: Double = 0.5, val coverageM: Double = radiusM) {
    init {
        // No ground on Earth can be seen farther than from the top of the highest to the top of the highest.
        require(radiusM.isFinite() && radiusM in 100.0..com.harsh.peakbud.core.geo.Horizon.limitM(com.harsh.peakbud.core.geo.Horizon.HIGHEST_GROUND_M))
        require(coverageM.isFinite() && coverageM in 100.0..radiusM)
        require(angularStepDeg.isFinite() && angularStepDeg in 0.1..10.0)
    }
}
