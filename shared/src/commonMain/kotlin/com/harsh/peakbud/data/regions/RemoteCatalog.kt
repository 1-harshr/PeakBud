package com.harsh.peakbud.data.regions

import com.harsh.peakbud.platform.*
import okio.Buffer
import okio.BufferedSource
import okio.Path
import okio.use

/**
 * Catalogue areas published after the app was built, such as new treks. They are static files on the project's
 * Firebase Hosting site, laid out like the bundled assets under [baseUrl]: `regions/catalog.json` in the bundled
 * catalogue's format, and `regions/<id>/peaks.json` and `attribution.txt` for each area.
 *
 * [sync] keeps a checked copy in [directory], and the app reads only that copy, so published areas also work offline.
 * Published rows pass the same checks as bundled ones: terrain only from the pinned elevation source, each manifest
 * through [validate] (the pack format's own rules), and every peak list and credit file matched against the size and
 * SHA-256 its manifest records. A bad publication changes nothing: the previous copy stays.
 */
class RemoteCatalog(
    private val directory: Path,
    /** Like "https://<project>.web.app/catalog/v1/"; null when the app was built without a Firebase config. */
    private val baseUrl: String?,
    private val validate: (manifest: String) -> Unit,
    private val http: HttpConnector = platformHttp(),
    private val now: () -> Long = ::currentTimeMillis,
) {
    private val current = directory.resolve("current")
    private val lock = Lock()
    private var cached: List<CatalogRegion>? = null

    /** The areas in the copy from the last successful [sync]; empty before the first one or if it can't be read. */
    fun regions(): List<CatalogRegion> = lock.withLock {
        cached ?: runCatching { RegionCatalog.parse(current.resolve(CATALOG).readText()) }.getOrElse { emptyList() }.also { cached = it }
    }

    /** A published area's file, by its asset path such as "regions/kudremukh-trek/peaks.json"; null for any other. */
    fun openAsset(path: String): BufferedSource? {
        val id = path.removePrefix("regions/").substringBefore('/')
        val name = path.substringAfterLast('/')
        if (path != "regions/$id/$name" || name !in FILES || regions().none { it.id == id }) return null
        return lock.withLock { current.resolve(path).takeIf { it.isFile }?.readBytes() }?.let { Buffer().write(it) }
    }

    /**
     * Fetches the publication when the copy was last checked [MAX_AGE_MS] or more ago (or [force]); true when the
     * areas changed. Blocking: call on an IO dispatcher. Throws on network or format errors.
     */
    fun sync(force: Boolean = false, checkpoint: () -> Unit = {}): Boolean {
        val base = baseUrl ?: return false
        require(base.startsWith("https://") && base.endsWith("/"))
        val checked = directory.resolve("checked")
        val last = runCatching { checked.readText().trim().toLong() }.getOrDefault(0L)
        if (!force && now() - last in 0 until MAX_AGE_MS) return false
        check(directory.isDirectory || directory.mkdirs())
        val etagFile = directory.resolve("etag")
        val etag = etagFile.takeIf { it.isFile && current.resolve(CATALOG).isFile }?.readText()?.trim()
        val response = get(base + CATALOG, etag, MAX_CATALOG_BYTES, checkpoint)
        val changed = when (response.status) {
            304 -> false
            // Nothing published (yet, or any more): drop the copy so withdrawn areas stop being offered.
            404 -> lock.withLock {
                val had = current.exists
                if (had) check(current.deleteRecursively()) { "Couldn't remove withdrawn areas" }
                cached = null
                etagFile.delete()
                had
            }
            else -> { install(base, response.body!!.decodeToString(), checkpoint); response.etag?.let(etagFile::writeText) ?: etagFile.delete(); true }
        }
        checked.writeText(now().toString())
        return changed
    }

    private fun install(base: String, text: String, checkpoint: () -> Unit) {
        val regions = RegionCatalog.parse(text)
        require(regions.size <= MAX_REGIONS) { "Too many published areas" }
        val staging = directory.resolve("staging")
        staging.deleteRecursively()
        try {
            for (region in regions) {
                checkpoint()
                validate(region.manifest)
                val records = parseJsonObject(region.manifest).getJsonArray("files").let { files ->
                    List(files.size) { files.getJsonObject(it) }.associateBy { it.getString("path") }
                }
                for (name in FILES) {
                    val record = records[name] ?: error("Manifest lacks $name")
                    val size = record.getLong("size")
                    val hash = record.getString("sha256")
                    require(size in 1..MAX_FILE_BYTES)
                    val path = "${region.assetDirectory}/$name"
                    // Unchanged files are kept rather than fetched again.
                    val kept = lock.withLock { current.resolve(path).takeIf { it.isFile && it.length() == size }?.readBytes() }
                    val bytes = kept?.takeIf { sha256(it) == hash } ?: get(base + path, null, size, checkpoint).body!!
                    require(bytes.size.toLong() == size && sha256(bytes) == hash) { "Published $name for ${region.id} doesn't match its manifest" }
                    val target = staging.resolve(path)
                    check(target.parent!!.mkdirs())
                    target.writeBytes(bytes)
                }
            }
            staging.resolve(CATALOG).also { check(it.parent!!.mkdirs()) }.writeText(text)
            lock.withLock {
                val old = directory.resolve("old")
                old.deleteRecursively()
                if (current.exists) check(current.renameTo(old)) { "Couldn't replace the published areas" }
                check(staging.renameTo(current)) { "Couldn't save the published areas" }
                old.deleteRecursively()
                cached = regions
            }
        } finally { staging.deleteRecursively() }
    }

    private class Response(val status: Int, val body: ByteArray?, val etag: String?)

    private fun get(url: String, etag: String?, limit: Long, checkpoint: () -> Unit): Response {
        val headers = buildMap {
            put("Accept-Encoding", "identity")
            if (etag != null) put("If-None-Match", etag)
        }
        http.open(url, headers, connectTimeoutMs = 15_000, readTimeoutMs = 20_000).use { connection ->
            val status = connection.responseCode
            if (status == 304 && etag != null) return Response(304, null, etag)
            if (status == 404) return Response(404, null, null)
            if (status != 200) throw com.harsh.peakbud.data.download.HttpStatusException(status)
            require(connection.header("Content-Encoding").let { it == null || it.equals("identity", true) }) { "Unsupported encoding" }
            val buffer = Buffer()
            copyBounded(connection.body, buffer, limit, checkpoint, "Published file is larger than expected")
            return Response(200, buffer.readByteArray(), connection.header("ETag"))
        }
    }

    companion object {
        const val CATALOG = "regions/catalog.json"
        val FILES = listOf("peaks.json", "attribution.txt")
        /** Checked at most this often; a check of an unchanged publication costs one small request. */
        const val MAX_AGE_MS = 6L * 60 * 60 * 1000
        const val MAX_CATALOG_BYTES = 4L * 1_048_576
        const val MAX_FILE_BYTES = 8L * 1_048_576
        const val MAX_REGIONS = 500

        /** The publication on a Firebase project's default Hosting site. */
        fun firebaseUrl(projectId: String?): String? =
            projectId?.takeIf { it.matches(Regex("[a-z0-9][a-z0-9-]{4,62}")) }?.let { "https://$it.web.app/catalog/v1/" }
    }
}
