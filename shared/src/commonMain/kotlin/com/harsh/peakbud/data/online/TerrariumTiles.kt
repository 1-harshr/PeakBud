package com.harsh.peakbud.data.online

import com.harsh.peakbud.data.terrain.LruCache
import com.harsh.peakbud.platform.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.IOException
import okio.Path

/**
 * Terrarium elevation tiles fetched on demand for online views: kept decoded in memory for the views of a session, and
 * as the original PNGs in [directory] (a cache the system may clear) so a spot seen once opens again without the network,
 * up to [maxDiskBytes] (oldest dropped first). Nothing here is a downloaded area: no pack, no manifest, no Regions entry.
 *
 * Tiles the service has none of (404/403: open ocean far from land) read as sea level and are remembered as such.
 */
class TerrariumTiles(
    private val directory: Path,
    http: HttpConnector = platformTileHttp(),
    memoryTiles: Int = MEMORY_TILES,
    private val maxDiskBytes: Long = MAX_DISK_BYTES,
) {
    private val requests = OnlineRequests(http, THREADS)
    private val lock = Lock()
    private val memory = LruCache<Long, ShortArray>(memoryTiles)
    /** Bytes received from the network in this session, for progress and telemetry. */
    @kotlin.concurrent.Volatile var receivedBytes = 0L
        private set

    /** The tile if it is in memory or on disk; never touches the network. Null when it isn't cached (or is damaged). */
    fun cached(key: Long): ShortArray? {
        lock.withLock { memory[key] }?.let { return it }
        val file = file(key)
        val absent = absentMarker(key)
        val heights = when {
            file.isFile -> runCatching { OnlineTerrain.decode(file.readBytes()) }.getOrElse { file.delete(); return null }
            absent.isFile -> OnlineTerrain.SEA
            else -> return null
        }
        lock.withLock { memory[key] = heights }
        return heights
    }

    /** The tile from memory, disk or the network; throws [IOException] when it can't be fetched. */
    suspend fun get(key: Long): ShortArray {
        cached(key)?.let { return it }
        var failure: Exception? = null
        repeat(ATTEMPTS) {
            try { return fetch(key) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: IOException) { failure = error }
        }
        throw failure ?: IOException("Terrain tile unavailable")
    }

    private suspend fun fetch(key: Long): ShortArray {
        val bytes = requests.get(TileKey.url(key), connectTimeoutMs = 10_000, readTimeoutMs = 20_000) { connection, checkpoint ->
            when (val status = connection.responseCode) {
                200 -> Buffer().also { copyBounded(connection.body, it, MAX_TILE_BYTES, checkpoint, "Terrain tile too large") }.readByteArray()
                // No tile there: open ocean. Remember it, so the next view doesn't ask again.
                403, 404 -> null
                else -> throw IOException("Terrain service returned HTTP $status")
            }
        }
        val heights = if (bytes == null) OnlineTerrain.SEA else OnlineTerrain.decode(bytes)  // decode first: never cache a bad file
        lock.withLock { receivedBytes += bytes?.size ?: 0 }
        runCatching {
            val target = if (bytes == null) absentMarker(key) else file(key)
            target.parent!!.mkdirs()
            val temporary = target.parent!!.resolve("${target.name}.part")
            if (bytes == null) temporary.writeText("") else temporary.writeBytes(bytes)
            if (!temporary.renameTo(target)) temporary.delete()
        }  // A full or read-only cache only costs a refetch next time.
        lock.withLock { memory[key] = heights }
        return heights
    }

    /**
     * Fetches [keys], [PARALLEL] at a time, and returns those that arrived. [onTile] hears each one as it lands, with the
     * number done so far. A tile that can't be fetched is left out (its ground reads coarser), unless [required], when
     * the first failure is thrown.
     */
    suspend fun getAll(keys: List<Long>, required: Boolean = false, onTile: (key: Long, done: Int) -> Unit = { _, _ -> }): Map<Long, ShortArray> =
        withContext(Dispatchers.IO) {
            val semaphore = Semaphore(PARALLEL)
            val done = AtomicCounter()
            coroutineScope {
                val load = this
                keys.map { key ->
                    async {
                        semaphore.withPermit {
                            // Cancelling reaches the tiles one by one: a permit let go of must not start one it hasn't got to.
                            load.ensureActive()
                            val heights = try { get(key) }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (error: Exception) { if (required) throw error else null }
                            onTile(key, done.increment())
                            heights?.let { key to it }
                        }
                    }
                }.awaitAll().filterNotNull().toMap()
            }
        }

    /** Drops the oldest cached files until the cache is under [maxDiskBytes]. Call on a background thread. */
    fun trim() {
        val files = ArrayList<Triple<Path, Long, Long>>()
        fun collect(path: Path) {
            path.listFiles().orEmpty().forEach { child ->
                val metadata = fileSystem.metadataOrNull(child) ?: return@forEach
                if (metadata.isDirectory) collect(child)
                else files += Triple(child, metadata.size ?: 0L, metadata.lastModifiedAtMillis ?: 0L)
            }
        }
        collect(directory)
        var total = files.sumOf { it.second }
        if (total <= maxDiskBytes) return
        for ((file, size, _) in files.sortedBy { it.third }) {
            if (total <= maxDiskBytes * 3 / 4) break
            if (file.delete()) total -= size
        }
    }

    private fun file(key: Long): Path = directory.resolve(TileKey.zoom(key).toString()).resolve(TileKey.x(key).toString()).resolve("${TileKey.y(key)}.png")
    private fun absentMarker(key: Long): Path = directory.resolve(TileKey.zoom(key).toString()).resolve(TileKey.x(key).toString()).resolve("${TileKey.y(key)}.none")

    private class AtomicCounter {
        private val lock = Lock()
        private var value = 0
        fun increment(): Int = lock.withLock { ++value }
    }

    companion object {
        /**
         * Tiles fetched at once. The bucket is in Virginia: from India each request waits about half a second for the
         * round trips alone, so throughput comes from many requests in flight (24 fetch 48 tiles in about 2.5 s where 8
         * took 7 s). S3 serves far higher rates than this.
         */
        const val PARALLEL = 24
        /** Requests at once over all loads: the ground nearby and the coarse layer load side by side. */
        private const val THREADS = 2 * PARALLEL
        private const val ATTEMPTS = 2
        /** Decoded tiles kept between views (128 kB each): 32 MB. */
        const val MEMORY_TILES = 256
        /** On-disk PNG cache. */
        const val MAX_DISK_BYTES = 300L * 1_048_576
        /** A 256 × 256 RGB PNG stored without compression is about 197 kB; anything far larger is not a terrain tile. */
        private const val MAX_TILE_BYTES = 1_048_576L
    }
}
