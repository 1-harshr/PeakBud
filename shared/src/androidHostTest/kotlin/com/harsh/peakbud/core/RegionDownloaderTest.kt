package com.harsh.peakbud.core

import com.harsh.peakbud.platform.*

import com.harsh.peakbud.data.download.RegionDownloader
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import okio.Path.Companion.toOkioPath

class RegionDownloaderTest {
    private class Response(private val status: Int, private val headers: Map<String, String>, private val bytes: ByteArray) : HttpURLConnection(URL("https://example.test/region.zip")) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderField(name: String?) = headers[name]
        override fun getInputStream() = ByteArrayInputStream(bytes)
    }
    private fun withDirectory(block: (File) -> Unit) {
        val directory = Files.createTempDirectory("peakbud-download-test").toFile()
        try { block(directory) } finally { directory.deleteRecursively() }
    }
    /** Stands in for iOS's background URLSession: "downloads" by writing the target when awaited. */
    private class FakeTransfers(val result: (String) -> TransferResult) : SystemTransfers {
        val queued = mutableMapOf<String, okio.Path>()
        val cancelled = mutableListOf<String>()
        override fun enqueue(address: String, target: okio.Path, maxBytes: Long) { queued[address] = target }
        override fun await(address: String, checkpoint: () -> Unit, progress: (Long, Long?) -> Unit): TransferResult {
            val target = queued[address] ?: return TransferResult.Unknown
            return result(address).also { if (it == TransferResult.Done) target.writeText("from the system") }
        }
        override fun cancel(address: String) { cancelled += address }
    }
    @Test fun stoppingEndsWhatTheSystemHasNotFinishedAndKeepsTheRest() = withDirectory { directory ->
        val transfers = FakeTransfers { if (it.endsWith("a.zip")) TransferResult.Done else TransferResult.Stalled }
        val downloader = RegionDownloader(directory.toOkioPath(), JvmHttpConnector { error("not asked directly") }, transfers)
        val addresses = listOf("https://example.test/a.zip", "https://example.test/b.zip", "https://example.test/c.zip")
        downloader.prefetch(addresses)
        val done = downloader.download(addresses[0])
        // No connection: an error the screen can explain, not a wait of hours.
        assertTrue(runCatching { downloader.download(addresses[1]) }.exceptionOrNull() is okio.IOException)
        downloader.stopQueued()
        assertEquals(addresses.drop(1), transfers.cancelled)
        assertEquals("from the system", done.readText())
        downloader.stopQueued()
        assertEquals("once is enough", 2, transfers.cancelled.size)
    }
    @Test fun prefetchedFilesComeFromTheSystemAndFailuresFallBackToTheApp() = withDirectory { directory ->
        var requests = 0
        val transfers = FakeTransfers { if (it.endsWith("a.zip")) TransferResult.Done else if (it.endsWith("b.zip")) TransferResult.Refused(404) else TransferResult.Unknown }
        val http = JvmHttpConnector { requests++; Response(200, mapOf("Content-Length" to "3"), "app".toByteArray()) }
        val downloader = RegionDownloader(directory.toOkioPath(), http, transfers)
        val addresses = listOf("https://example.test/a.zip", "https://example.test/b.zip", "https://example.test/c.zip")
        downloader.prefetch(addresses)
        assertEquals(addresses.toSet(), transfers.queued.keys)
        // Queued transfers are recorded like the app's own, so they can be listed and cleared.
        assertEquals(3, directory.listFiles()!!.count { it.extension == "properties" })
        assertEquals("from the system", downloader.download(addresses[0]).readText())
        assertEquals(404, runCatching { downloader.download(addresses[1]) }.exceptionOrNull().let { (it as com.harsh.peakbud.data.download.HttpStatusException).status })
        assertEquals("app", downloader.download(addresses[2]).readText())
        assertEquals(1, requests)
        // Finished files are not queued again; discarding one stops its system transfer.
        transfers.queued.clear(); downloader.prefetch(addresses)
        assertEquals(setOf(addresses[1]), transfers.queued.keys)
        downloader.discard(addresses[1])
        assertEquals(listOf(addresses[1]), transfers.cancelled)
    }
    @Test fun interruptedDownloadResumesOnlyWithMatchingStrongEtag() = withDirectory { directory ->
        var request = 0
        lateinit var resumed: Response
        val downloader = RegionDownloader(directory) {
            if (request++ == 0) Response(200, mapOf("Content-Length" to "10", "ETag" to "\"v1\""), "01234".toByteArray())
            else Response(206, mapOf("Content-Length" to "5", "Content-Range" to "bytes 5-9/10", "ETag" to "\"v1\""), "56789".toByteArray()).also { resumed = it }
        }
        assertTrue(runCatching { downloader.download("https://example.test/region.zip") }.isFailure)
        val file = downloader.download("https://example.test/region.zip")
        assertEquals("bytes=5-", resumed.getRequestProperty("Range"))
        assertEquals("\"v1\"", resumed.getRequestProperty("If-Range"))
        assertEquals("0123456789", file.readText())
    }
    @Test fun serverIgnoringRangeRestartsInsteadOfAppending() = withDirectory { directory ->
        var request = 0
        val downloader = RegionDownloader(directory) {
            if (request++ == 0) Response(200, mapOf("Content-Length" to "10", "ETag" to "\"v1\""), "01234".toByteArray())
            else Response(200, mapOf("Content-Length" to "10", "ETag" to "\"v2\""), "abcdefghij".toByteArray())
        }
        runCatching { downloader.download("https://example.test/region.zip") }
        assertEquals("abcdefghij", downloader.download("https://example.test/region.zip").readText())
    }
    @Test fun httpAndDowngradeRedirectsAreRejected() = withDirectory { directory ->
        val downloader = RegionDownloader(directory) { Response(302, mapOf("Location" to "http://example.test/plain.zip"), byteArrayOf()) }
        assertTrue(runCatching { downloader.download("http://example.test/region.zip") }.isFailure)
        assertTrue(runCatching { downloader.download("https://example.test/region.zip") }.isFailure)
    }
    @Test fun oversizedDownloadIsRejectedBeforeWritingBody() = withDirectory { directory ->
        val downloader = RegionDownloader(directory) { Response(200, mapOf("Content-Length" to "999999999"), byteArrayOf()) }
        assertTrue(runCatching { downloader.download("https://example.test/region.zip") }.isFailure)
        assertTrue(directory.listFiles().orEmpty().none { it.extension == "zip" })
    }
    @Test fun tileSpecificLimitRejectsTransfersSmallerThanTheGeneralRegionLimit() = withDirectory { directory ->
        val downloader = RegionDownloader(directory) { Response(200, mapOf("Content-Length" to "100"), byteArrayOf()) }
        assertTrue(runCatching { downloader.download("https://example.test/tile.gz", maxBytes = 50) }.isFailure)
        assertTrue(directory.listFiles().orEmpty().none { it.extension == "zip" || it.extension == "part" })
    }
    @Test fun unfinishedTransferIsDiscoverableAfterProcessRecreation() = withDirectory { directory ->
        val address = "https://example.test/region.zip"
        val initial = RegionDownloader(directory) { Response(200, mapOf("Content-Length" to "10", "ETag" to "\"v1\""), "01234".toByteArray()) }
        assertTrue(runCatching { initial.download(address) }.isFailure)
        val recovered = RegionDownloader(directory).pending().single()
        assertEquals(address, recovered.address)
        assertEquals("example.test", recovered.host)
        assertEquals(5L, recovered.receivedBytes)
        assertEquals(10L, recovered.totalBytes)
        assertTrue(recovered.canResume)
    }
    @Test fun weakEtagDoesNotOfferByteRangeResumeAfterRecreation() = withDirectory { directory ->
        val address = "https://example.test/region.zip"
        val initial = RegionDownloader(directory) { Response(200, mapOf("Content-Length" to "10", "ETag" to "W/\"v1\""), "01234".toByteArray()) }
        runCatching { initial.download(address) }
        assertFalse(RegionDownloader(directory).pending().single().canResume)
        lateinit var response: Response
        val restored = RegionDownloader(directory) { Response(200, mapOf("Content-Length" to "10", "ETag" to "W/\"v1\""), "abcdefghij".toByteArray()).also { response = it } }
        assertEquals("abcdefghij", restored.download(address).readText())
        assertNull(response.getRequestProperty("Range"))
    }
    @Test fun discardRemovesSavedBytesAndResumeMetadata() = withDirectory { directory ->
        val address = "https://example.test/region.zip"
        val downloader = RegionDownloader(directory) { Response(200, mapOf("Content-Length" to "10", "ETag" to "\"v1\""), "01234".toByteArray()) }
        runCatching { downloader.download(address) }
        assertEquals(1, downloader.pending().size)
        RegionDownloader(directory).discard(address)
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }
    @Test fun completedArchiveRemainsDiscoverableUntilInstallationFinishes() = withDirectory { directory ->
        val address = "https://example.test/region.zip"
        val downloader = RegionDownloader(directory) { Response(200, mapOf("Content-Length" to "10"), "0123456789".toByteArray()) }
        downloader.download(address)
        val recovered = RegionDownloader(directory)
        assertEquals(10L, recovered.pending().single().receivedBytes)
        recovered.discard(address)
        assertTrue(recovered.pending().isEmpty())
    }
}
