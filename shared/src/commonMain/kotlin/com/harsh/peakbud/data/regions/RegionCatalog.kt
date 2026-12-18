package com.harsh.peakbud.data.regions

import com.harsh.peakbud.data.download.RegionDownloader
import com.harsh.peakbud.platform.*
import okio.BufferedSource
import okio.GzipSource
import okio.Path
import okio.buffer
import okio.use

data class CatalogTile(val path: String, val url: String, val downloadBytes: Long, val downloadSha256: String)
data class CatalogRegion(val id: String, val name: String, val country: String, val description: String,
                         val assetDirectory: String, val tiles: List<CatalogTile>, val manifest: String) {
    val downloadBytes get() = tiles.sumOf { it.downloadBytes }
    val installedBytes get() = tiles.size * HGT_BYTES
    val radiusKm get() = parseJsonObject(manifest).getDouble("radiusM").toInt() / 1000
    val version get() = parseJsonObject(manifest).getString("version")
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
    fun load(openAsset: (String) -> BufferedSource): List<CatalogRegion> {
        val obj = openAsset("regions/catalog.json").use { parseJsonObject(it.readUtf8()) }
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
                } }, manifest.toString())
        }.also { require(it.map { r -> r.id }.distinct().size == it.size) }
    }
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
    fun install(region: CatalogRegion, checkpoint: () -> Unit = {}, progress: (InstallProgress) -> Unit = {}): RegionPack {
        workRoot.mkdirs()
        // Cached compressed tiles plus final terrain, rather than four full terrain copies.
        require(usableSpace(workRoot) > region.installedBytes + region.downloadBytes + 32_000_000) { "Not enough space on your phone. Free up some storage and try again." }
        val pack = store.installPrepared(region.manifest, checkpoint, progress) { staging, parsed ->
            val expected = parsed.files.associateBy { it.path }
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
        region.tiles.forEach { downloader.discard(it.url) }
        return pack
    }
}
