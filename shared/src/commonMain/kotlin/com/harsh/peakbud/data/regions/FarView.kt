package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.data.terrain.Terrarium
import com.harsh.peakbud.platform.*
import kotlin.math.*
import okio.BufferedSink
import okio.BufferedSource
import okio.EOFException
import okio.GzipSource
import okio.Path
import okio.buffer
import okio.use

/**
 * "Extend view distance" for one hiking area: distant 1° tiles that no installed pack holds yet, plus the far peaks.
 * Installed as a separate FAR pack that only feeds the terrain pool. [reachM] is how far the view may reach with it:
 * the farthest ground that may be seen when the plan comes from [ViewReach], otherwise the ring's radius. [detail] says
 * how finely each tile is fetched and stored (see [FarDetail]).
 */
data class FarViewPlan(val area: RegionPack, val name: String, val terrain: GeoBounds, val search: GeoBounds,
                       val tiles: List<String>, val detail: Map<String, TileDetail>, val reachM: Double = FarView.RADIUS_M) {
    init { require(tiles.all { it in detail }) }
    /** Each tile is stored as a grid at its own spacing: 2.9 MB at 3″, a quarter of that at 6″. */
    val installedBytes: Long get() = tiles.sumOf { detail.getValue(it).bytes }
    /** Terrarium tiles to fetch, each once even when neighbouring 1° tiles share it. */
    val sources: Set<Triple<Int, Int, Int>> get() = tiles.flatMapTo(LinkedHashSet()) { tile ->
        val (lat, lon) = FarView.tileCorner(tile)
        val zoom = detail.getValue(tile).zoom
        Terrarium.tilesFor(lat, lon, zoom).map { (x, y) -> Triple(zoom, x, y) }
    }
    /** An estimate: Terrarium tiles vary in size with the ground they show (see [FarView.ESTIMATED_SOURCE_BYTES]). */
    val downloadBytes: Long get() = sources.size * FarView.ESTIMATED_SOURCE_BYTES
    val exactSize: Boolean get() = false
}

/** How one distant 1° tile is fetched (Terrarium [zoom]) and stored (posts every [postingArcSec] seconds). */
data class TileDetail(val zoom: Int, val postingArcSec: Int) {
    init { require(postingArcSec > 0 && 3600 % postingArcSec == 0 && zoom in 0..15) }
    val bytes: Long get() = HgtTerrain.gridBytes(postingArcSec)
}

/**
 * Detail that matches what can be resolved. A sample spacing s at distance d subtends s/d; once that is under one pixel
 * of the skyline, finer terrain can't change what is drawn. So the spacing of a distant tile is the coarsest whole
 * number of seconds, dividing a degree, whose north–south length (the longer side of a cell) is at most d × [PIXEL_RAD],
 * where d is the nearest distance at which the tile may show. It is never finer than 3″, the finest a far view stores:
 * closer than that is the hiking area's own 1″ terrain.
 *
 * The Terrarium zoom is then the coarsest whose pixels are no larger than one post: pixels are 2πR_merc·cos φ / (256 · 2^z)
 * across, posts p″ are p × 30.9 m · cos φ wide, so the latitude cancels and z = ⌈log₂(2πR_merc / (256 · 30.9 m · p))⌉.
 */
object FarDetail {
    /** The skyline's default field of view (PanoramaState.fov and SimpleZoom's reference): its widest usual zoom. */
    const val DEFAULT_FOV_DEG = 100.0
    /** Long side of a 1080 × 2400 ("FHD+") panel, the most common phone screen, which the skyline fills in landscape. */
    const val REFERENCE_WIDTH_PX = 2400.0
    /** Angle of one skyline pixel at the default zoom: 100° / 2400 px ≈ 0.042° (7.3 × 10⁻⁴ rad). */
    val PIXEL_RAD: Double = toRadians(DEFAULT_FOV_DEG / REFERENCE_WIDTH_PX)
    /** Finest spacing a far view stores. */
    const val FINEST_ARC_SEC = 3
    /** Ground length of one arc-second of latitude. */
    val ARC_SECOND_M: Double = Geography.EARTH_RADIUS_M * toRadians(1.0 / 3600)
    /** Spacings that divide a degree into whole posts, up to the 1/8° cells of the relief table. */
    val POSTINGS: List<Int> = (FINEST_ARC_SEC..450).filter { 3600 % it == 0 }

    fun postingArcSec(distanceM: Double, pixelRad: Double = PIXEL_RAD): Int =
        POSTINGS.lastOrNull { it * ARC_SECOND_M <= distanceM * pixelRad } ?: FINEST_ARC_SEC

