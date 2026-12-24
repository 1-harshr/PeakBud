package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.download.RegionDownloader
import com.harsh.peakbud.platform.*
import okio.BufferedSource
import okio.GzipSource
import okio.Path
import okio.buffer
import okio.use

data class CatalogTile(val path: String, val url: String, val downloadBytes: Long, val downloadSha256: String)
/** One stop of a [Trek]: a village, camp, lake, pass or summit on the route, with its height above sea level. */
data class TrekStop(val name: String, val point: GeoPoint, val elevationM: Double)

/**
 * A catalogue area laid out along a trekking route rather than around one viewpoint: its observer bounds cover every
 * [stops] (in walking order) plus a margin, so the view works from the trailhead to the top. [area] is the state or
 * region shown with it, like "Uttarakhand" or "Khumbu, Nepal".
 */
data class Trek(val area: String, val stops: List<TrekStop>) {
    init { require(stops.size >= 2) }
    /** "Sankri → Juda ka Talab → … → Kedarkantha summit". */
    val route: String get() = stops.joinToString(" → ") { it.name }
    val highest: TrekStop get() = stops.maxBy { it.elevationM }
}

data class CatalogRegion(val id: String, val name: String, val country: String, val description: String,
                         val assetDirectory: String, val tiles: List<CatalogTile>, val manifest: String,
                         /** Set for a trek (see [Trek]); null for an area around a viewpoint. */
                         val trek: Trek? = null) {
    val downloadBytes get() = tiles.sumOf { it.downloadBytes }
    val installedBytes get() = tiles.size * HGT_BYTES
    val radiusKm get() = parseJsonObject(manifest).getDouble("radiusM").toInt() / 1000
    val version get() = parseJsonObject(manifest).getString("version")
    val viewpoint get() = parseJsonObject(manifest).getJsonObject("viewpoint").let { GeoPoint(it.getDouble("latitude"), it.getDouble("longitude")) }
    /**
     * State-wide packs (hundreds of MB) are not offered as downloads. Their pinned tiles still back "Around me" packs,
     * which fetch only the few tiles near the user. Already installed copies stay usable.
     */
    val offered get() = downloadBytes <= MAX_OFFERED_BYTES
    companion object {
        const val HGT_BYTES = 3601L * 3601 * 2
        const val MAX_OFFERED_BYTES = 120L * 1_048_576
    }
}

/** Small peak snapshots and trusted download recipes ship inside the app (APK assets, iOS app bundle). */
object RegionCatalog {
    fun load(openAsset: (String) -> BufferedSource): List<CatalogRegion> = parse(openAsset("regions/catalog.json").use { it.readUtf8() })

    /**
     * The bundled areas with [published] ones (see [RemoteCatalog]) added; a published area replaces the bundled one
     * with its id, so a route can be corrected without an app update.
     */
    fun merge(bundled: List<CatalogRegion>, published: List<CatalogRegion>): List<CatalogRegion> {
        val replaced = published.associateBy { it.id }
        return bundled.map { replaced[it.id] ?: it } + published.filter { p -> bundled.none { it.id == p.id } }
    }

    /** A catalogue file's text: {"schemaVersion": 1, "regions": [...]}; throws when any row is invalid. */
    fun parse(text: String): List<CatalogRegion> {
        val obj = parseJsonObject(text)
        require(obj.getInt("schemaVersion") == 1)
        val rows = obj.getJsonArray("regions")
        return List(rows.size) { i ->
            val row = rows.getJsonObject(i)
            val manifest = row.getJsonObject("manifest")
            val tiles = row.getJsonArray("tiles")
            val id = row.getString("id")
            require(id.matches(Regex("[a-z0-9-]+")) && manifest.getString("id") == id)
            CatalogRegion(id, manifest.getString("name"), row.getString("country"), row.getString("description"),
                row.getString("assetDirectory").also { require(it == "regions/$id") },
                List(tiles.size) { t -> tiles.getJsonObject(t).let { tile ->
                    CatalogTile(tile.getString("path").also { require(it.matches(Regex("terrain/[NS]\\d{2}[EW]\\d{3}\\.hgt"))) },
                        tile.getString("url").also { require(it.startsWith("https://s3.amazonaws.com/elevation-tiles-prod/skadi/")) },
                        tile.getLong("downloadBytes"), tile.getString("downloadSha256"))
                } }, manifest.toString(), row.optJsonObject("trek")?.let(::parseTrek))
        }.also { require(it.map { r -> r.id }.distinct().size == it.size) }
    }
}

