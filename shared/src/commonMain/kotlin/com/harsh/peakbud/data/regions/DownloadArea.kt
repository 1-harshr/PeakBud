package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.data.download.HttpStatusException
import com.harsh.peakbud.data.download.RegionDownloader
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.platform.*
import kotlin.math.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.ByteString.Companion.toByteString
import okio.Path
import okio.use

/** Small, user-selected downloads independent of the bundled catalogue. */
data class DownloadArea(val point: GeoPoint, val name: String, val observer: GeoBounds,
                        val terrain: GeoBounds, val search: GeoBounds, val tiles: List<String>,
                        /** Viewing radius written to the manifest; smaller for a one-tile area picked on the map far north. */
                        val radiusM: Double = RADIUS_M) {
    val installedBytes: Long get() = tiles.size * CatalogRegion.HGT_BYTES
    companion object {
        const val RADIUS_M = 30_000.0
        fun plan(point: GeoPoint, name: String): DownloadArea {
            require(name.isNotBlank() && name.length <= 100)
            val observer = GeoBounds(point.latitude - .03, point.longitude - .03, point.latitude + .03, point.longitude + .03)
            require(observer.south > -55 && observer.north < 59 && observer.west > -180 && observer.east < 180)
            val angular = toDegrees(RADIUS_M / 6371008.8) + 1.0 / 3600
            val longitude = angular / cos(toRadians(max(abs(observer.south), abs(observer.north)) + angular))
            val search = GeoBounds(observer.south - angular, observer.west - longitude, observer.north + angular, observer.east + longitude)
            val lowLat = floor(search.south).toInt(); val highLat = floor(search.north).toInt()
            val lowLon = floor(search.west).toInt(); val highLon = floor(search.east).toInt()
            require(lowLat >= -56 && highLat < 60 && lowLon >= -180 && highLon < 180)
            val tiles = (lowLat..highLat).flatMap { lat -> (lowLon..highLon).map { lon -> HgtTerrain.tileName(lat, lon) } }
            return DownloadArea(point, name, observer, GeoBounds(lowLat.toDouble(), lowLon.toDouble(), highLat + 1.0, highLon + 1.0), search, tiles)
        }
        fun tileUrl(tile: String): String {
            require(tile.matches(Regex("[NS]\\d{2}[EW]\\d{3}\\.hgt")))
            return "https://s3.amazonaws.com/elevation-tiles-prod/skadi/${tile.take(3)}/$tile.gz"
        }
    }
}

data class AreaInstallResult(val pack: RegionPack, val peakNamesAvailable: Boolean)

/** Network content is received over HTTPS, bounded and validated before atomic installation.
 * Unlike curated areas, these hashes record freshly fetched bytes, not a bundled source checksum.
 */