    fun zoom(postingArcSec: Int): Int =
        ceil(log2(Terrarium.EQUATOR_M / (Terrarium.TILE_PX * ARC_SECOND_M * postingArcSec))).toInt().coerceIn(0, 15)

    fun forDistance(distanceM: Double, pixelRad: Double = PIXEL_RAD): TileDetail =
        postingArcSec(distanceM, pixelRad).let { TileDetail(zoom(it), it) }
}

object FarView {
    /** Ring radius around the area's viewpoints, used only when the relief table is unavailable ([plan] without a reach). */
    const val RADIUS_M = 120_000.0
    /** Typical compressed 1″ mountain tile (catalogue median is 13 to 19 MB). */
    const val ESTIMATED_DOWNLOAD_BYTES = 16L * 1_048_576
    /**
     * Mean size of a Terrarium tile, measured over the 3,186 tiles of the far-view plans from Mussoorie and Gornergrat
     * (94 kB; 50 kB a tile over the Garhwal foothills, 127 kB over the Alps).
     */
    const val ESTIMATED_SOURCE_BYTES = 94L * 1024
    /**
     * Safeguard in work, not distance: a pack manifest holds at most 250 files (RegionStore.parse); with peaks.json and
     * attribution.txt that leaves this many tiles. Only a view from a very high summit over a vast range needs more, and
     * then the nearest are kept.
     */
    const val MAX_TILES = 248

    /** Every 1° tile touched by [observer] widened by [radiusM]: the same coverage rule the store applies to areas. */
    fun tilesAround(observer: GeoBounds, radiusM: Double): List<String> {
        val angular = toDegrees(radiusM / Geography.EARTH_RADIUS_M) + 1.0 / 3600
        val margin = angular / cos(toRadians(max(abs(observer.south), abs(observer.north)) + angular))
        // Elevation sources end at 60° N and 56° S; a ring is clipped there rather than refused.
        val lats = floor(observer.south - angular).toInt().coerceAtLeast(-56)..floor(observer.north + angular).toInt().coerceAtMost(59)
        val lons = floor(observer.west - margin).toInt().coerceAtLeast(-180)..floor(observer.east + margin).toInt().coerceAtMost(179)
        return lats.flatMap { lat -> lons.map { lon -> HgtTerrain.tileName(lat, lon) } }
    }

    /**
     * Distant tiles for [area] that no pack in [installed] holds (at any resolution); null when nothing is missing.
     * With [reach] (what may be seen from a spot, see [ViewReach]) only those tiles are planned, nearest first, each at
     * the detail its nearest visible distance can resolve, and the view reaches as far as the farthest ground that may
     * show. Without it, every tile of a [RADIUS_M] ring. [catalog] is no longer needed (distant tiles come from
     * Terrarium, which the catalogue doesn't pin) and is kept so existing callers compile.
     */
    @Suppress("UNUSED_PARAMETER")
    fun plan(area: RegionPack, installed: List<RegionPack>, catalog: List<CatalogRegion>, reach: ViewReachResult? = null,
             pixelRad: Double = FarDetail.PIXEL_RAD): FarViewPlan? {
        require(area.kind == PackKind.AREA)
        val held = installed.flatMap { pack -> pack.files.map { it.path } }.toSet()
        val wanted = reach?.tiles?.entries?.sortedBy { it.value }?.map { it.key } ?: tilesAround(area.observerBounds, RADIUS_M)
        val tiles = wanted.filter { "terrain/$it" !in held }.take(MAX_TILES)
        if (tiles.isEmpty()) return null
        val radius = reach?.reachM?.coerceAtLeast(area.radiusM) ?: RADIUS_M
        val nearest = reach?.tiles?.let { seen -> tiles.associateWith { seen.getValue(it) } }
        return forTiles(area, tiles, catalog, radius, nearest, pixelRad)
    }

