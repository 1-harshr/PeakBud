package com.harsh.peakbud.data.terrain

import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.platform.Lock
import com.harsh.peakbud.platform.fileSystem
import com.harsh.peakbud.platform.isFile
import com.harsh.peakbud.platform.length
import com.harsh.peakbud.platform.withLock
import kotlin.math.*
import okio.FileHandle
import okio.Path

/** HGT access with four open files, 48 MiB of height blocks and 4 MiB of read buffers.
 * Numeric tile keys and cursors for the last tile/block avoid repeated lookup and
 * string allocation on the millions of adjacent samples along sightlines.
 *
 * Tiles are square grids told apart by file length: 1 arc-second (3601 × 3601) for hiking areas, and for distant terrain
 * 3 arc-seconds (1201 × 1201) or coarser, any spacing that divides a degree into whole seconds ([gridSide]). [locate] finds the
 * file for a 1° tile, or null when no installed pack has it; that ground is missing, never flat.
 * [bounds], when given, limits coverage to one pack's rectangle.
 */
class HgtTerrain(private val bounds: GeoBounds?, private val locate: (latitude: Int, longitude: Int) -> Path?) : Terrain {
    /** One pack's terrain directory. */
    constructor(directory: Path, bounds: GeoBounds) : this(bounds, { latitude, longitude -> directory.resolve(tileName(latitude, longitude)) })
    override val datum = VerticalDatum.EGM96
    override val resolutionM = 30.0
    override val heightErrorM = 15.0 // Conservative prototype estimate, not a dataset accuracy guarantee.
    private val lock = Lock()
    private val tiles = LruCache<Int, Tile>(4) { it.close() }
    private val absent = mutableSetOf<Int>()
    private val corrupt = mutableSetOf<Int>()

    private var lastKey: Int = Int.MIN_VALUE
    private var lastTile: Tile? = null

    override fun sample(point: GeoPoint): TerrainSample = lock.withLock {
        if (bounds?.contains(point) == false) return@withLock TerrainSample.OutsideCoverage
        val latitude = floor(point.latitude).toInt().coerceAtMost(89)
        val normalizedLongitude = if (point.longitude == 180.0) -180.0 else point.longitude
        val longitude = floor(normalizedLongitude).toInt()
        // Integer-coordinate borders may be served by the neighbouring tile.
        // Keep the previous fallback order, including the ±180° seam.
        val latitudeCount = if (point.latitude == latitude.toDouble() && latitude > -90) 2 else 1
        val longitudeCount = if (normalizedLongitude == longitude.toDouble()) 2 else 1
        var invalid = false
        for (latIndex in 0 until latitudeCount) for (lonIndex in 0 until longitudeCount) {
            val lat = latitude - latIndex
            val lon = if (lonIndex == 0) longitude else if (longitude == -180) 179 else longitude - 1
            val key = (lat + 90) * 360 + lon + 180
            val tile = if (lastKey == key) lastTile else {
                if (key in corrupt) { invalid = true; continue }
                if (key in absent) continue
                tiles[key] ?: run {
                    val file = locate(lat, lon)
                    if (file == null || !file.isFile) { absent += key; null }
                    else try { Tile(file).also { tiles[key] = it } }
                    catch (_: Exception) { corrupt += key; invalid = true; null }
                }
            }
            if (tile == null) continue
            lastKey = key
            lastTile = tile
            val longitudeDelta = ((normalizedLongitude - lon) + 360) % 360
            val x = longitudeDelta * (tile.side - 1)
            val y = (lat + 1 - point.latitude) * (tile.side - 1)
            return@withLock tile.interpolate(x.coerceIn(0.0, tile.side - 1.0), y.coerceIn(0.0, tile.side - 1.0))
        }
        if (invalid) TerrainSample.NoData else TerrainSample.TileMissing
    }

    override fun close() = lock.withLock { tiles.clear(); absent.clear(); corrupt.clear(); lastKey = Int.MIN_VALUE; lastTile = null }

