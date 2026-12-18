package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.platform.*
import kotlin.math.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import okio.Path
import okio.use

data class PackFile(val path: String, val size: Long, val sha256: String)
data class RegionPack(
    val directory: Path,
    val id: String,
    val name: String,
    val version: String,
    val bounds: GeoBounds,
    val observerBounds: GeoBounds,
    val radiusM: Double,
    val viewpoint: GeoPoint,
    val headingDeg: Double,
    val source: String,
    val files: List<PackFile>,
) { val key: String get() = directory.name }

/** Complete, validated packs are activated by a same-filesystem directory rename. */
class RegionStore(internal val root: Path) {
    private val verifiedKeys = mutableSetOf<String>()
    private val lock = Lock()
    init { check(root.isDirectory || root.mkdirs()) { "Cannot create offline region storage" } }

    /** Call once at process startup, before accepting installs. Compressed downloads remain resumable. */
    fun cleanupInterruptedInstalls() {
        val temporary = Regex("\\.[0-9a-f-]{36}\\.(staging|zip)")
        root.listFiles().orEmpty().filter { temporary.matches(it.name) }.forEach {
            check(if (it.isDirectory) it.deleteRecursively() else it.delete()) { "Could not clear interrupted installation" }
        }
    }

    fun installed(): List<RegionPack> = root.listFiles().orEmpty()
        .filter { it.isDirectory && !it.name.startsWith('.') }
        .mapNotNull { runCatching { parse(it.resolve("manifest.json").readText(), it) }.getOrNull() }
        .sortedBy { it.name }

    fun attribution(pack: RegionPack): String = pack.directory.resolve("attribution.txt").readText()

    /** Recheck bytes after process restart before cached database metadata is trusted. */
    fun verify(pack: RegionPack, checkpoint: () -> Unit = {}) = lock.withLock {
        require(pack.directory.canonical().parent == root.canonical())
        if (pack.key in verifiedKeys) return@withLock
        pack.files.forEach { file ->
            checkpoint()
            val target = pack.directory.resolve(file.path)
            require(target.isFile && target.length() == file.size && sha256(target, checkpoint) == file.sha256) {
                "This hiking area's files are damaged. Delete it and download it again."
            }
        }
        verifiedKeys += pack.key
    }

    fun peaks(pack: RegionPack): List<Peak> {
        val array = parseJsonArray(pack.directory.resolve("peaks.json").readText())
        require(array.size <= 20_000) { "Peak catalogue exceeds 20,000 records" }
        val ids = mutableSetOf<String>()
        return List(array.size) { index ->
            val obj = array.getJsonObject(index)
            val id = obj.getString("id")
            require(id.isNotBlank() && ids.add(id)) { "Duplicate or empty peak identifier" }
            val name = obj.getString("name")
            require(name.isNotBlank() && name.length <= 200)
            val height = if (obj.isNull("elevationM")) null else obj.getDouble("elevationM")
            require(height == null || height.isFinite() && height in -500.0..10_000.0)
            Peak(id, name, GeoPoint(obj.getDouble("latitude"), obj.getDouble("longitude")), height, obj.optString("source", pack.source))
        }
    }

    /** Reuse identical installed tiles without another download or a second physical copy. */
    fun reuseTerrain(record: PackFile, target: Path, checkpoint: () -> Unit): Boolean {
        require(record.path.startsWith("terrain/"))
        for (pack in installed()) {
            if (pack.files.none { it == record }) continue
            val source = pack.directory.resolve(record.path)
            if (!source.isFile || source.length() != record.size || sha256(source, checkpoint) != record.sha256) continue
            target.parent!!.mkdirs()
            if (!hardLink(source, target)) source.source().use { input -> target.sink().use { copyBounded(input, it, record.size, checkpoint) } }
            return true
        }
        return false
    }

    /** Catalogue downloads write straight into private staging; no multi-gigabyte ZIP copy. */
    @OptIn(ExperimentalUuidApi::class)
    fun installPrepared(manifest: String, checkpoint: () -> Unit = {}, progress: (InstallProgress) -> Unit = {},
                        prepare: (Path, RegionPack) -> Unit): RegionPack {
        val token = Uuid.random().toString()
        val staging = root.resolve(".$token.staging")
        try {
            val pack = parse(manifest, staging)
            require(pack.files.sumOf { it.size } <= MAX_BYTES) { "Region exceeds 4 GiB" }
            require(usableSpace(root) > pack.files.sumOf { it.size } + 16_000_000) { "Not enough space for this region" }
            check(staging.mkdir())
            prepare(staging, pack)
            pack.files.forEachIndexed { index, record ->
                checkpoint()
                progress(InstallProgress(InstallStage.CHECK_FILES, current = index + 1, total = pack.files.size))
                val file = staging.resolve(record.path)
                require(file.isFile && file.length() == record.size && sha256(file, checkpoint) == record.sha256) { "Checksum mismatch: ${record.path}" }
            }
            require(staging.resolve("attribution.txt").length() <= 1_048_576)
            require(staging.resolve("peaks.json").length() <= 8_388_608)
            peaks(pack)
            staging.resolve("manifest.json").writeText(manifest)
            checkpoint()
            val final = root.resolve("${pack.id}-$token")
            check(staging.renameTo(final)) { "Could not activate region" }
            lock.withLock { verifiedKeys += final.name }
            return pack.copy(directory = final)
        } finally { staging.deleteRecursively() }
    }

