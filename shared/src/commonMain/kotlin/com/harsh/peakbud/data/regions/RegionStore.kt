package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.geo.Horizon
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.platform.*
import kotlin.math.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import okio.Path
import okio.use
import kotlin.coroutines.cancellation.CancellationException

data class PackFile(val path: String, val size: Long, val sha256: String)

/**
 * AREA packs are hiking areas the user stands in. FAR packs only lend terrain and peaks to the view from the area
 * named by [RegionPack.extends]: a ring of 3 arc-second tiles that are not already installed. Never selectable.
 */
enum class PackKind { AREA, FAR }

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
    val kind: PackKind = PackKind.AREA,
    /** For a FAR pack, the id of the area it extends. */
    val extends: String? = null,
) {
    val key: String get() = directory.name
    val terrainBytes: Long get() = files.filter { it.path.endsWith(".hgt") }.sumOf { it.size }

    /**
     * Where a full view still fits inside this pack's own terrain: [bounds] inset by [radiusM]. Catalogue observer boxes
     * are drawn tight around a few trailheads (Zermatt's ends at 46.02°N, the village is at 46.0207°N), while the
     * terrain usually reaches much further, so standing a few hundred metres outside the box is fine. Null for far-view
     * packs, when the inset collapses, or when a tile inside [bounds] is missing (then only [observerBounds] is trusted).
     */
    val standingBounds: GeoBounds? by lazy {
        if (kind != PackKind.AREA) return@lazy null
        val paths = files.mapTo(HashSet()) { it.path }
        standingArea(bounds, radiusM)?.takeIf { tilesComplete(bounds) { name -> "terrain/$name" in paths } }
    }

    /** Whether the view from [point] can be worked out from this area: inside its observer box or its [standingBounds]. */
    fun canStand(point: GeoPoint): Boolean = kind == PackKind.AREA && (observerBounds.contains(point) || standingBounds?.contains(point) == true)
}

/**
 * [terrain] shrunk by [radiusM] on every side, so a circle of that radius around any point inside stays on the terrain.
 * The angular margin adds 1″ for sample rounding; the longitude margin uses the larger |latitude| of the inset box, where
 * a degree of longitude is shortest. Null when nothing is left.
 */
/** Whether [has] holds every 1° tile (by name, like N46E007.hgt) that [bounds] touches. */
internal fun tilesComplete(bounds: GeoBounds, has: (String) -> Boolean): Boolean =
    (floor(bounds.south).toInt() until ceil(bounds.north).toInt()).all { lat ->
        (floor(bounds.west).toInt() until ceil(bounds.east).toInt()).all { lon -> has(HgtTerrain.tileName(lat, lon)) }
    }

fun standingArea(terrain: GeoBounds, radiusM: Double): GeoBounds? {
    val angular = toDegrees(radiusM / Geography.EARTH_RADIUS_M) + 1.0 / 3600
    val south = terrain.south + angular; val north = terrain.north - angular
    if (south >= north) return null
    val cosLat = cos(toRadians(max(abs(south), abs(north))))
    if (cosLat <= 0) return null
    val lonMargin = angular / cosLat
    val west = terrain.west + lonMargin; val east = terrain.east - lonMargin
    if (west >= east) return null
    return GeoBounds(south, west, north, east)
}

/**
 * Terrain for one view, the active pack's own tiles plus any borrowed ones, and the packs that supplied them. [tiles] names
 * the 1° tiles (like N30E079.hgt) the view actually reads: resolved to a file and reaching within [radiusM] of the
 * viewpoint. The coverage map shows these as "in use", so it never disagrees with what Home draws.
 */
/**
 * [radiusM] is how far the view is worked out in any direction where terrain reaches (borrowed tiles can stretch it far in
 * one direction). [rangeM] is how far it reaches all the way round: the largest radius of the packs made for this spot.
 */
class ViewTerrain(val terrain: Terrain, val radiusM: Double, val packs: List<RegionPack>, val tiles: Set<String> = emptySet(),
                  val rangeM: Double = radiusM)

/** Complete, validated packs are activated by a same-filesystem directory rename. */
class RegionStore(internal val root: Path) {
    private val verifiedKeys = mutableSetOf<String>()
    private val verifiedFiles = mutableSetOf<String>()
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

    /** [verify] for just the files of [pack] a view borrows, so a big neighbouring pack costs only the tiles it lends. */
    fun verifyFiles(pack: RegionPack, paths: Collection<String>, checkpoint: () -> Unit = {}) = lock.withLock {
        require(pack.directory.canonical().parent == root.canonical())
        if (pack.key in verifiedKeys) return@withLock
        for (path in paths) {
            if ("${pack.key}/$path" in verifiedFiles) continue
            checkpoint()
            val file = pack.files.first { it.path == path }
            val target = pack.directory.resolve(file.path)
            require(target.isFile && target.length() == file.size && sha256(target, checkpoint) == file.sha256) {
                "This hiking area's files are damaged. Delete it and download it again."
            }
            verifiedFiles += "${pack.key}/$path"
        }
    }

