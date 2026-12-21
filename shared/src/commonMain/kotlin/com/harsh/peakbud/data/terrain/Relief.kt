package com.harsh.peakbud.data.terrain

import com.harsh.peakbud.core.model.GeoPoint
import kotlin.math.floor
import okio.BufferedSource
import okio.GzipSource
import okio.buffer
import okio.use

/**
 * Coarse worldwide relief: the highest and lowest ground in every 1/8° cell (about 14 × 10 km in the Alps), for the
 * 1° tiles between 56° S and 60° N that hold land. Bundled with the app (about 1 MB) so the view from a spot can be
 * judged before any distant terrain is downloaded.
 *
 * Heights are stored in 40 m steps, the highest rounded up and the lowest rounded down, so a cell is never reported
 * lower at its top or higher at its bottom than it is. Built from USGS GMTED2010 30″ maximum and minimum statistics
 * (public domain) by tools/relief/build_relief.py.
 *
 * File (gzip): "PBRF", version 1, cells per degree (8), then a bitmap of land tiles (row by row from 56° S, west to
 * east from 180° W, least significant bit first), then for each land tile in that order 64 highest and 64 lowest
 * values, cells row by row from the tile's south-west corner. A value v means v × 40 − 500 m; 255 is sea or no data.
 */
class Relief private constructor(private val firstCell: IntArray, private val cells: ByteArray) {
    /** Highest ground in the cell holding [point], in metres; null over the sea or outside the table. */
    fun highestM(point: GeoPoint): Double? = value(point, 0)
    /** Lowest ground in the cell holding [point], in metres; null over the sea or outside the table. */
    fun lowestM(point: GeoPoint): Double? = value(point, CELLS * CELLS)
    /** Whether the 1° tile with south-west corner ([latitude], [longitude]) holds any land. */
    fun hasLand(latitude: Int, longitude: Int): Boolean = tileIndex(latitude, longitude)?.let { firstCell[it] >= 0 } == true

    /**
     * Highest ground in the cell holding [point] and the eight cells around it, in metres; null when all nine are sea.
     * A sight line sampled at least every half cell passes through or beside one of the cells this covers, so it bounds
     * every cell the line crosses between samples.
     */
    fun highestNearM(point: GeoPoint): Double? {
        val row = floor(point.latitude * CELLS).toInt()
        val column = floor((if (point.longitude >= 180.0) point.longitude - 360 else point.longitude) * CELLS).toInt()
        var best = -1
        for (dy in -1..1) for (dx in -1..1) {
            val y = row + dy
            val x = (column + dx + 180 * CELLS).mod(360 * CELLS) - 180 * CELLS
            val latitude = y.floorDiv(CELLS); val longitude = x.floorDiv(CELLS)
            val start = tileIndex(latitude, longitude)?.let { firstCell[it] }?.takeIf { it >= 0 } ?: continue
            val stored = cells[start + (y - latitude * CELLS) * CELLS + (x - longitude * CELLS)].toInt() and 255
            if (stored != SEA && stored > best) best = stored
        }
        return if (best < 0) null else best * STEP_M - BASE_M
    }

    private fun value(point: GeoPoint, offset: Int): Double? {
        val latitude = floor(point.latitude).toInt()
        val longitude = floor(if (point.longitude >= 180.0) point.longitude - 360 else point.longitude).toInt()
        val start = tileIndex(latitude, longitude)?.let { firstCell[it] }?.takeIf { it >= 0 } ?: return null
        val row = floor((point.latitude - latitude) * CELLS).toInt().coerceIn(0, CELLS - 1)
        val column = floor((point.longitude - longitude) * CELLS).toInt().coerceIn(0, CELLS - 1)
        val stored = cells[start + offset + row * CELLS + column].toInt() and 255
        return if (stored == SEA) null else stored * STEP_M - BASE_M
    }

    companion object {
        /** Where the app bundles the table, next to the region catalogue (both apps already ship that folder). */
        const val ASSET = "regions/relief.bin.gz"
        const val CELLS = 8
        const val SOUTH = -56
        const val NORTH = 60
        const val STEP_M = 40.0
        const val BASE_M = 500.0
        private const val SEA = 255
        private const val ROWS = NORTH - SOUTH
        private const val TILE_BYTES = 2 * CELLS * CELLS

        private fun tileIndex(latitude: Int, longitude: Int): Int? =
            if (latitude !in SOUTH until NORTH || longitude !in -180 until 180) null else (latitude - SOUTH) * 360 + longitude + 180

        /**
         * The bundled table via [openAsset]. The Android build tools unpack `.gz` assets and drop the suffix, so the APK
         * holds `regions/relief.bin` uncompressed; iOS and the JVM keep [ASSET] as it is.
         */
        fun load(openAsset: (String) -> BufferedSource): Relief =
            runCatching { openAsset(ASSET) }.map(::read).getOrElse { gzipped ->
                runCatching { openAsset(ASSET.removeSuffix(".gz")).use(::readRaw) }.getOrElse { throw gzipped }
            }

        /** Reads the gzip table from [compressed]. */
        fun read(compressed: BufferedSource): Relief = GzipSource(compressed).buffer().use(::readRaw)

        internal fun readRaw(source: BufferedSource): Relief {
            require(source.readUtf8(4) == "PBRF") { "Not a relief table" }
            require(source.readByte().toInt() == 1 && source.readByte().toInt() == CELLS) { "Unsupported relief table" }
            val bitmap = source.readByteArray((ROWS * 360 + 7) / 8L)
            val firstCell = IntArray(ROWS * 360) { -1 }
            var land = 0
            for (i in firstCell.indices) if ((bitmap[i / 8].toInt() shr (i % 8)) and 1 == 1) firstCell[i] = TILE_BYTES * land++
            val cells = source.readByteArray(TILE_BYTES.toLong() * land)
            require(source.exhausted()) { "Relief table is longer than expected" }
            return Relief(firstCell, cells)
        }

        /** Writes a table in the format [readRaw] reads, uncompressed; for tests. */
        internal fun encode(tiles: Map<Pair<Int, Int>, Pair<IntArray, IntArray>>): ByteArray {
            val bitmap = ByteArray((ROWS * 360 + 7) / 8)
            val ordered = tiles.entries.sortedBy { (key, _) -> tileIndex(key.first, key.second)!! }
            for ((key, _) in ordered) { val i = tileIndex(key.first, key.second)!!; bitmap[i / 8] = (bitmap[i / 8].toInt() or (1 shl (i % 8))).toByte() }
            val out = okio.Buffer().writeUtf8("PBRF").writeByte(1).writeByte(CELLS).write(bitmap)
            for ((_, value) in ordered) {
                val (high, low) = value
                require(high.size == CELLS * CELLS && low.size == CELLS * CELLS)
                high.forEach { out.writeByte(it) }; low.forEach { out.writeByte(it) }
            }
            return out.readByteArray()
        }
    }
}