/** A catalogue row's "trek" object: {"area": …, "stops": [{"name", "latitude", "longitude", "elevationM"}, …]}. */
internal fun parseTrek(obj: kotlinx.serialization.json.JsonObject): Trek {
    val rows = obj.getJsonArray("stops")
    require(rows.size in 2..20)
    return Trek(obj.getString("area").also { require(it.isNotBlank() && it.length <= 60) }, List(rows.size) { i ->
        val stop = rows.getJsonObject(i)
        val point = GeoPoint(stop.getDouble("latitude"), stop.getDouble("longitude"))
        require(point.latitude in -56.0..60.0 && point.longitude in -180.0..180.0)
        TrekStop(stop.getString("name").also { require(it.isNotBlank() && it.length <= 60) }, point,
            stop.getDouble("elevationM").also { require(it in -500.0..9_000.0) })
    })
}

/** Decompresses a gzip terrain tile into [output], which must come out at exactly [CatalogRegion.HGT_BYTES]. */
internal fun inflateTile(compressed: Path, output: Path, checkpoint: () -> Unit, tooLarge: String, incomplete: String) {
    GzipSource(fileSystem.source(compressed)).buffer().use { input -> output.sink().use { target ->
        val total = copyBounded(input, target, CatalogRegion.HGT_BYTES, checkpoint, tooLarge)
        require(total == CatalogRegion.HGT_BYTES) { incomplete }
    } }
}

/** Downloads only pinned catalog sources, then uses the existing validated atomic installer. */
class CatalogInstaller(private val workRoot: Path, private val store: RegionStore, private val downloader: RegionDownloader,
                       private val openAsset: (String) -> BufferedSource) {
    /** [keep]: transfers another paused download still counts on, left in place when this one finishes. */
    fun install(region: CatalogRegion, checkpoint: () -> Unit = {}, keep: (String) -> Boolean = { false }, progress: (InstallProgress) -> Unit = {}): RegionPack {
        workRoot.mkdirs()
        // Cached compressed tiles plus final terrain, rather than four full terrain copies.
        require(usableSpace(workRoot) > region.installedBytes + region.downloadBytes + 32_000_000) { "Not enough space on your phone. Free up some storage and try again." }
        val pack = store.installPrepared(region.manifest, checkpoint, progress) { staging, parsed ->
            val expected = parsed.files.associateBy { it.path }
            downloader.prefetch(region.tiles.filterNot { store.holds(expected.getValue(it.path)) }.map { it.url }, CatalogRegion.HGT_BYTES)
            region.tiles.forEachIndexed { index, tile ->
                checkpoint()
                val output = staging.resolve(tile.path)
                if (store.reuseTerrain(expected.getValue(tile.path), output, checkpoint)) {
                    progress(InstallProgress(InstallStage.REUSE_TERRAIN, current = index + 1, total = region.tiles.size))
                    return@forEachIndexed
                }
                val compressed = downloader.download(tile.url, checkpoint) { received, total ->
                    progress(InstallProgress(InstallStage.DOWNLOAD, region.name, index + 1, region.tiles.size, received, total ?: tile.downloadBytes))
                }
                progress(InstallProgress(InstallStage.CHECK_TERRAIN, current = index + 1, total = region.tiles.size))
                if (compressed.length() != tile.downloadBytes || sha256(compressed, checkpoint) != tile.downloadSha256) {
                    downloader.discard(tile.url)
                    error("The download didn't match what we expected. Please try again later.")
                }
                output.parent!!.mkdirs()
                inflateTile(compressed, output, checkpoint, "Terrain exceeds expected size", "Incomplete terrain file")
            }
            listOf("peaks.json", "attribution.txt").forEach { name ->
                checkpoint()
                val record = expected.getValue(name)
                require(record.size <= 8_388_608)
                openAsset("${region.assetDirectory}/$name").use { input -> staging.resolve(name).sink().use { out ->
                    val total = copyBounded(input, out, record.size, checkpoint)
                    require(total == record.size)
                } }
            }
            progress(InstallProgress(InstallStage.PREPARE, name = region.name))
        }
        region.tiles.map { it.url }.filterNot(keep).forEach { downloader.discard(it) }
        return pack
    }
}
