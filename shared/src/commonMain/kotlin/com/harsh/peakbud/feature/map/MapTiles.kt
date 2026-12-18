package com.harsh.peakbud.feature.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.harsh.peakbud.data.terrain.LruCache
import com.harsh.peakbud.platform.*
import com.harsh.peakbud.ui.text.Str
import kotlinx.coroutines.*
import okio.Buffer
import okio.Path
import okio.use
import org.jetbrains.compose.resources.decodeToImageBitmap

/**
 * The base map's raster source, the one place to change it. OpenTopoMap follows the OpenStreetMap tile usage policy:
 * an honest User-Agent, no bulk prefetching, only tiles on screen, and at most two connections at a time.
 */
object MapSource {
    const val URL_TEMPLATE = "https://{s}.tile.opentopomap.org/{z}/{x}/{y}.png"
    const val SUBDOMAINS = "abc"
    const val MAX_ZOOM = 17
    const val CONNECTIONS = 2
    /** Shown on the map whenever its tiles are. */
    val attribution = Str.map_attribution
    fun url(key: TileKey): String = URL_TEMPLATE
        .replace("{s}", SUBDOMAINS[(key.x + key.y).mod(SUBDOMAINS.length)].toString())
        .replace("{z}", key.z.toString()).replace("{x}", key.x.toString()).replace("{y}", key.y.toString())
    fun userAgent(appVersion: String?): String = "PeakBud/${appVersion ?: "1.0"} (terrain coverage map)"
}

/** Bytes read from [DiskTileCache]; [fresh] false once older than its maximum age, so it is shown and fetched again. */
class CachedTile(val bytes: ByteArray, val fresh: Boolean)

/**
 * Map tiles on disk, at most [maxBytes], least recently used dropped first. The order is kept in memory for this run and
 * rebuilt from file times at start. Tiles past [maxAgeMs] are still served (offline beats blank) but marked stale.
 */
class DiskTileCache(private val directory: Path, private val maxBytes: Long, private val maxAgeMs: Long = 30L * 86_400_000,
                    private val now: () -> Long = ::currentTimeMillis) {
    private val lock = Lock()
    private val entries = LinkedHashMap<String, Long>()
    private var loaded = false
    var totalBytes = 0L
        private set

    private fun load() {
        if (loaded) return
        loaded = true
        directory.mkdirs()
        directory.listFiles().orEmpty().filter { it.name.endsWith(".png") }
            .map { it to (fileSystem.metadataOrNull(it)?.lastModifiedAtMillis ?: 0L) }.sortedBy { it.second }
            .forEach { (file, _) -> entries[file.name] = file.length(); totalBytes += file.length() }
        // Stray partial writes from a killed process.
        directory.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
        trim()
    }

    private fun name(key: TileKey) = "${key.z}-${key.x}-${key.y}.png"

    fun get(key: TileKey): CachedTile? = lock.withLock {
        load()
        val name = name(key)
        val size = entries.remove(name) ?: return@withLock null
        val file = directory.resolve(name)
        val bytes = runCatching { file.readBytes() }.getOrNull()
        if (bytes == null) { totalBytes -= size; return@withLock null }
        entries[name] = size
        val modified = fileSystem.metadataOrNull(file)?.lastModifiedAtMillis ?: 0L
        CachedTile(bytes, now() - modified <= maxAgeMs)
    }

    fun put(key: TileKey, bytes: ByteArray) = lock.withLock {
        load()
        if (bytes.size > maxBytes) return@withLock
        val name = name(key)
        val temporary = directory.resolve("$name.tmp")
        val written = runCatching { temporary.writeBytes(bytes); temporary.renameTo(directory.resolve(name)) }.getOrDefault(false)
        if (!written) { temporary.delete(); return@withLock }
        entries.remove(name)?.let { totalBytes -= it }
        entries[name] = bytes.size.toLong()
        totalBytes += bytes.size
        trim()
    }

    fun contains(key: TileKey): Boolean = lock.withLock { load(); name(key) in entries }

    private fun trim() {
        while (totalBytes > maxBytes && entries.isNotEmpty()) {
            val eldest = entries.keys.first()
            totalBytes -= entries.remove(eldest) ?: 0L
            directory.resolve(eldest).delete()
        }
    }
}