    fun delete(pack: RegionPack) = lock.withLock {
        require(pack.directory.canonical().parent == root.canonical())
        check(pack.directory.deleteRecursively()) { "Unable to delete region" }
        verifiedKeys.remove(pack.key)
        Unit
    }

    internal fun parse(text: String, directory: Path): RegionPack {
        val obj = parseJsonObject(text)
        require(obj.getInt("schemaVersion") == 1) { "Unsupported region format" }
        require(obj.getString("verticalDatum") == "EGM96" && obj.getString("horizontalCrs") == "EPSG:4326") { "Region must use WGS84 / EGM96" }
        val id = obj.getString("id")
        require(id.matches(Regex("[a-z0-9][a-z0-9-]{0,63}"))) { "Invalid region identifier" }
        fun bounds(key: String): GeoBounds = obj.getJsonObject(key).let {
            GeoBounds(it.getDouble("south"), it.getDouble("west"), it.getDouble("north"), it.getDouble("east"))
        }
        val terrainBounds = bounds("terrainBounds")
        val observerBounds = bounds("observerBounds")
        // Initial pack format uses rectangular regions away from the dateline/poles.
        require(terrainBounds.west < terrainBounds.east && observerBounds.west < observerBounds.east)
        require(observerBounds.south > -55 && observerBounds.north < 59)
        val radius = obj.getDouble("radiusM")
        require(radius.isFinite() && radius in 100.0..300_000.0)
        val view = obj.getJsonObject("viewpoint")
        val viewpoint = GeoPoint(view.getDouble("latitude"), view.getDouble("longitude"))
        require(observerBounds.contains(viewpoint))
        val files = obj.getJsonArray("files")
        require(files.size in 3..250)
        val paths = mutableSetOf<String>()
        val records = List(files.size) { i ->
            val f = files.getJsonObject(i)
            val path = f.getString("path")
            require(path.matches(Regex("(?:terrain/[NS]\\d{2}[EW]\\d{3}\\.hgt|licences/[a-zA-Z0-9_.-]+|peaks\\.json|attribution\\.txt)")) && !path.contains("..") && paths.add(path)) { "Invalid or duplicate file path" }
            val size = f.getLong("size")
            val hash = f.getString("sha256")
            require(size in 1..MAX_BYTES && hash.matches(Regex("[a-f0-9]{64}")))
            if (path.endsWith(".hgt")) require(size == 3601L * 3601 * 2) { "Only 1 arc-second HGT tiles are supported" }
            PackFile(path, size, hash)
        }
        require("peaks.json" in paths && "attribution.txt" in paths && paths.any { it.endsWith(".hgt") })
        val angular = toDegrees(radius / Geography.EARTH_RADIUS_M) + 1.0 / 3600
        val lonMargin = angular / cos(toRadians(max(abs(observerBounds.south), abs(observerBounds.north)) + angular))
        val lowLat = floor(observerBounds.south - angular).toInt()
        val highLat = floor(observerBounds.north + angular).toInt()
        val lowLon = floor(observerBounds.west - lonMargin).toInt()
        val highLon = floor(observerBounds.east + lonMargin).toInt()
        require(lowLat >= -56 && highLat < 60 && lowLon >= -180 && highLon < 180)
        require(terrainBounds.south <= lowLat && terrainBounds.north >= highLat + 1 && terrainBounds.west <= lowLon && terrainBounds.east >= highLon + 1) { "Terrain does not cover the supported viewpoints plus viewing radius" }
        for (latitude in lowLat..highLat) for (longitude in lowLon..highLon) {
            require("terrain/${HgtTerrain.tileName(latitude, longitude)}" in paths) { "A tile needed by the viewing radius is missing" }
        }
        val name = obj.getString("name")
        require(name.isNotBlank() && name.length <= 100)
        return RegionPack(directory, id, name, obj.getString("version"), terrainBounds, observerBounds,
            radius, viewpoint, view.optDouble("headingDeg", 0.0).also { require(it.isFinite()) }, obj.getString("source"), records)
    }

    companion object {
        const val MAX_BYTES = 4L * 1024 * 1024 * 1024
    }
}
