package com.harsh.peakbud.data.online

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Peak
import com.harsh.peakbud.data.terrain.LruCache
import com.harsh.peakbud.platform.*
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer
import okio.IOException
import okio.Path

/**
 * Peak names for an online view, live from OpenStreetMap through OpenFreeMap's public map tiles (which allow use in apps,
 * without a key or a request limit); the online view names nothing else. The tiles hold more peaks the closer they are
 * zoomed, the highest first, so the detail follows the distance: every named top near the spot, the prominent ones
 * farther out, and only where ground may be seen beyond [RADIUS_M]. A tile's peaks are kept in [directory] and used for
 * [MAX_AGE_MS], or longer when the service can't be reached.
 */
class OnlinePeaks(
    private val directory: Path,
    http: HttpConnector = platformTileHttp(),
    private val now: () -> Long = ::currentTimeMillis,
    private val limitMs: Long = LIMIT_MS,
) {
    /** The peaks found; [complete] is false when some of the tiles could not be had. */
    class Found(val peaks: List<Peak>, val complete: Boolean)

    /** One view's names, near and far: once the service's address couldn't be had, none of its other tiles asks for it again. */
    class Load { internal var addressFailure: Exception? = null }

    private val requests = OnlineRequests(http, PARALLEL)
    private val lock = Lock()
    private val memory = LruCache<Long, List<Peak>>(MEMORY_TILES)
    private val addressLock = Mutex()
    private var address: String? = null
    private var addressAt = 0L

    /** Named peaks within [RADIUS_M] of [point], nearer ones in more detail. */
    suspend fun near(point: GeoPoint, load: Load = Load()): Found {
        val found = fetch(load, NEAR_LAYERS.flatMap { (zoom, radius) -> OnlinePlan.boxTiles(point, radius, zoom) })
        return Found(found.peaks.filter { Geography.distance(point, it.point) <= RADIUS_M }, found.complete)
    }

    /** The prominent named peaks on or beside the distant ground of [area]. */
    suspend fun far(area: FarNames, load: Load = Load()): Found {
        val found = fetch(load, area.tiles)
        return Found(found.peaks.filter { area.maySee(it.point) }, found.complete)
    }

    /** What of [keys] arrives within [limitMs]: a service that answers slowly or never mustn't keep people waiting for minutes. */
    private suspend fun fetch(load: Load, keys: List<Long>): Found = withContext(Dispatchers.IO) {
        val began = monotonicMillis()
        val semaphore = Semaphore(PARALLEL)
        val tiles = coroutineScope {
            keys.map { key ->
                async {
                    withTimeoutOrNull(limitMs - (monotonicMillis() - began)) {
                        semaphore.withPermit {
                            try { tile(key, load) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { null }
                        }
                    }
                }
            }.awaitAll()
        }
        // The same peak is in tiles of several zooms; the most detailed one places it best.
        val peaks = keys.zip(tiles).sortedByDescending { (key, _) -> TileKey.zoom(key) }.flatMap { (_, tile) -> tile.orEmpty() }.distinctBy { it.id }
        Found(peaks, tiles.none { it == null })
    }

    private suspend fun tile(key: Long, load: Load): List<Peak> {
        lock.withLock { memory[key] }?.let { return it }
        val file = directory.resolve("${TileKey.zoom(key)}_${TileKey.x(key)}_${TileKey.y(key)}.tsv")
        val saved = fileSystem.metadataOrNull(file)?.lastModifiedAtMillis
        val stored = if (saved == null) null else runCatching { read(file.readText()) }.getOrNull()
        val peaks = if (stored != null && now() - saved!! <= MAX_AGE_MS) stored else try { download(key, load).also { save(file, it) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { stored ?: throw error }
        lock.withLock { memory[key] = peaks }
        return peaks
    }

    private suspend fun download(key: Long, load: Load): List<Peak> {
        val url = tileAddress(load).replace("{z}", TileKey.zoom(key).toString()).replace("{x}", TileKey.x(key).toString()).replace("{y}", TileKey.y(key).toString())
        return PeakTile.parse(bytes(url), key)
    }

    /** Where this week's tiles are; the address changes with every weekly update of the map. */
    private suspend fun tileAddress(load: Load): String = addressLock.withLock {
        address?.takeIf { now() - addressAt < ADDRESS_AGE_MS }?.let { return it }
        load.addressFailure?.let { throw it }
        try {
            parseJsonObject(bytes(SOURCE).decodeToString()).getJsonArray("tiles").first().jsonPrimitive.content
                .also { require(it.startsWith("https://")); address = it; addressAt = now() }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { load.addressFailure = error; throw error }
    }

    private suspend fun bytes(url: String): ByteArray {
        var failure: Exception? = null
        repeat(ATTEMPTS) {
            try { return request(url) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure = error }
        }
        throw failure ?: IOException("Peak names unavailable")
    }

    private suspend fun request(url: String): ByteArray = requests.get(url, connectTimeoutMs = 8_000, readTimeoutMs = 12_000) { connection, checkpoint ->
        if (connection.responseCode != 200) throw IOException("Peak name service returned HTTP ${connection.responseCode}")
        Buffer().also { copyBounded(connection.body, it, MAX_BYTES, checkpoint, "Map tile too large") }.readByteArray()
    }

    private fun save(file: Path, peaks: List<Peak>) {
        runCatching {
            directory.mkdirs()
            val temporary = directory.resolve("${file.name}.part")
            temporary.writeText(peaks.joinToString("\n") { listOf(it.id, it.name, it.point.latitude, it.point.longitude, it.publishedHeightM ?: "", it.source).joinToString("\t") })
            if (!temporary.renameTo(file)) temporary.delete()
        }  // A full cache only costs a refetch next time.
    }

    private fun read(text: String): List<Peak> = text.split('\n').filter { it.isNotEmpty() }.map { line ->
        val (id, name, latitude, longitude, height) = line.split('\t')
        Peak(id, name, GeoPoint(latitude.toDouble(), longitude.toDouble()), height.toDoubleOrNull(), line.substringAfterLast('\t'))
    }

    companion object {
        /** Named tops this far from the spot are candidates; beyond it, only those on ground that may be seen. */
        const val RADIUS_M = 50_000.0
        const val MAX_AGE_MS = 30L * 24 * 3_600_000
        /** Zoom level and how far from the spot it is read: small tops matter close by. */
        private val NEAR_LAYERS = listOf(12 to 8_000.0, 11 to 25_000.0, 10 to RADIUS_M)
        private const val SOURCE = "https://tiles.openfreemap.org/planet"
        private const val ADDRESS_AGE_MS = 24L * 3_600_000
        private const val PARALLEL = 12
        private const val ATTEMPTS = 2
        /** Longest wait for the near, or the far, names; tiles that made it by then are kept, so asking again goes on from there. */
        private const val LIMIT_MS = 40_000L
        private const val MEMORY_TILES = 256
        private const val MAX_BYTES = 4L * 1_048_576
    }
}

/** Reads the named summits out of a Mapbox vector tile (protocol buffers) in the OpenMapTiles layout. */
internal object PeakTile {
    private const val LAYER = "mountain_peak"
    /** Other kinds in the layer are saddles, ridges, cliffs. */
    private val SUMMITS = setOf("peak", "volcano")

    fun parse(tile: ByteArray, key: Long): List<Peak> {
        val out = ArrayList<Peak>()
        Reader(tile).fields { field, reader -> if (field == 3) layer(reader.message(), key, out) else reader.skip() }
        return out
    }

    private fun layer(reader: Reader, key: Long, out: MutableList<Peak>) {
        var name = ""; var extent = 4096
        val keys = ArrayList<String>(); val values = ArrayList<Any?>(); val features = ArrayList<Reader>()
        reader.fields { field, r ->
            when (field) {
                1 -> name = r.text()
                2 -> features += r.message()
                3 -> keys += r.text()
                4 -> values += value(r.message())
                5 -> extent = r.varint().toInt()
                else -> r.skip()
            }
        }
        if (name != LAYER || extent <= 0) return
        for (feature in features) {
            var id = 0L; var tags: Reader? = null; var geometry: Reader? = null
            feature.fields { field, r -> when (field) { 1 -> id = r.varint(); 2 -> tags = r.message(); 4 -> geometry = r.message(); else -> r.skip() } }
            val fields = HashMap<String, Any?>()
            tags?.let { t -> while (!t.done) { val k = t.varint().toInt(); val v = t.varint().toInt(); fields[keys[k]] = values[v] } }
            if (fields["class"] !in SUMMITS) continue
            // A few summits are "named" by their height alone: that is no name.
            val title = listOf("name:en", "name:latin", "name").firstNotNullOfOrNull { (fields[it] as? String)?.trim()?.takeIf { text -> text.any(Char::isLetter) } } ?: continue
            val g = geometry ?: continue
            if (g.varint().toInt() and 7 != 1) continue  // a point starts with "move to"
            val x = zigzag(g.varint()); val y = zigzag(g.varint())
            // Tiles carry a margin of their neighbours' peaks; those come with the neighbour.
            if (x < 0 || y < 0 || x >= extent || y >= extent) continue
            val size = (1 shl TileKey.zoom(key)).toDouble()
            val longitude = (TileKey.x(key) + x.toDouble() / extent) / size * 360 - 180
            val latitude = atan(sinh(PI * (1 - 2 * (TileKey.y(key) + y.toDouble() / extent) / size))) * 180 / PI
            val height = (fields["ele"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it in -500.0..10_000.0 }
            // Ids are the OpenStreetMap node number with one digit for its kind added.
            val node = id / 10
            out += Peak("osm-node-$node", title.replace('\t', ' ').replace('\n', ' ').take(200), GeoPoint(latitude, longitude), height, "https://www.openstreetmap.org/node/$node")
        }
    }

    private fun value(reader: Reader): Any? {
        var out: Any? = null
        reader.fields { field, r ->
            when (field) {
                1 -> out = r.text()
                2 -> out = Float.fromBits(r.fixed(4).toInt())
                3 -> out = Double.fromBits(r.fixed(8))
                4, 5 -> out = r.varint()
                6 -> out = zigzag(r.varint())
                else -> r.skip()
            }
        }
        return out
    }

    private fun zigzag(value: Long): Long = (value ushr 1) xor -(value and 1)

    /** A protocol-buffer message in [data]; a damaged one throws instead of reading outside it. */
    private class Reader(private val data: ByteArray, private var at: Int = 0, private val end: Int = data.size) {
        private var wire = 0
        val done get() = at >= end

        fun fields(visit: (field: Int, reader: Reader) -> Unit) {
            while (!done) { val tag = varint().toInt(); wire = tag and 7; visit(tag ushr 3, this) }
        }

        fun varint(): Long {
            var out = 0L; var shift = 0
            while (shift < 64) {
                if (at >= end) throw IOException("Damaged map tile")
                val byte = data[at++].toInt()
                out = out or ((byte and 127).toLong() shl shift)
                if (byte and 128 == 0) return out
                shift += 7
            }
            throw IOException("Damaged map tile")
        }

        fun fixed(bytes: Int): Long {
            val from = advance(bytes); var out = 0L
            for (i in 0 until bytes) out = out or ((data[from + i].toLong() and 255) shl (8 * i))
            return out
        }

        fun message(): Reader { val length = length(); val from = advance(length); return Reader(data, from, from + length) }
        fun text(): String { val length = length(); val from = advance(length); return data.decodeToString(from, from + length) }
        fun skip() { when (wire) { 0 -> varint(); 1 -> fixed(8); 2 -> message(); 5 -> fixed(4); else -> throw IOException("Damaged map tile") } }

        private fun length(): Int = varint().let { if (it < 0 || it > end - at) throw IOException("Damaged map tile") else it.toInt() }
        private fun advance(bytes: Int): Int { if (bytes > end - at) throw IOException("Damaged map tile"); return at.also { at += bytes } }
    }
}
