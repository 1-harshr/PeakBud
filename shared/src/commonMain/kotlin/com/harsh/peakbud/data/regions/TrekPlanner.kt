package com.harsh.peakbud.data.regions

import com.harsh.peakbud.data.terrain.Relief
import com.harsh.peakbud.data.terrain.Terrarium

/**
 * Planning a trek before going: the trek itself is a catalogue area along the route ([Trek]); this works out the
 * distant terrain that may be seen from its stops, so both can be offered as one download from home.
 *
 * What may be seen from a route is what may be seen from any of its stops: [merge] keeps every tile seen from one of
 * them, at the nearest distance it shows from any (which sets its detail, see [FarDetail]), and the farthest reach.
 */
object TrekPlanner {
    /** Distant terrain for a trek, before anything is downloaded: [tiles] nearest first, about [downloadBytes], seen up to [reachM]. */
    data class FarEstimate(val tiles: List<String>, val downloadBytes: Long, val reachM: Double)

    /** One sight-line result for a whole route: each tile at its nearest distance from any stop, and the farthest reach. */
    fun merge(results: List<ViewReachResult>): ViewReachResult {
        val nearest = HashMap<String, Double>()
        for (result in results) for ((tile, distance) in result.tiles) {
            val previous = nearest[tile]
            if (previous == null || distance < previous) nearest[tile] = distance
        }
        return ViewReachResult(nearest, results.maxOfOrNull { it.reachM } ?: 0.0)
    }

    /**
     * The distant terrain [region]'s trek may show, worked out from the bundled relief table alone: sight lines from each
     * stop, with the eye [eyeHeightM] above the stop's known height. Tiles the trek area itself holds, or any pack in
     * [installed] holds, are left out. Null when [region] is not a trek or nothing distant is missing.
     */
    fun farEstimate(region: CatalogRegion, installed: List<RegionPack>, relief: Relief, eyeHeightM: Double = 1.6,
                    checkpoint: () -> Unit = {}): FarEstimate? {
        val trek = region.trek ?: return null
        val reach = merge(trek.stops.map { stop ->
            checkpoint()
            ViewReach.visibleTiles(stop.point, stop.elevationM + eyeHeightM, null, relief, checkpoint = checkpoint)
        })
        val held = region.tiles.mapTo(HashSet()) { it.path.removePrefix("terrain/") } +
            installed.flatMap { pack -> pack.files.map { it.path.removePrefix("terrain/") } }
        val far = reach.tiles.entries.sortedBy { it.value }.map { it.key }.filter { it !in held }.take(FarView.MAX_TILES)
        if (far.isEmpty()) return null
        // Distant terrain comes as Terrarium tiles at the detail each tile's distance can resolve, as in AreaRecommendation.
        val sources = far.flatMapTo(HashSet()) { tile ->
            val (lat, lon) = FarView.tileCorner(tile)
            val detail = FarDetail.forDistance(reach.tiles.getValue(tile))
            Terrarium.tilesFor(lat, lon, detail.zoom).map { (x, y) -> Triple(detail.zoom, x, y) }
        }
        return FarEstimate(far, sources.size * FarView.ESTIMATED_SOURCE_BYTES, reach.reachM)
    }
}