    private class Tile(file: Path) : AutoCloseable {
        val side = gridSide(file.length()) ?: error("Invalid HGT length: ${file.name}")
        private val input: FileHandle = fileSystem.openReadOnly(file)
        // Fetch a block's row span in one read. On Android, 128 seek/read pairs per
        // block dominated long-range panoramas even when the file was already cached.
        private val readBuffer = ByteArray(128 * side * 2)
        private val blocks = LruCache<Int, ShortArray>(384)
        private var lastBlockKey = -1
        private var lastBlock: ShortArray? = null
        private fun value(row: Int, column: Int): Short {
            val blockRow = row / 128
            val blockColumn = column / 128
            val key = blockRow * 32 + blockColumn
            val block = if (key == lastBlockKey) lastBlock!! else blocks.getOrPut(key) {
                val top = blockRow * 128
                val left = blockColumn * 128
                val width = min(128, side - left)
                val values = ShortArray(128 * 128)
                val rows = min(128, side - top)
                readFully((top.toLong() * side + left) * 2, ((rows - 1) * side + width) * 2)
                for (y in 0 until rows) {
                    for (x in 0 until width) {
                        val offset = (y * side + x) * 2
                        values[y * 128 + x] = (((readBuffer[offset].toInt() and 255) shl 8) or (readBuffer[offset + 1].toInt() and 255)).toShort()
                    }
                }
                values
            }
            lastBlockKey = key
            lastBlock = block
            return block[(row % 128) * 128 + column % 128]
        }
        private fun readFully(offset: Long, count: Int) {
            var done = 0
            while (done < count) {
                val n = input.read(offset + done, readBuffer, done, count - done)
                check(n > 0) { "Unexpected end of HGT file" }
                done += n
            }
        }
        fun interpolate(x: Double, y: Double): TerrainSample {
            val left = floor(x).toInt()
            val top = floor(y).toInt()
            val right = min(left + 1, side - 1)
            val bottom = min(top + 1, side - 1)
            val a = value(top, left); val b = value(top, right); val c = value(bottom, left); val d = value(bottom, right)
            if (a == Short.MIN_VALUE || b == Short.MIN_VALUE || c == Short.MIN_VALUE || d == Short.MIN_VALUE) return TerrainSample.NoData
            val fx = x - left
            val fy = y - top
            return TerrainSample.Valid((a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy)
        }
        override fun close() { input.close(); blocks.clear(); lastBlock = null; lastBlockKey = -1 }
    }

    companion object {
        const val ONE_ARC_SECOND_BYTES = 3601L * 3601 * 2
        const val THREE_ARC_SECOND_BYTES = 1201L * 1201 * 2
        /** Bytes of a 1° grid with posts every [postingArcSec] seconds. */
        fun gridBytes(postingArcSec: Int): Long = (3600L / postingArcSec + 1).let { it * it * 2 }
        /**
         * Side of the square grid stored in [bytes], or null unless it holds posts every whole number of seconds that
         * divides a degree, from 1″ up to the 1/8° of the bundled relief table (coarser says nothing new).
         */
        fun gridSide(bytes: Long): Int? {
            if (bytes <= 0 || bytes % 2 != 0L) return null
            val side = kotlin.math.sqrt((bytes / 2).toDouble()).roundToInt()
            if (side.toLong() * side * 2 != bytes || side < 2) return null
            val posting = 3600 / (side - 1)
            return side.takeIf { 3600 % (side - 1) == 0 && posting in 1..450 }
        }
        fun tileName(latitude: Int, longitude: Int): String =
            "${if (latitude >= 0) "N" else "S"}${abs(latitude).toString().padStart(2, '0')}" +
                "${if (longitude >= 0) "E" else "W"}${abs(longitude).toString().padStart(3, '0')}.hgt"
    }
}

/**
 * Least-recently-used map: the access-ordered LinkedHashMap of the JVM, for common code. [onEvict] runs for entries
 * pushed out by size and for those removed by [clear].
 */
internal class LruCache<K, V>(private val capacity: Int, private val onEvict: (V) -> Unit = {}) {
    private val map = LinkedHashMap<K, V>()
    operator fun get(key: K): V? {
        val value = map.remove(key) ?: return null
        map[key] = value
        return value
    }
    operator fun set(key: K, value: V) {
        map.remove(key)
        map[key] = value
        if (map.size > capacity) {
            val eldest = map.keys.first()
            map.remove(eldest)?.let(onEvict)
        }
    }
    inline fun getOrPut(key: K, create: () -> V): V = get(key) ?: create().also { set(key, it) }
    fun clear() { map.values.toList().forEach(onEvict); map.clear() }
    val size: Int get() = map.size
}
