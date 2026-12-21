package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.data.terrain.Relief
import kotlin.math.atan

/**
 * Which area to download first, from where the user is. Pure and offline: the bundled [Relief] table, the catalogue
 * and (if one could be built) the around-me plan.
 *
 * 1. Inside a catalogue area (a [Vicinity.suggestions] distance of 0) → that area: hand-picked and better framed.
 * 2. Mountains can be **seen** from here ([sightings], traced with [ViewReach] on the relief table out to
 *    the horizon, [com.harsh.peakbud.core.geo.Horizon]) and an around-me pack can be built:
 *    - some of them within the around-me pack's radius → the area around you;
 *    - all of them farther out (a flat near field facing a distant range, like Dehradun and the Garhwal Himalaya)
 *      → the area around you plus the distant terrain in view, as one download.
 * 3. Nothing worth seeing → the nearest catalogue areas, closest first (an around-me pack in a flat city shows an
 *    empty skyline).
 */
object AreaRecommendation {
    /**
     * Visible ground at least this far above the user's ground is "mountains". 1,000 m excludes the low ridges and
     * hills around flat cities (Delhi's Aravalli, about 100 m) and foothills that only form a low line on the horizon,
     * while every range people travel to see clears it easily (the Garhwal Himalaya stands 4–7 km above Dehradun).
     */
    const val MIN_RISE_M = 1_000.0

    /**
     * ... and it must stand at least this high above the horizontal, after the Earth's curve: 1° is two full moons,
     * a range you notice at a glance. At 150 km this needs about 4,200 m above the eye; at 50 km about 1,000 m.
     */
    const val MIN_ELEVATION_DEG = 1.0

    /** Mountains seen within this distance are "around you": the around-me pack's own viewing radius. */
    const val NEAR_M = Vicinity.RADIUS_M

    /** How many nearest areas to suggest when there is nothing to see. */
    const val NEAREST_COUNT = 3

    sealed interface Result {
        /** No location yet. */
        data object Unknown : Result
        /** The user stands in [region], a catalogue area. */
        data class Catalogue(val region: CatalogRegion) : Result
        /** Mountains in view nearby: download [plan] (from [Vicinity.plan]); [peakCount] named peaks if known. */
        data class AroundYou(val plan: CatalogRegion, val peakCount: Int?) : Result
        /**
         * Mountains in view only far away: [plan] for where you stand, then [farTiles] (nearest first) of the terrain in
         * view that [plan] doesn't hold, about [farBytes] to download. Mountains show up to [reachM] away.
         */
        data class DistantView(val plan: CatalogRegion, val peakCount: Int?, val farTiles: List<String>, val farBytes: Long, val reachM: Double) : Result {
            val downloadBytes: Long get() = plan.downloadBytes + farBytes
        }
        /** Nothing worth seeing (or no around-me pack possible): the closest catalogue areas, nearest first. */
        data class Nearest(val areas: List<Vicinity.Suggestion>) : Result
    }

    /** What the sight lines found: the nearest and farthest mountains in view, and the tiles that may be seen. */
    data class Sightings(val nearestM: Double?, val farthestM: Double?, val reach: ViewReachResult)

    /**
     * The recommendation for [point]. [aroundYou] is the around-me plan for [point] (null when it can't be built).
     * [groundM] is the ground height there if known (a good GPS altitude); otherwise the lowest ground of its relief
     * cell. [relief] null (table unreadable) keeps the old behaviour: offer the area around you whenever it exists.
     */
    fun recommend(point: GeoPoint?, catalog: List<CatalogRegion>, relief: Relief?, aroundYou: CatalogRegion?, peakCount: Int? = null,
                  groundM: Double? = null, eyeHeightM: Double = 1.6, checkpoint: () -> Unit = {}): Result {
        if (point == null) return Result.Unknown
        val nearest = Vicinity.suggestions(point, catalog, NEAREST_COUNT)
        nearest.firstOrNull()?.takeIf { it.distanceM == 0.0 }?.let { return Result.Catalogue(it.region) }
        if (aroundYou == null) return Result.Nearest(nearest)
        if (relief == null) return Result.AroundYou(aroundYou, peakCount)
        val seen = sightings(point, relief, groundM, eyeHeightM, checkpoint) ?: return Result.Nearest(nearest)
        if (seen.nearestM == null) return Result.Nearest(nearest)
        if (seen.nearestM <= NEAR_M) return Result.AroundYou(aroundYou, peakCount)
        val held = aroundYou.tiles.map { it.path.removePrefix("terrain/") }.toSet()
        val far = seen.reach.tiles.entries.sortedBy { it.value }.map { it.key }.filter { it !in held }
        if (far.isEmpty()) return Result.AroundYou(aroundYou, peakCount)
        // Distant terrain comes as Terrarium tiles at the detail each tile's distance can resolve (see FarDetail).
        val sources = far.flatMapTo(HashSet()) { tile ->
            val (lat, lon) = FarView.tileCorner(tile)
            val detail = FarDetail.forDistance(seen.reach.tiles.getValue(tile))
            com.harsh.peakbud.data.terrain.Terrarium.tilesFor(lat, lon, detail.zoom).map { (x, y) -> Triple(detail.zoom, x, y) }
        }
        val bytes = sources.size * FarView.ESTIMATED_SOURCE_BYTES
        return Result.DistantView(aroundYou, peakCount, far, bytes, seen.farthestM ?: seen.reach.reachM)
    }

    /**
     * Mountains in view from [point]: sight lines over the relief table alone, keeping the samples that rise at least
     * [MIN_RISE_M] above the ground and [MIN_ELEVATION_DEG] above the horizontal. Null over the sea or outside the table.
     */
    fun sightings(point: GeoPoint, relief: Relief, groundM: Double? = null, eyeHeightM: Double = 1.6, checkpoint: () -> Unit = {}): Sightings? {
        val ground = groundM ?: relief.lowestM(point) ?: return null
        val minSlope = kotlin.math.tan(MIN_ELEVATION_DEG * kotlin.math.PI / 180)
        var nearest: Double? = null; var farthest: Double? = null
        val reach = ViewReach.visibleTiles(point, ground + eyeHeightM, null, relief, onVisible = { distance, highest, slope ->
            // The relief table adds ViewReach.SUMMIT_MARGIN_M to every cell's top; judge the rise without it.
            if (highest - ViewReach.SUMMIT_MARGIN_M - ground >= MIN_RISE_M && slope >= minSlope) {
                if (nearest == null || distance < nearest!!) nearest = distance
                if (farthest == null || distance > farthest!!) farthest = distance
            }
        }, checkpoint = checkpoint)
        return Sightings(nearest, farthest, reach)
    }

    /** The elevation angle in degrees for a ViewReach slope; for display and tests. */
    fun elevationDeg(slope: Double): Double = toDegrees(atan(slope))
}