    /**
     * Terrain for the view from [point] in [active]: its own tiles plus every tile within [maxRadiusM] that another
     * installed pack holds, read in place. Packs stay separate sealed folders; this is a lookup by tile name, not a merge.
     * The active pack's copy of a tile wins, then the finest (1″ before 3″ before coarser distant grids), so near detail
     * always wins over coarse. Each borrowed tile is checksum-verified before first use; one that fails is passed over
     * like a missing tile.
     *
     * With nothing borrowed the view is exactly the active pack's, out to its own radius. Otherwise it reaches as far as
     * the farthest borrowed tile; the engine stops each sight line where downloaded terrain ends. [maxRadiusM] defaults
     * to the farthest any ground on Earth could be seen from the ground at [point] ([Horizon.limitM]), not a fixed range.
     */
    fun viewTerrain(active: RegionPack, point: GeoPoint, packs: List<RegionPack>, maxRadiusM: Double? = null,
                    checkpoint: () -> Unit = {}): ViewTerrain {
        verify(active, checkpoint)
        val maxRadiusM = maxRadiusM ?: reachLimitM(active, point)
        val box = Geography.viewingBounds(point, maxRadiusM)
        val chosen = HashMap<String, Path>()
        val used = linkedSetOf(active)
        var reach = active.radiusM
        val others = packs.filter { it.key != active.key }
        for (lat in floor(box.south).toInt().coerceAtLeast(-90)..floor(box.north).toInt().coerceAtMost(89))
            for (lon in floor(box.west).toInt().coerceAtLeast(-180)..floor(box.east).toInt().coerceAtMost(179)) {
                val name = HgtTerrain.tileName(lat, lon)
                val path = "terrain/$name"
                if (active.files.any { it.path == path }) { chosen[name] = active.directory.resolve(path); continue }
                val source = others.mapNotNull { pack -> pack.files.firstOrNull { it.path == path }?.let { pack to it } }
                    .sortedByDescending { it.second.size }
                    .firstOrNull { (pack, _) ->
                        try { verifyFiles(pack, listOf(path), checkpoint); true }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { false }
                    } ?: continue
                chosen[name] = source.first.directory.resolve(path)
                used += source.first
                val corner = listOf(lat to lon, lat + 1 to lon, lat to lon + 1, lat + 1 to lon + 1)
                    .maxOf { (a, b) -> Geography.distance(point, GeoPoint(a.toDouble(), b.toDouble())) }
                reach = max(reach, min(maxRadiusM, corner))
            }
        val borrowed = used.size > 1
        val terrain = HgtTerrain(if (borrowed) null else active.bounds) { lat, lon -> chosen[HgtTerrain.tileName(lat, lon)] }
        val radius = if (borrowed) reach else active.radiusM
        // The search box is square; drop its corner tiles that the circle of sight never reaches.
        val tiles = chosen.keys.filterTo(HashSet()) { name ->
            val (lat, lon) = FarView.tileCorner(name)
            val nearest = GeoPoint(point.latitude.coerceIn(lat.toDouble(), lat + 1.0), point.longitude.coerceIn(lon.toDouble(), lon + 1.0))
            Geography.distance(point, nearest) <= radius
        }
        // Only packs made for this spot (it lies in their observer area, as with a far view) cover every direction to their
        // radius. A patch borrowed from a pack elsewhere reaches far in one direction only, so it never sets the range.
        // A far view made for this very area counts from any spot in it: a trek can be stood on beyond its observer area.
        val range = used.filter { it.observerBounds.contains(point) || it.kind == PackKind.FAR && it.extends == active.id }.maxOfOrNull { it.radiusM }?.coerceIn(active.radiusM, radius) ?: active.radiusM
        return ViewTerrain(terrain, radius, used.toList(), tiles, range)
    }

    /** [Horizon.limitM] from the ground at [point] in [pack] (or from the highest ground on Earth if it has none there). */
    private fun reachLimitM(pack: RegionPack, point: GeoPoint): Double {
        val ground = HgtTerrain(pack.directory.resolve("terrain"), pack.bounds).use { (it.sample(point) as? TerrainSample.Valid)?.heightM }
        return Horizon.limitM(ground ?: Horizon.HIGHEST_GROUND_M)
    }

    /**
     * The pack's peaks: its own list, plus any OpenStreetMap names saved beside it after installation ([EXTRA_PEAKS], see
     * [saveExtraPeaks]), which come first so their positions and heights win where both list a summit (mergePeaks).
     */
    fun peaks(pack: RegionPack): List<Peak> {
        val own = peakFile(pack, "peaks.json")
        val extra = pack.directory.resolve(EXTRA_PEAKS).takeIf { it.isFile }
            ?.let { runCatching { peakFile(pack, EXTRA_PEAKS) }.getOrNull() } ?: return own
        return com.harsh.peakbud.data.peaks.mergePeaks(extra, own.filter { peak -> extra.none { it.id == peak.id } })
    }

