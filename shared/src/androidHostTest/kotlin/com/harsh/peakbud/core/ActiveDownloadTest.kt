package com.harsh.peakbud.core

import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.data.download.ActiveDownload
import com.harsh.peakbud.data.download.ActiveDownloadRecord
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
        listOf(ActiveDownload.Region("kedarkantha", "Kedarkantha trek"), ActiveDownload.Area(custom),
            ActiveDownload.FarView("kedarkantha-1", "Far view · Kedarkantha trek")).forEach { download ->
            assertEquals(download, ActiveDownload.decode(download.encode()))
        }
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
