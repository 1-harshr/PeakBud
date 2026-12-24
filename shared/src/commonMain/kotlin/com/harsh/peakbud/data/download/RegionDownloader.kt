package com.harsh.peakbud.data.download

import com.harsh.peakbud.data.regions.RegionStore
import com.harsh.peakbud.platform.*
import okio.IOException
import okio.Path
import okio.use

/** The server answered, but not with the file: [status] tells "no such tile" (404) from an outage. */
class HttpStatusException(val status: Int) : IllegalArgumentException("Download server returned HTTP $status")

data class PendingDownload(val address: String, val host: String, val receivedBytes: Long, val totalBytes: Long?, val canResume: Boolean)

/** User-initiated HTTPS downloads. Strong ETags protect byte-range resumptions. */
class RegionDownloader(
    private val directory: Path,
    private val http: HttpConnector = platformHttp(),
    private val transfers: SystemTransfers? = systemTransfers(),
) {
    /** Handed to the system by [prefetch] in this run of the app. */
    private val queued = mutableSetOf<String>()

    /** Stops what [prefetch] queued and the system hasn't finished; files already here stay, for Resume. */
    fun stopQueued() {
        val transfers = transfers ?: return
        queued.forEach { address -> if (!directory.resolve("${key(address)}.zip").isFile) transfers.cancel(address) }
        queued.clear()
    }

    /**
     * Hands [addresses] to the system's background transfers (iOS), all at once, so they keep going while the app is
     * suspended; [download] then takes each one when the install gets to it. Files already here are skipped. Does
     * nothing where the app's own process keeps running in the background instead (Android).
     */
    fun prefetch(addresses: List<String>, maxBytes: Long = RegionStore.MAX_BYTES) {
        val transfers = transfers ?: return
        check(directory.isDirectory || directory.mkdirs())
        for (address in addresses.distinct()) {
            checkedUrl(address)
            val key = key(address)
            val complete = directory.resolve("$key.zip")
            if (complete.isFile) continue
            // Recorded like any transfer, so a cancelled or abandoned one is listed and cleared with the others.
            val metadata = directory.resolve("$key.properties")
            if (!metadata.isFile) metadata.writeText(PropertiesFormat.write(mapOf("address" to address, "url" to address), "PeakBud download resume metadata"))
            queued += address
            transfers.enqueue(address, complete, maxBytes)
        }
    }

    fun pending(): List<PendingDownload> = directory.listFiles().orEmpty()
        .filter { it.extension == "properties" && it.length() <= 65_536 }
        .mapNotNull { file ->
            runCatching {
                val props = PropertiesFormat.parse(file.readText())
                val address = props["address"] ?: return@runCatching null
                val url = checkedUrl(address)
                val key = key(address)
                if (file.name != "$key.properties") return@runCatching null
                val part = directory.resolve("$key.part")
                val complete = directory.resolve("$key.zip")
                val bytes = if (complete.isFile) complete.length() else part.length()
                if (bytes <= 0 || bytes > RegionStore.MAX_BYTES) return@runCatching null
                val total = props["total"]?.toLongOrNull()?.takeIf { it in bytes..RegionStore.MAX_BYTES }
                PendingDownload(address, url.host!!, bytes, total, complete.isFile || strongEtag(props["etag"]))
            }.getOrNull()
        }.sortedBy { it.host }

    fun discard(address: String) {
        checkedUrl(address)
        val key = key(address)
        listOf("part", "zip", "properties").forEach { suffix ->
            val file = directory.resolve("$key.$suffix")
            check(!file.exists || file.delete()) { "Couldn't remove the paused download." }
        }
        transfers?.cancel(address)
    }

    fun download(address: String, checkpoint: () -> Unit = {}, maxBytes: Long = RegionStore.MAX_BYTES, progress: (Long, Long?) -> Unit = { _, _ -> }): Path {
        var url = checkedUrl(address).text
        check(directory.isDirectory || directory.mkdirs())
        val key = key(address)
        val part = directory.resolve("$key.part")
        val metadata = directory.resolve("$key.properties")
        val complete = directory.resolve("$key.zip")
        if (complete.isFile) { require(complete.length() <= maxBytes); return complete }
        // Queued with the system (prefetch): wait for it. If the system lost it, fetch it here as before.
        if (transfers != null) when (val result = transfers.await(address, checkpoint, progress)) {
            TransferResult.Done -> if (complete.isFile) { require(complete.length() <= maxBytes); return complete }
            is TransferResult.Refused -> if (result.status !in 500..599) throw HttpStatusException(result.status)
            TransferResult.Stalled -> throw IOException("No connection")
            TransferResult.Unknown -> {}
        }
        val saved = if (metadata.isFile) PropertiesFormat.parse(metadata.readText()) else emptyMap()
        val savedEtag = saved["etag"]
        val resumable = part.isFile && part.length() > 0 && part.length() < maxBytes &&
            strongEtag(savedEtag)
        repeat(6) { redirectCount ->
            checkpoint()
            val offset = if (resumable && saved["url"] == url) part.length() else 0L
            val headers = buildMap {
                put("Accept-Encoding", "identity")
                if (offset > 0) {
                    put("Range", "bytes=$offset-")
                    put("If-Range", savedEtag!!)
                }
            }
            http.open(url, headers, connectTimeoutMs = 15_000, readTimeoutMs = 20_000).use { connection ->
                val status = connection.responseCode
                if (status in listOf(301, 302, 303, 307, 308)) {
                    require(redirectCount < 5) { "Too many download redirects" }
                    url = checkedUrl(resolveUrl(url, connection.header("Location") ?: error("Missing redirect destination"))).text
                    return@repeat
                }
                if (status == 416) { part.delete(); metadata.delete(); error("The paused download expired. Tap the download button to start again.") }
                if (status != 200 && status != 206) throw HttpStatusException(status)
                require(connection.header("Content-Encoding").let { it == null || it.equals("identity", true) }) { "Unsupported download encoding" }
                var start = 0L
                var expected: Long? = connection.header("Content-Length")?.toLongOrNull()?.takeIf { it >= 0 }
                if (status == 206) {
                    val range = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(connection.header("Content-Range") ?: "")
                        ?: error("Invalid resume response")
                    val (first, last, total) = range.destructured
                    start = first.toLong()
                    expected = total.toLong()
                    if (offset <= 0 || start != offset || last.toLong() < start || last.toLong() != expected - 1 || connection.header("ETag") != savedEtag) {
                        part.delete(); metadata.delete(); error("The download changed on the server. Tap the download button to start again.")
                    }
                }
                require(expected == null || expected in 1..maxBytes) { "Region download exceeds the permitted size" }
                require(usableSpace(directory) > (expected?.minus(start) ?: 16_000_000) + 16_000_000) { "Not enough space on your phone for this download." }
                val etag = connection.header("ETag")
                metadata.writeText(PropertiesFormat.write(buildMap {
                    put("address", address)
                    put("url", url)
                    if (etag != null) put("etag", etag)
                    if (expected != null) put("total", expected.toString())
                }, "PeakBud download resume metadata"))
                val limit = expected?.let { minOf(it, maxBytes) } ?: maxBytes
                val total = part.sink(append = start > 0).use { output ->
                    start + copyBounded(connection.body, output, limit - start, checkpoint, "Download exceeded expected size") { received ->
                        progress(start + received, expected)
                    }
                }
                require(expected == null || total == expected) { "Download paused. Tap Resume to continue." }
                checkpoint()
                check(part.renameTo(complete)) { "Couldn't finish the download. Tap Resume to try again." }
                return complete
            }
        }
        error("Download redirect limit reached")
    }

    companion object {
        private fun key(address: String): String = sha256(address.encodeToByteArray())
        private fun strongEtag(value: String?): Boolean = value != null && value.length >= 2 && value.startsWith('"') && value.endsWith('"')
        private fun checkedUrl(address: String): ParsedUrl = parseUrl(address).also {
            require(it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null) { "Use an HTTPS region ZIP URL without embedded credentials" }
        }
    }
}