    /**
     * A far-view plan for exactly [tiles] (chosen on the coverage map, or the missing part of a ring). Far peaks are
     * searched within [radiusM] of the area's viewpoints, clipped to the tiles' bounding box. [nearestM] gives, per tile,
     * the nearest distance at which it may show (from [ViewReach]); without it, the tile's nearest point to the area's
     * viewpoints, which can only ask for more detail.
     */
    @Suppress("UNUSED_PARAMETER")
    fun forTiles(area: RegionPack, tiles: List<String>, catalog: List<CatalogRegion>, radiusM: Double = RADIUS_M,
                 nearestM: Map<String, Double>? = null, pixelRad: Double = FarDetail.PIXEL_RAD): FarViewPlan {
        require(area.kind == PackKind.AREA && tiles.isNotEmpty())
        val corners = tiles.map { tileCorner(it) }
        val terrain = GeoBounds(corners.minOf { it.first }.toDouble(), corners.minOf { it.second }.toDouble(),
            corners.maxOf { it.first } + 1.0, corners.maxOf { it.second } + 1.0)
        val angular = toDegrees(radiusM / Geography.EARTH_RADIUS_M)
        val margin = angular / cos(toRadians(max(abs(area.observerBounds.south), abs(area.observerBounds.north)) + angular))
        val observer = area.observerBounds
        val south = max(observer.south - angular, terrain.south); val west = max(observer.west - margin, terrain.west)
        val north = min(observer.north + angular, terrain.north); val east = min(observer.east + margin, terrain.east)
        // Tiles that only graze the radius leave no overlap; search their own box rather than none.
        val search = if (south <= north && west <= east) GeoBounds(south, west, north, east) else terrain
        val detail = tiles.associateWith { tile ->
            FarDetail.forDistance(nearestM?.get(tile) ?: nearestDistance(observer, tile), pixelRad)
        }
        return FarViewPlan(area, area.name, terrain, search, tiles, detail, radiusM)
    }

    /** Shortest distance from [observer] to the 1° [tile] (0 when they overlap). */
    internal fun nearestDistance(observer: GeoBounds, tile: String): Double {
        val (lat, lon) = tileCorner(tile)
        val from = GeoPoint((lat + .5).coerceIn(observer.south, observer.north), (lon + .5).coerceIn(observer.west, observer.east))
        val to = GeoPoint(from.latitude.coerceIn(lat.toDouble(), lat + 1.0), from.longitude.coerceIn(lon.toDouble(), lon + 1.0))
        return Geography.distance(from, to)
    }

    /** South-west corner (latitude, longitude) of a tile named like N30E079.hgt. */
    fun tileCorner(name: String): Pair<Int, Int> {
        val (ns, lat, ew, lon) = Regex("([NS])(\\d{2})([EW])(\\d{3})\\.hgt").matchEntire(name)?.destructured ?: throw IllegalArgumentException("Invalid tile name")
        return lat.toInt() * (if (ns == "S") -1 else 1) to lon.toInt() * (if (ew == "W") -1 else 1)
    }
}

/**
 * 1 arc-second HGT ([input], 3601 rows of 3601 big-endian samples) to 3 arc-second ([output], 1201 × 1201): every third
 * sample, so both grids share their posts and the tile's edges. Far terrain needs no 30 m detail, and keeping the true
 * height at each post (rather than averaging) does not flatten distant summits. A void post takes the mean of the valid
 * 1″ samples around it, if any. Fails unless the input is exactly one 1″ tile.
 */
internal fun downsampleHgt(input: BufferedSource, output: BufferedSink, checkpoint: () -> Unit = {}) {
    val row = 3601 * 2
    var previous: ByteArray? = null
    val centre = ByteArray(row)
    var next: ByteArray? = ByteArray(row)
    fun read(into: ByteArray) = try { input.readFully(into) } catch (_: EOFException) { throw IllegalArgumentException("Incomplete elevation tile") }
    fun value(bytes: ByteArray, column: Int) = (((bytes[column * 2].toInt() and 255) shl 8) or (bytes[column * 2 + 1].toInt() and 255)).toShort()
    read(centre); read(next!!)
    val out = ByteArray(1201 * 2)
    for (r in 0..1200) {
        checkpoint()
        if (r > 0) {
            previous = (previous ?: ByteArray(row)).also(::read)
            read(centre)
            next = next?.takeIf { 3 * r + 1 <= 3600 }?.also(::read)
        }
        for (c in 0..1200) {
            var v = value(centre, 3 * c)
            if (v == VOID) {
                var sum = 0; var count = 0
                for (line in listOf(previous, centre, next)) {
                    if (line == null) continue
                    for (x in max(0, 3 * c - 1)..min(3600, 3 * c + 1)) {
                        val sample = value(line, x)
                        if (sample != VOID) { sum += sample; count++ }
                    }
                }
                if (count > 0) v = (sum.toDouble() / count).roundToInt().toShort()
            }
            out[c * 2] = (v.toInt() shr 8).toByte(); out[c * 2 + 1] = v.toByte()
        }
        output.write(out)
    }
    require(input.exhausted()) { "Elevation tile is larger than expected" }
    output.flush()
}

private const val VOID: Short = Short.MIN_VALUE
