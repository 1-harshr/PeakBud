package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.data.terrain.HgtTerrain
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
 * the farthest ground that may be seen when the plan comes from [ViewReach], otherwise the ring's radius.
 */
data class FarViewPlan(val area: RegionPack, val name: String, val terrain: GeoBounds, val search: GeoBounds,
                       val tiles: List<String>, val pinned: Map<String, CatalogTile>, val reachM: Double = FarView.RADIUS_M) {
    /** Stored at 3 arc-seconds: 2.9 MB a tile instead of 26 MB. */
    val installedBytes: Long get() = tiles.size * HgtTerrain.THREE_ARC_SECOND_BYTES
    /** Skadi serves full-detail tiles only; exact where the catalogue pins a tile, an estimate otherwise. */
    val downloadBytes: Long get() = tiles.sumOf { pinned["terrain/$it"]?.downloadBytes ?: FarView.ESTIMATED_DOWNLOAD_BYTES }
    val exactSize: Boolean get() = tiles.all { "terrain/$it" in pinned }
}

object FarView {
    /** Ring radius around the area's viewpoints, used only when the relief table is unavailable ([plan] without a reach). */
    const val RADIUS_M = 120_000.0
    /** Typical compressed 1″ mountain tile (catalogue median is 13 to 19 MB). */
    const val ESTIMATED_DOWNLOAD_BYTES = 16L * 1_048_576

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
     * With [reach] (what may be seen from a spot, see [ViewReach]) only those tiles are planned, nearest first, and the
     * view reaches as far as the farthest ground that may show. Without it, every tile of a [RADIUS_M] ring.
     */
    fun plan(area: RegionPack, installed: List<RegionPack>, catalog: List<CatalogRegion>, reach: ViewReachResult? = null): FarViewPlan? {
        require(area.kind == PackKind.AREA)
        val held = installed.flatMap { pack -> pack.files.map { it.path } }.toSet()
        val wanted = reach?.tiles?.entries?.sortedBy { it.value }?.map { it.key } ?: tilesAround(area.observerBounds, RADIUS_M)
        val tiles = wanted.filter { "terrain/$it" !in held }
        if (tiles.isEmpty()) return null
        val radius = reach?.reachM?.coerceIn(10_000.0, RegionStore.FAR_VIEW_M) ?: RADIUS_M
        return forTiles(area, tiles, catalog, radius)
    }

    /**
     * A far-view plan for exactly [tiles] (chosen on the coverage map, or the missing part of a ring). Far peaks are
     * searched within [radiusM] of the area's viewpoints, clipped to the tiles' bounding box.
     */
    fun forTiles(area: RegionPack, tiles: List<String>, catalog: List<CatalogRegion>, radiusM: Double = RADIUS_M): FarViewPlan {
        require(area.kind == PackKind.AREA && tiles.isNotEmpty())
        val pinned = catalog.flatMap { it.tiles }.filter { tile -> tiles.any { tile.path == "terrain/$it" } }.associateBy { it.path }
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
        return FarViewPlan(area, area.name, terrain, search, tiles, pinned, radiusM)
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

/** Decompresses a gzip 1″ tile from [compressed] straight into a 3″ tile at [output]. */
internal fun downsampleTile(compressed: Path, output: Path, checkpoint: () -> Unit) {
    GzipSource(fileSystem.source(compressed)).buffer().use { input -> output.sink().use { downsampleHgt(input, it, checkpoint) } }
    require(output.length() == HgtTerrain.THREE_ARC_SECOND_BYTES) { "Incomplete elevation tile" }
}