/**
 * Loads base-map tiles for the screen: memory, then disk, then the network, off the main thread. Only tiles asked for by
 * the latest [request] are fetched; ones scrolled away while queued are dropped. A failed tile waits [retryMs] before it
 * is tried again, so an offline map does not hammer the server when it comes back.
 */
class MapTiles(private val disk: DiskTileCache, private val http: HttpConnector, private val userAgent: String,
               memoryTiles: Int = 64, private val retryMs: Long = 30_000,
               private val decode: (ByteArray) -> ImageBitmap = { it.decodeToImageBitmap() }) {
    private val lock = Lock()
    private val memory = LruCache<TileKey, ImageBitmap>(memoryTiles)
    private val loading = HashSet<TileKey>()
    private val failedAt = HashMap<TileKey, Long>()
    private var wanted = emptySet<TileKey>()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(MapSource.CONNECTIONS))

    /** Bumped on the main thread when a tile arrives, so the map redraws. */
    var revision by mutableIntStateOf(0)
        private set
    /** The last network attempt failed and none has worked since. */
    var unavailable by mutableStateOf(false)
        private set

    fun cached(key: TileKey): ImageBitmap? = lock.withLock { memory[key] }

    /** The tiles now on screen, nearest the centre first. Earlier requests not in this list are abandoned. */
    fun request(keys: List<TileKey>) {
        val start = ArrayList<TileKey>()
        lock.withLock {
            wanted = keys.toSet()
            val time = monotonicMillis()
            for (key in keys) {
                if (memory[key] != null || key in loading) continue
                if (failedAt[key]?.let { time - it < retryMs } == true) continue
                loading += key
                start += key
            }
        }
        start.forEach { key -> scope.launch { load(key) } }
    }

    private suspend fun load(key: TileKey) {
        try {
            if (lock.withLock { key !in wanted }) return
            val cached = disk.get(key)
            cached?.let { tile -> runCatching { decode(tile.bytes) }.getOrNull()?.let { publish(key, it) } }
            if (cached?.fresh == true) return
            val bytes = try { fetch(key) } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { lock.withLock { failedAt[key] = monotonicMillis() }; changed(failed = true); return }
            val image = runCatching { decode(bytes) }.getOrNull() ?: run { lock.withLock { failedAt[key] = monotonicMillis() }; return }
            disk.put(key, bytes)
            publish(key, image)
            changed(failed = false)
        } finally { lock.withLock { loading -= key } }
    }

    private fun fetch(key: TileKey): ByteArray =
        http.open(MapSource.url(key), mapOf("User-Agent" to userAgent, "Accept" to "image/png,image/*"), connectTimeoutMs = 10_000, readTimeoutMs = 15_000).use { connection ->
            check(connection.responseCode == 200) { "Map tile server returned HTTP ${connection.responseCode}" }
            val buffer = Buffer()
            copyBounded(connection.body, buffer, MAX_TILE_BYTES)
            buffer.readByteArray()
        }

    private suspend fun publish(key: TileKey, image: ImageBitmap) {
        lock.withLock { memory[key] = image; failedAt.remove(key) }
        withContext(Dispatchers.Main) { revision++ }
    }

    private suspend fun changed(failed: Boolean) = withContext(Dispatchers.Main) { unavailable = failed }

    companion object {
        const val MAX_TILE_BYTES = 1_048_576L
        /** About a thousand typical tiles. */
        const val DISK_BYTES = 48L * 1_048_576
        /** One per app run, so tiles survive leaving and reopening the map. */
        val shared: MapTiles by lazy {
            MapTiles(DiskTileCache(AppGraph.services.cacheDir.resolve("map-tiles"), DISK_BYTES), platformHttp(), MapSource.userAgent(AppGraph.services.appVersion))
        }
    }
}