class AreaInstaller(
    private val workRoot: Path,
    private val store: RegionStore,
    private val downloader: RegionDownloader,
    private val fetchText: (String, Int, () -> Unit) -> String = { address, limit, checkpoint -> areaText(platformHttp(), address, limit, checkpoint) },
) {
    @OptIn(ExperimentalUuidApi::class)
    fun install(area: DownloadArea, checkpoint: () -> Unit = {}, progress: (InstallProgress) -> Unit = {}): AreaInstallResult {
        workRoot.mkdirs()
        require(usableSpace(workRoot) > area.installedBytes * 2 + 64_000_000) { "Not enough space for this area" }
        val directory = workRoot.resolve("area-${Uuid.random()}").apply { check(mkdir()) }
        try {
            checkpoint()
            progress(InstallProgress(InstallStage.PREPARE, area.name))
            val (peaks, namesAvailable) = namedPeaks(area.search, 25, checkpoint)
            val terrainCredits = terrainCredits(checkpoint)
            val credits = """${area.name}
                |User-selected offline area, Mapzen/Tilezen Skadi terrain (WGS84 / EGM96, 1 arc-second HGT).
                |Terrain: https://registry.opendata.aws/terrain-tiles/
                |Source files retrieved over HTTPS; local hashes recorded at installation (not catalogue-pinned).
                |Peak data © OpenStreetMap contributors, ODbL: https://www.openstreetmap.org/copyright
                |Named peak nodes selected from the area's bounding box; names and coordinates retained, optional metre elevations normalized.
                |OpenStreetMap peak coverage varies; missing names are not evidence that no mountains exist.
                |Peak-name service completed: $namesAvailable
                |
                |Terrain source attribution:
                |$terrainCredits
            """.trimMargin()
            directory.resolve("peaks.json").writeText(peaks.toString())
            directory.resolve("attribution.txt").writeText(credits)
            val files = ArrayList<JsonElement>()
            fun record(path: String) {
                val file = directory.resolve(path)
                files += buildJsonObject { put("path", path); put("size", file.length()); put("sha256", sha256(file, checkpoint)) }
            }
            area.tiles.forEachIndexed { index, tile ->
                checkpoint()
                val address = DownloadArea.tileUrl(tile)
                val compressed = downloader.download(address, checkpoint, maxBytes = CatalogRegion.HGT_BYTES + 65_536) { received, total ->
                    progress(InstallProgress(InstallStage.DOWNLOAD, area.name, index + 1, area.tiles.size, received, total ?: 0))
                }
                val output = directory.resolve("terrain/$tile").apply { parent!!.mkdirs() }
                try {
                    inflateTile(compressed, output, checkpoint, "Invalid elevation tile", "Incomplete elevation tile")
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (badTile: Exception) { downloader.discard(address); throw badTile }
                record("terrain/$tile")
            }
            record("peaks.json"); record("attribution.txt")
            val id = "custom-" + nameUuid("${area.point.latitude},${area.point.longitude}".encodeToByteArray())
            val manifest = buildJsonObject {
                put("schemaVersion", 1); put("id", id); put("name", area.name); put("version", "1")
                put("horizontalCrs", "EPSG:4326"); put("verticalDatum", "EGM96"); put("radiusM", area.radiusM)
                put("observerBounds", Vicinity.bounds(area.observer)); put("terrainBounds", Vicinity.bounds(area.terrain))
                put("viewpoint", buildJsonObject { put("latitude", area.point.latitude); put("longitude", area.point.longitude) })
                put("source", "Mapzen/Tilezen Skadi; OpenStreetMap contributors (ODbL)"); put("files", JsonArray(files))
            }
            val pack = store.installPrepared(manifest.toString(), checkpoint, progress) { staging, _ ->
                directory.listFiles().orEmpty().forEach { file -> check(file.renameTo(staging.resolve(file.name))) }
            }
            // Retain completed tile transfers for retry after any earlier failure, then clear them on success.
            area.tiles.forEach { runCatching { downloader.discard(DownloadArea.tileUrl(it)) } }
            return AreaInstallResult(pack, namesAvailable)
        } finally { directory.deleteRecursively() }
    }

    /** Named OpenStreetMap peaks in [box], and whether the public service answered at all. */
    private fun namedPeaks(box: GeoBounds, timeoutS: Int, checkpoint: () -> Unit): Pair<JsonArray, Boolean> {
        val query = formatUs("[out:json][timeout:%d];node[\"natural\"=\"peak\"][\"name\"](%.7f,%.7f,%.7f,%.7f);out body;", timeoutS, box.south, box.west, box.north, box.east)
        for (endpoint in listOf("https://overpass.private.coffee/api/interpreter", "https://overpass-api.de/api/interpreter")) {
            checkpoint()
            try { return parsePeaks(fetchText("$endpoint?data=${formUrlEncode(query)}", 8_388_608, checkpoint), box) to true }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Terrain remains useful when the public name service is unavailable. */ }
        }
        return JsonArray(emptyList()) to false
    }

    private fun terrainCredits(checkpoint: () -> Unit): String =
        fetchText("https://raw.githubusercontent.com/tilezen/joerd/master/docs/attribution.md", 1_000_000, checkpoint).also { require(it.isNotBlank()) }

    /**
     * Downloads the tiles of [plan] at full detail one at a time, keeps each only as a 3″ copy, and installs them with the
     * far peaks as a FAR pack. Catalogue-pinned tiles are checked against their pinned checksum before use.
     */
    @OptIn(ExperimentalUuidApi::class)
    fun installFarView(plan: FarViewPlan, checkpoint: () -> Unit = {}, progress: (InstallProgress) -> Unit = {}): AreaInstallResult {
        workRoot.mkdirs()
        require(usableSpace(workRoot) > plan.installedBytes * 2 + CatalogRegion.HGT_BYTES + 64_000_000) { "Not enough space for this area" }
        val directory = workRoot.resolve("far-${Uuid.random()}").apply { check(mkdir()) }
        try {
            checkpoint()
            progress(InstallProgress(InstallStage.PREPARE, plan.name))
            // A ring is about 250 km across; give the public service more time than for a small area.
            val (peaks, namesAvailable) = namedPeaks(plan.search, 90, checkpoint)
            val credits = """Far view around ${plan.area.name}
                |Distant terrain for the view from this hiking area, Mapzen/Tilezen Skadi (WGS84 / EGM96), downloaded at
                |1 arc-second and stored at 3 arc-seconds (every third sample) on this device.
                |Terrain: https://registry.opendata.aws/terrain-tiles/
                |Catalogue-pinned tiles were checked against their pinned checksum; others record local hashes at installation.
                |Distant tiles were chosen by what may be seen from the area, using a relief summary built from USGS GMTED2010
                |(public domain): https://www.usgs.gov/coastal-changes-and-impacts/gmted2010
                |Peak data © OpenStreetMap contributors, ODbL: https://www.openstreetmap.org/copyright
                |Peak-name service completed: $namesAvailable
                |
                |Terrain source attribution:
                |${terrainCredits(checkpoint)}
            """.trimMargin()
            directory.resolve("peaks.json").writeText(peaks.toString())
            directory.resolve("attribution.txt").writeText(credits)
            val files = ArrayList<JsonElement>()
            fun record(path: String) {
                val file = directory.resolve(path)
                files += buildJsonObject { put("path", path); put("size", file.length()); put("sha256", sha256(file, checkpoint)) }
            }
            plan.tiles.forEachIndexed { index, tile ->
                checkpoint()
                val pinned = plan.pinned["terrain/$tile"]
                val address = pinned?.url ?: DownloadArea.tileUrl(tile)
                val compressed = try {
                    downloader.download(address, checkpoint, maxBytes = CatalogRegion.HGT_BYTES + 65_536) { received, total ->
                        progress(InstallProgress(InstallStage.DOWNLOAD, plan.name, index + 1, plan.tiles.size, received, total ?: pinned?.downloadBytes ?: 0))
                    }
                } catch (missing: HttpStatusException) {
                    // Cells picked on the coverage map may have no source tile; skip them rather than fail the rest.
                    if (missing.status == 404 && pinned == null) return@forEachIndexed else throw missing
                }
                if (pinned != null && (compressed.length() != pinned.downloadBytes || sha256(compressed, checkpoint) != pinned.downloadSha256)) {
                    downloader.discard(address)
                    error("The download didn't match what we expected. Please try again later.")
                }
                val output = directory.resolve("terrain/$tile").apply { parent!!.mkdirs() }
                try { downsampleTile(compressed, output, checkpoint) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (badTile: Exception) { downloader.discard(address); throw badTile }
                // The 26 MB source is not needed once its 3″ copy exists.
                downloader.discard(address)
                record("terrain/$tile")
            }
            require(files.isNotEmpty()) { "No terrain exists for these tiles" }
            record("peaks.json"); record("attribution.txt")
            val area = plan.area
            val manifest = buildJsonObject {
                put("schemaVersion", 1); put("kind", "far"); put("extends", area.id)
                put("id", "far-" + area.id.take(60)); put("name", plan.name); put("version", "1")
                put("horizontalCrs", "EPSG:4326"); put("verticalDatum", "EGM96"); put("radiusM", plan.reachM)
                put("observerBounds", Vicinity.bounds(area.observerBounds)); put("terrainBounds", Vicinity.bounds(plan.terrain))
                put("viewpoint", buildJsonObject { put("latitude", area.viewpoint.latitude); put("longitude", area.viewpoint.longitude) })
                put("source", "Mapzen/Tilezen Skadi (3″ from 1″); OpenStreetMap contributors (ODbL)"); put("files", JsonArray(files))
            }
            val pack = store.installPrepared(manifest.toString(), checkpoint, progress) { staging, _ ->
                directory.listFiles().orEmpty().forEach { file -> check(file.renameTo(staging.resolve(file.name))) }
            }
            return AreaInstallResult(pack, namesAvailable)
        } finally { directory.deleteRecursively() }
    }

    companion object {
        fun parsePeaks(text: String, box: GeoBounds): JsonArray {
            val response = parseJsonObject(text)
            require(!response.has("remark")) { "Peak data service could not finish the request" }
            val rows = response.getJsonArray("elements")
            require(rows.size <= 20_000)
            val out = ArrayList<JsonElement>(); val seen = HashSet<Long>()
            for (i in 0 until rows.size) {
                val row = rows.getJsonObject(i)
                if (row.optString("type") != "node") continue
                val tags = row.optJsonObject("tags") ?: continue
                val name = tags.optString("name").trim().take(200)
                if (tags.optString("natural") != "peak" || name.isBlank()) continue
                val point = GeoPoint(row.getDouble("lat"), row.getDouble("lon"))
                val id = row.getLong("id")
                if (!box.contains(point) || !seen.add(id)) continue
                val elevation = tags.optString("ele").trim().removeSuffix("m").trim().toDoubleOrNull()?.takeIf { it.isFinite() && it in -500.0..10_000.0 }
                out += buildJsonObject {
                    put("id", "osm-node-$id"); put("name", name); put("latitude", point.latitude); put("longitude", point.longitude)
                    if (elevation != null) put("elevationM", elevation) else put("elevationM", JsonNull)
                    put("source", "https://www.openstreetmap.org/node/$id")
                }
            }
            return JsonArray(out)
        }

        /** Name-based (version 3, MD5) UUID: the same value java.util.UUID.nameUUIDFromBytes gives. */
        internal fun nameUuid(name: ByteArray): String {
            val hash = name.toByteString().md5().toByteArray()
            hash[6] = ((hash[6].toInt() and 0x0f) or 0x30).toByte()
            hash[8] = ((hash[8].toInt() and 0x3f) or 0x80).toByte()
            val hex = hash.toByteString().hex()
            return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
        }
    }
}

private fun areaText(http: HttpConnector, address: String, limit: Int, checkpoint: () -> Unit): String =
    http.open(address, mapOf("User-Agent" to "PeakBud/1.0 (offline terrain downloader)"), connectTimeoutMs = 15_000, readTimeoutMs = 45_000).use { connection ->
        require(connection.responseCode == 200) { "Area data service unavailable (${connection.responseCode})" }
        val output = okio.Buffer()
        copyBounded(connection.body, output, limit.toLong(), checkpoint)
        output.readUtf8()
    }