    /** Whether OpenStreetMap names were saved beside [pack] ([saveExtraPeaks]). */
    fun hasExtraPeaks(pack: RegionPack): Boolean = pack.directory.resolve(EXTRA_PEAKS).isFile

    /**
     * Saves [json] (a peak list in the peaks.json format) beside [pack] as [EXTRA_PEAKS]: names a curated area's own list
     * lacks. Not part of the pack's checked files; written to a temporary file and moved into place, so a reader sees all
     * of it or nothing.
     */
    fun saveExtraPeaks(pack: RegionPack, json: String) = lock.withLock {
        require(pack.directory.isDirectory)
        val temporary = pack.directory.resolve("$EXTRA_PEAKS.part")
        temporary.writeText(json)
        check(temporary.renameTo(pack.directory.resolve(EXTRA_PEAKS))) { "Could not save peak names" }
    }

    private fun peakFile(pack: RegionPack, name: String): List<Peak> {
        val array = parseJsonArray(pack.directory.resolve(name).readText())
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

    /** Whether an installed pack lists [record] (so [reuseTerrain] will most likely find it), without reading it. */
    fun holds(record: PackFile): Boolean = record.path.startsWith("terrain/") && installed().any { pack -> pack.files.any { it == record } }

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
        verifiedFiles.removeAll { it.startsWith("${pack.key}/") }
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
        val kind = when (obj.optString("kind", "area")) {
            "area" -> PackKind.AREA
            "far" -> PackKind.FAR
            else -> throw IllegalArgumentException("Unsupported region kind")
        }
        val extends = if (kind == PackKind.FAR) obj.getString("extends").also { require(it.matches(Regex("[a-z0-9][a-z0-9-]{0,63}"))) } else null
        val terrainBounds = bounds("terrainBounds")
        val observerBounds = bounds("observerBounds")
        // Initial pack format uses rectangular regions away from the dateline/poles.
        require(terrainBounds.west < terrainBounds.east && observerBounds.west < observerBounds.east)
        require(observerBounds.south > -55 && observerBounds.north < 59)
        val radius = obj.getDouble("radiusM")
        // No view reaches past the horizon of the highest ground on Earth seen from it ([Horizon.limitM]).
        require(radius.isFinite() && radius in 100.0..Horizon.limitM(Horizon.HIGHEST_GROUND_M))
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
            // Hiking areas need full 1″ detail; distant tiles are stored at 3″ or coarser, as far as they can be resolved.
            if (path.endsWith(".hgt")) require(if (kind == PackKind.FAR) size <= HgtTerrain.THREE_ARC_SECOND_BYTES && HgtTerrain.gridSide(size) != null
                else size == HgtTerrain.ONE_ARC_SECOND_BYTES) {
                if (kind == PackKind.FAR) "Far-view tiles must be HGT grids of 3 arc-seconds or coarser" else "Only 1 arc-second HGT tiles are supported"
            }
            PackFile(path, size, hash)
        }
        require("peaks.json" in paths && "attribution.txt" in paths && paths.any { it.endsWith(".hgt") })
        val name = obj.getString("name")
        require(name.isNotBlank() && name.length <= 100)
        fun pack() = RegionPack(directory, id, name, obj.getString("version"), terrainBounds, observerBounds,
            radius, viewpoint, view.optDouble("headingDeg", 0.0).also { require(it.isFinite()) }, obj.getString("source"), records, kind, extends)
        if (kind == PackKind.FAR) {
            // A ring has holes where other packs already hold the tiles, so there is no full-coverage rule; every tile
            // must still lie inside the declared terrain bounds.
            for (path in paths.filter { it.endsWith(".hgt") }) {
                val (lat, lon) = FarView.tileCorner(path.removePrefix("terrain/"))
                require(lat >= -56 && lat < 60 && terrainBounds.south <= lat && terrainBounds.north >= lat + 1 && terrainBounds.west <= lon && terrainBounds.east >= lon + 1) { "Far-view tile outside its bounds" }
            }
            return pack()
        }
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
        return pack()
    }

    companion object {
        const val MAX_BYTES = 4L * 1024 * 1024 * 1024
        /** OpenStreetMap peak names saved beside a curated area after it is installed ([saveExtraPeaks]). */
        const val EXTRA_PEAKS = "osm-peaks.json"
        /**
         * Kept so older callers compile: the farthest any ground could be seen from anywhere ([Horizon.limitM] from the
         * top of Everest, about 725 km). Views no longer stop at a fixed range; see [viewTerrain] and [ViewReach].
         */
        @Deprecated("Views reach as far as the horizon geometry allows; use Horizon.limitM(eyeM)", ReplaceWith("Horizon.limitM(eyeM)"))
        val FAR_VIEW_M: Double = Horizon.limitM(Horizon.HIGHEST_GROUND_M)
    }
}
