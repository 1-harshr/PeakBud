package com.harsh.peakbud.core

import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.data.download.ActiveDownload
import com.harsh.peakbud.data.download.ActiveDownloadRecord
import com.harsh.peakbud.data.download.PausedDownloads
import com.harsh.peakbud.data.regions.*
import java.nio.file.Files
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import org.junit.Assert.*
import org.junit.Test

class ActiveDownloadTest {
    private val area = DownloadArea.plan(GeoPoint(30.4891, 79.2135), "Chopta")

    private fun pack(id: String, kind: PackKind = PackKind.AREA, extends: String? = null, key: String = id) =
        RegionPack("/regions/$key".toPath(), id, id, "1", GeoBounds(30.0, 79.0, 31.0, 80.0), GeoBounds(30.4, 79.1, 30.5, 79.3), 30_000.0,
            GeoPoint(30.45, 79.2), 0.0, "test", emptyList(), kind, extends)

    @Test fun everyKindSurvivesARoundTrip() {
        val custom = area.copy(radiusM = 12_000.0)
        listOf(ActiveDownload.Region("kedarkantha", "Kedarkantha trek"), ActiveDownload.Region("kedarnath", "Kedarnath trek", withFar = true), ActiveDownload.Area(custom),
            ActiveDownload.FarView("kedarkantha-1", "Far view · Kedarkantha trek")).forEach { download ->
            assertEquals(download, ActiveDownload.decode(download.encode()))
        }
    }

    @Test fun recordsFromBeforeDistantMountainsWereKeptStillOpen() {
        assertEquals(ActiveDownload.Region("a", "A"), ActiveDownload.decode("""{"version":1,"kind":"region","id":"a","name":"A"}"""))
    }

    @Test fun pausedAreasAreRememberedByNameNotByTile() {
        val file = Files.createTempDirectory("paused").toOkioPath().resolve("paused.json")
        val paused = PausedDownloads(file)
        assertTrue(paused.read().isEmpty())
        paused.write(mapOf("kedarnath" to true, "tungnath" to false))
        assertEquals(mapOf("kedarnath" to true, "tungnath" to false), PausedDownloads(file).read())
        java.io.File(file.toString()).writeText("{broken")
        assertTrue(paused.read().isEmpty())
        // Two areas share a tile; only the one that was started is paused.
        fun region(id: String) = CatalogRegion(id, id, "India", "", "regions/$id", listOf(CatalogTile("terrain/N30E079.hgt", "https://example.test/N30E079.gz", 9, "")), "{}")
        val state = com.harsh.peakbud.feature.panorama.PanoramaState(pausedDownloads = mapOf("kedarnath" to false),
            pendingDownloads = listOf(com.harsh.peakbud.data.download.PendingDownload("https://example.test/N30E079.gz", "example.test", 5, 9, true)))
        assertTrue(state.isPaused(region("kedarnath")))
        assertFalse(state.isPaused(region("gaumukh")))
        assertFalse("nothing of it is here", state.copy(pendingDownloads = emptyList()).isPaused(region("kedarnath")))
    }

    @Test fun progressCountsTheWholeDownload() {
        fun at(stage: InstallStage, current: Int, total: Int, received: Long = 0, bytes: Long = 0) = InstallProgress(stage, "A", current, total, received, bytes).fraction
        assertEquals(0f, at(InstallStage.DOWNLOAD, 1, 4, 0, 100)!!, 0f)
        assertEquals(.375f, at(InstallStage.DOWNLOAD, 2, 4, 50, 100)!!, 1e-6f)
        assertEquals(.5f, at(InstallStage.CHECK_TERRAIN, 2, 4)!!, 0f)
        assertEquals("size unknown", .25f, at(InstallStage.DOWNLOAD, 2, 4, 50, 0)!!, 0f)
        assertNull(at(InstallStage.PREPARE, 0, 0)); assertNull(at(InstallStage.CHECK_FILES, 2, 4))
    }

    @Test fun damagedOrForeignRecordsAreDropped() {
        assertNull(ActiveDownload.decode(""))
        assertNull(ActiveDownload.decode("{not json"))
        assertNull(ActiveDownload.decode("""{"version":2,"kind":"region","id":"a","name":"A"}"""))
        assertNull(ActiveDownload.decode("""{"version":1,"kind":"rocket","id":"a","name":"A"}"""))
        assertNull(ActiveDownload.decode("""{"version":1,"kind":"region","id":"a","name":" "}"""))
        // A tile name that isn't one would point a retry at an arbitrary address.
        val bad = ActiveDownload.Area(area).encode().replace(area.tiles.first(), "../../etc/passwd")
        assertNull(ActiveDownload.decode(bad))
    }

    @Test fun aRecordForSomethingAlreadyInstalledIsStale() {
        val region = ActiveDownload.Region("kedarkantha", "Kedarkantha trek")
        assertFalse(region.isInstalled(emptyList()))
        assertTrue(region.isInstalled(listOf(pack("kedarkantha"))))
        assertFalse("a far view of it is not the area", region.isInstalled(listOf(pack("kedarkantha", PackKind.FAR))))

        val custom = ActiveDownload.Area(area)
        assertFalse(custom.isInstalled(listOf(pack("custom-other"))))
        assertTrue(custom.isInstalled(listOf(pack(area.packId))))

        val far = ActiveDownload.FarView("kedarkantha-1", "Far view")
        val base = pack("kedarkantha", key = "kedarkantha-1")
        assertFalse(far.isInstalled(listOf(base)))
        assertTrue(far.isInstalled(listOf(base, pack("far-kedarkantha", PackKind.FAR, extends = "kedarkantha"))))
        assertTrue("its area was deleted: nothing to carry on with", far.isInstalled(emptyList()))
    }

    @Test fun onlyCustomAreasHavePartialTransfersToThrowAway() {
        assertEquals(area.tiles.map(DownloadArea::tileUrl), ActiveDownload.Area(area).partialAddresses())
        assertTrue(ActiveDownload.Region("a", "A").partialAddresses().isEmpty())
    }

    @Test fun recordIsWrittenReadAndCleared() {
        val root = Files.createTempDirectory("peakbud-active").toFile()
        try {
            val record = ActiveDownloadRecord(root.resolve("nested/active-download.json").toOkioPath())
            assertNull(record.read())
            record.write(ActiveDownload.Region("a", "A"))
            record.write(ActiveDownload.Area(area))
            assertEquals(ActiveDownload.Area(area), record.read())
            assertFalse(root.resolve("nested/active-download.json.tmp").exists())
            record.clear()
            assertNull(record.read())
        } finally { root.deleteRecursively() }
    }
}
