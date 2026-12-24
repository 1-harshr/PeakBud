package com.harsh.peakbud.core

import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.data.download.RegionDownloader
import com.harsh.peakbud.data.regions.AreaInstaller
import com.harsh.peakbud.data.regions.CatalogInstaller
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.data.regions.RegionCatalog
import com.harsh.peakbud.data.regions.RegionStore
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.platform.JvmHttpConnector
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import okio.Path.Companion.toOkioPath
import okio.buffer
import okio.source

/* java.io adapters so the JVM tests keep using temp Files, streams and fake HttpURLConnections. */

fun RegionStore(root: File) = RegionStore(root.toOkioPath())
fun HgtTerrain(directory: File, bounds: GeoBounds) = HgtTerrain(directory.toOkioPath(), bounds)
fun RegionDownloader(directory: File, connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }) =
    RegionDownloader(directory.toOkioPath(), JvmHttpConnector(connect = connect))
fun CatalogInstaller(workRoot: File, store: RegionStore, downloader: RegionDownloader, openAsset: (String) -> InputStream) =
    CatalogInstaller(workRoot.toOkioPath(), store, downloader) { openAsset(it).source().buffer() }
fun AreaInstaller(workRoot: File, store: RegionStore, downloader: RegionDownloader, fetchText: (String, Int, () -> Unit) -> String) =
    AreaInstaller(workRoot.toOkioPath(), store, downloader, fetchText)
fun loadCatalog(openAsset: (String) -> InputStream): List<CatalogRegion> = RegionCatalog.load { openAsset(it).source().buffer() }

/** Shipped region assets, from the repository root or the shared module directory. */
val sharedAssets: File get() = listOf(File("assets"), File("shared/assets")).first { it.isDirectory }

/**
 * Installs a region ZIP (manifest.json plus the files it lists), the archive format earlier builds accepted. Kept for
 * tests: the app now downloads catalogue files straight into staging.
 */
fun RegionStore.install(stream: InputStream, checkpoint: () -> Unit = {}, progress: (com.harsh.peakbud.data.regions.InstallProgress) -> Unit = {}): com.harsh.peakbud.data.regions.RegionPack {
    val archive = File.createTempFile("peakbud-region", ".zip")
    try {
        progress(com.harsh.peakbud.data.regions.InstallProgress(com.harsh.peakbud.data.regions.InstallStage.SAVE))
        archive.outputStream().use { output ->
            val buffer = ByteArray(65536); var total = 0L
            while (true) { checkpoint(); val n = stream.read(buffer); if (n < 0) break; total += n; require(total <= RegionStore.MAX_BYTES); output.write(buffer, 0, n) }
        }
        java.util.zip.ZipFile(archive).use { zip ->
            val entries = zip.entries().asSequence().toList()
            require(entries.size <= 256) { "Too many files in region archive" }
            require(entries.map { it.name }.distinct().size == entries.size) { "Duplicate archive paths" }
            val metadata = zip.getEntry("manifest.json") ?: error("Archive needs manifest.json at its root")
            require(metadata.size <= 1_048_576)
            val text = zip.getInputStream(metadata).use { it.readBytes().toString(Charsets.UTF_8) }
            return installPrepared(text, checkpoint, progress) { staging, pack ->
                val expected = pack.files.associateBy { it.path }
                require(entries.all { it.isDirectory || it.name == "manifest.json" || it.name in expected }) { "Archive contains unlisted files" }
                pack.files.forEach { file ->
                    checkpoint()
                    val entry = zip.getEntry(file.path) ?: error("Missing ${file.path}")
                    require(!entry.isDirectory && entry.size == file.size) { "Size mismatch: ${file.path}" }
                    val target = staging.resolve(file.path).toFile()
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
                }
            }
        }
    } finally { archive.delete() }
}

/**
 * A 256 × 256 Terrarium PNG (R·256 + G + B/256 − 32768 m) written by the JDK's own encoder, which picks scanline filters
 * adaptively, so decoding it exercises them. [alpha] writes RGBA instead of RGB.
 */
fun terrariumPng(alpha: Boolean = false, height: (x: Int, y: Int) -> Double): ByteArray {
    val image = java.awt.image.BufferedImage(256, 256, if (alpha) java.awt.image.BufferedImage.TYPE_INT_ARGB else java.awt.image.BufferedImage.TYPE_INT_RGB)
    for (y in 0 until 256) for (x in 0 until 256) {
        val v = Math.round((height(x, y) + 32768) * 256).toInt()
        image.setRGB(x, y, (0xFF shl 24) or v)
    }
    return java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(image, "png", it) }.toByteArray()
}
