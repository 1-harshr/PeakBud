package com.harsh.peakbud.core

import androidx.compose.ui.geometry.Offset
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.data.download.RegionDownloader
import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.data.terrain.Terrarium
import com.harsh.peakbud.data.terrain.LruCache
import com.harsh.peakbud.feature.map.*
import com.harsh.peakbud.platform.writeBytes
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Coverage map: Web Mercator and tile math, the 1° grid on screen, tile states, selection, caches and install choice. */
class CoverageMapTest {
    private val tilePx = 256f

    // Web Mercator and slippy tiles

    @Test fun mercatorRoundTripsAndFindsKnownTiles() {
        assertEquals(.5, WebMercator.x(0.0), 1e-12)
        assertEquals(.5, WebMercator.y(0.0), 1e-12)
        assertEquals(0.0, WebMercator.y(WebMercator.MAX_LATITUDE), 1e-9)
        assertEquals(1.0, WebMercator.y(-WebMercator.MAX_LATITUDE), 1e-9)
        assertEquals(0.0, WebMercator.y(89.9), 1e-9) // clamped to the cut-off
        for ((lat, lon) in listOf(46.5 to 8.0, -33.9 to 151.2, 0.0 to -179.9, 84.0 to 179.9)) {
            assertEquals(lat, WebMercator.latitude(WebMercator.y(lat)), 1e-9)
            assertEquals(lon, WebMercator.longitude(WebMercator.x(lon)), 1e-9)
        }
        assertEquals(TileKey(10, 511, 340), WebMercator.tile(GeoPoint(51.5074, -0.1276), 10))
        assertEquals(TileKey(0, 0, 0), WebMercator.tile(GeoPoint(80.0, 170.0), 0))
        assertEquals(TileKey(2, 0, 3), WebMercator.tile(GeoPoint(-89.0, 180.0), 2)) // 180° E is the world's west edge
        assertEquals(TileKey(9, 255, 170), TileKey(10, 511, 340).parent)
        assertNull(TileKey(0, 0, 0).parent)
    }

    @Test fun cameraMapsPointsToScreenAndBack() {
        val camera = MapCamera(WebMercator.x(8.0), WebMercator.y(46.5), 9.3)
        val point = GeoPoint(46.9, 7.4)
        val screen = camera.toScreen(point, 1080f, 1920f, tilePx)
        val back = camera.fromScreen(screen, 1080f, 1920f, tilePx)!!
        assertEquals(point.latitude, back.latitude, 1e-4)
        assertEquals(point.longitude, back.longitude, 1e-4)
        assertEquals(Offset(540f, 960f), camera.toScreen(GeoPoint(46.5, 8.0), 1080f, 1920f, tilePx))
        // Above the cut-off there is no map.
        assertNull(MapCamera(.5, .01, 1.0).fromScreen(Offset(100f, -400f), 512f, 512f, tilePx))
        // Across the antimeridian a point is drawn beside the centre, not a world away.
        val dateline = MapCamera(0.0, .5, 4.0)
        assertTrue(dateline.toScreen(GeoPoint(0.0, 179.0), 512f, 512f, tilePx).x < 256f)
        assertTrue(dateline.toScreen(GeoPoint(0.0, -179.0), 512f, 512f, tilePx).x > 256f)
    }

    @Test fun panWrapsLongitudeAndZoomKeepsTheFocusAndItsLimits() {
        val camera = MapCamera(.9, .5, 2.0)
        val panned = camera.panBy(-.2f * 1024, 0f, tilePx) // drag left by a fifth of the world
        assertEquals(.1, panned.x, 1e-7)
        assertEquals(1.0, MapCamera(.5, .99, 2.0).panBy(0f, -5000f, tilePx).y, 0.0)
        val focus = Offset(700f, 300f)
        val before = camera.fromScreen(focus, 1000f, 800f, tilePx)!!
        val zoomed = camera.zoomAround(3f, focus, 1000f, 800f, tilePx, 2.0, 17.0)
        val after = zoomed.fromScreen(focus, 1000f, 800f, tilePx)!!
        assertEquals(before.latitude, after.latitude, 1e-6)
        assertEquals(before.longitude, after.longitude, 1e-6)
        assertEquals(17.0, camera.zoomAround(1e9f, focus, 1000f, 800f, tilePx, 2.0, 17.0).zoom, 0.0)
        assertEquals(2.0, camera.zoomAround(1e-9f, focus, 1000f, 800f, tilePx, 2.0, 17.0).zoom, 0.0)
        // One world always covers the screen, so nothing is drawn twice.
        assertEquals(2.0, MapCamera.minZoom(1024f, 600f, tilePx), 1e-9)
        assertEquals(0.0, MapCamera.minZoom(100f, 100f, tilePx), 0.0)
        assertEquals(17, MapCamera(.5, .5, 18.4).tileZoom(17))
        assertEquals(3, MapCamera(.5, .5, 3.4).tileZoom(17))
        assertEquals(4, MapCamera(.5, .5, 3.6).tileZoom(17))
    }

    @Test fun visibleTilesCoverTheScreenAndWrapColumns() {
        val centre = MapCamera(.5, .5, 2.0).visibleTiles(512f, 512f, tilePx, 17)
        assertEquals(setOf(TileKey(2, 1, 1), TileKey(2, 2, 1), TileKey(2, 1, 2), TileKey(2, 2, 2)), centre.map { it.first }.toSet())
        assertEquals(256f, centre.first().second.width, 1e-3f)
        val dateline = MapCamera(0.0, .5, 2.0).visibleTiles(512f, 512f, tilePx, 17).map { it.first }
        assertEquals(setOf(3, 0), dateline.map { it.x }.toSet())
        // Rows stop at the poles; between whole zooms tiles are scaled, and the nearest-the-centre tile comes first.
        val north = MapCamera(.5, 0.0, 2.4).visibleTiles(512f, 512f, tilePx, 17)
        assertTrue(north.all { it.first.y in 0..3 })
        assertEquals(256f * Math.pow(2.0, .4).toFloat(), north.first().second.width, 1e-2f)
        assertTrue(MapCamera(.5, .5, 18.0).visibleTiles(300f, 300f, tilePx, 17).all { it.first.z == 17 })
    }

    @Test fun degreeCellsMapToScreenRectanglesAndBack() {
        val camera = MapCamera(WebMercator.x(83.5), WebMercator.y(28.5), 7.0)
        val cell = TileCell(28, 83)
        val rect = camera.cellRect(cell, 1000f, 1000f, tilePx)
        assertEquals(camera.worldPx(tilePx) / 360, rect.width.toDouble(), 1e-3)
        assertEquals(camera.toScreen(GeoPoint(29.0, 83.0), 1000f, 1000f, tilePx).y, rect.top, 1e-3f)
        assertEquals(camera.toScreen(GeoPoint(28.0, 83.0), 1000f, 1000f, tilePx).y, rect.bottom, 1e-3f)
        assertTrue(rect.contains(Offset(500f, 500f)))
        assertEquals(cell, camera.cellAt(rect.center, 1000f, 1000f, tilePx))
        // A cell west of the antimeridian stays whole and next to its neighbour east of it.
        val dateline = MapCamera(0.0, WebMercator.y(-17.0), 7.0)
        val west = dateline.cellRect(TileCell(-17, 179), 1000f, 1000f, tilePx)
        val east = dateline.cellRect(TileCell(-17, -180), 1000f, 1000f, tilePx)
        assertEquals(west.right, east.left, 1e-2f)
        assertEquals(TileCell(-17, 179), dateline.cellAt(west.center, 1000f, 1000f, tilePx))
        assertEquals(TileCell(-17, -180), dateline.cellAt(east.center, 1000f, 1000f, tilePx))
        assertEquals(TileCell(0, -180), TileCell.at(GeoPoint(0.5, 180.0)))
        assertEquals(TileCell(-1, -1), TileCell.of("S01W001.hgt"))
        // Fitting a 1° box shows it with room around it.
        val fit = MapCamera.fit(GeoBounds(28.0, 83.0, 29.0, 84.0), 1000f, 800f, tilePx, 40f, 2.0, 12.0)
        val box = fit.cellRect(cell, 1000f, 800f, tilePx)
        assertTrue(box.left >= 39f && box.right <= 961f && box.top >= 39f && box.bottom <= 761f)
        assertTrue(box.width > 800f || box.height > 600f)
    }

    // Tile states and selection

    private fun pack(id: String, tiles: List<String>, kind: PackKind = PackKind.AREA, observer: GeoBounds = GeoBounds(28.47, 83.47, 28.53, 83.53)) =
        RegionPack("/regions/$id".toPath(), id, id, "1", GeoBounds(28.0, 83.0, 29.0, 84.0), observer, 30_000.0, GeoPoint(28.5, 83.5), 0.0, "test",
            tiles.map { PackFile("terrain/$it", if (kind == PackKind.FAR) HgtTerrain.THREE_ARC_SECOND_BYTES else HgtTerrain.ONE_ARC_SECOND_BYTES, "0".repeat(64)) }, kind)

    @Test fun tilesAreInUseDownloadedDownloadableOrUnavailable() {
        val area = pack("area", listOf("N28E083.hgt"))
        val far = pack("far-area", listOf("N29E083.hgt", "N28E083.hgt", "N40E083.hgt"), PackKind.FAR)
        val holders = Coverage.holders(listOf(far, area))
        assertEquals(listOf("area", "far-area"), holders.getValue("N28E083.hgt").map { it.id }) // areas listed first
        val inUse = setOf("N28E083.hgt", "N29E083.hgt")
        assertEquals(CellState.IN_USE, Coverage.state(TileCell(28, 83), holders, inUse))
        assertEquals(CellState.IN_USE, Coverage.state(TileCell(29, 83), holders, inUse))
        assertEquals(CellState.DOWNLOADED, Coverage.state(TileCell(40, 83), holders, inUse))
        assertEquals(CellState.DOWNLOADABLE, Coverage.state(TileCell(30, 83), holders, inUse))
        assertEquals(CellState.DOWNLOADABLE, Coverage.state(TileCell(59, 10), holders, inUse))
        assertEquals(CellState.DOWNLOADABLE, Coverage.state(TileCell(-56, -70), holders, inUse))
        assertEquals(CellState.UNAVAILABLE, Coverage.state(TileCell(60, 10), holders, inUse))
        assertEquals(CellState.UNAVAILABLE, Coverage.state(TileCell(-57, -70), holders, inUse))
    }

    @Test fun rectanglesTakeTheShortWayRoundAndCrossHemispheres() {
        val across = Coverage.rectangle(TileCell(-17, 179), TileCell(-16, -179)).toSet()
        assertEquals(setOf(-17, -16).flatMap { lat -> listOf(179, -180, -179).map { TileCell(lat, it) } }.toSet(), across)
        assertEquals(across, Coverage.rectangle(TileCell(-16, -179), TileCell(-17, 179)).toSet())
        assertTrue(Coverage.crossesAntimeridian(across))
        val origin = Coverage.rectangle(TileCell(-1, -1), TileCell(0, 0)).map { it.name }.toSet()
        assertEquals(setOf("S01W001.hgt", "S01E000.hgt", "N00W001.hgt", "N00E000.hgt"), origin)
        assertFalse(Coverage.crossesAntimeridian(origin.map { TileCell.of(it) }))
        assertEquals(listOf(TileCell(5, 5)), Coverage.rectangle(TileCell(5, 5), TileCell(5, 5)))
        assertEquals(3 * 11, Coverage.rectangle(TileCell(10, -5), TileCell(12, 5)).size)
        val one = Coverage.toggle(emptySet(), TileCell(1, 2))
        assertEquals(setOf(TileCell(1, 2)), one)
        assertEquals(emptySet<TileCell>(), Coverage.toggle(one, TileCell(1, 2)))
    }

    // Caches

    @Test fun diskCacheEvictsLeastRecentlyUsedAndMarksOldTilesStale() {
        val root = Files.createTempDirectory("peakbud-map-tiles").toFile()
        try {
            var clock = System.currentTimeMillis()
            fun cache() = DiskTileCache(root.toOkioPath(), maxBytes = 250, maxAgeMs = 86_400_000) { clock }
            val cache = cache()
            val a = TileKey(5, 1, 1); val b = TileKey(5, 2, 1); val c = TileKey(5, 3, 1); val d = TileKey(5, 4, 1)
            cache.put(a, ByteArray(100) { 1 }); cache.put(b, ByteArray(100) { 2 })
            assertEquals(1.toByte(), cache.get(a)!!.bytes[0]) // a is now the most recent
            cache.put(c, ByteArray(100) { 3 })
            assertNull(cache.get(b))
            assertTrue(cache.contains(a) && cache.contains(c))
            assertEquals(200L, cache.totalBytes)
            cache.put(d, ByteArray(1000)) // larger than the whole cache: not kept
            assertFalse(cache.contains(d))
            assertEquals(2, root.listFiles()!!.size)
            // After a restart the files are found again; past the maximum age they are served but stale.
            val reopened = cache()
            assertTrue(reopened.get(c)!!.fresh)
            clock += 2 * 86_400_000L
            assertFalse(reopened.get(c)!!.fresh)
            assertEquals(200L, reopened.totalBytes)
        } finally { root.deleteRecursively() }
    }

    @Test fun memoryCacheDropsTheLeastRecentlyUsedTile() {
        val evicted = ArrayList<String>()
        val memory = LruCache<TileKey, String>(2) { evicted += it }
        memory[TileKey(3, 0, 0)] = "a"; memory[TileKey(3, 1, 0)] = "b"
        assertEquals("a", memory[TileKey(3, 0, 0)])
        memory[TileKey(3, 2, 0)] = "c"
        assertEquals(listOf("b"), evicted)
        assertNull(memory[TileKey(3, 1, 0)])
        assertEquals(2, memory.size)
    }

    @Test fun mapSourceIsOneTemplate() {
        assertEquals("https://c.tile.opentopomap.org/7/31/43.png", MapSource.url(TileKey(7, 31, 43)))
        assertEquals("https://a.tile.opentopomap.org/0/0/0.png", MapSource.url(TileKey(0, 0, 0)))
        assertTrue(MapSource.userAgent("1.1").startsWith("PeakBud/1.1 "))
    }

    // Install choice and size

    /** A manifest with the given geometry, checked by the store's own rules (files are not read). */
    private fun validates(area: DownloadArea): Boolean = runCatching {
        fun bounds(b: GeoBounds) = JSONObject().put("south", b.south).put("west", b.west).put("north", b.north).put("east", b.east)
        val files = area.tiles.map { JSONObject().put("path", "terrain/$it").put("size", HgtTerrain.ONE_ARC_SECOND_BYTES).put("sha256", "0".repeat(64)) } +
            listOf("peaks.json", "attribution.txt").map { JSONObject().put("path", it).put("size", 10).put("sha256", "0".repeat(64)) }
        val manifest = JSONObject().put("schemaVersion", 1).put("id", "custom-test").put("name", area.name).put("version", "1")
            .put("horizontalCrs", "EPSG:4326").put("verticalDatum", "EGM96").put("radiusM", area.radiusM)
            .put("observerBounds", bounds(area.observer)).put("terrainBounds", bounds(area.terrain))
            .put("viewpoint", JSONObject().put("latitude", area.point.latitude).put("longitude", area.point.longitude))
            .put("source", "TEST").put("files", JSONArray(files))
        RegionStore(Files.createTempDirectory("peakbud-parse").toFile()).parse(manifest.toString(), "/x".toPath())
    }.onFailure { println(it) }.isSuccess

    private fun cells(vararg names: String) = names.map { TileCell.of(it) }.toSet()

    @Test fun aRectangleBecomesAnAreaTheStoreAccepts() {
        val rectangle = Coverage.rectangle(TileCell(46, 7), TileCell(47, 8)).toSet()
        val choice = Coverage.plan(rectangle, null, emptyList(), null, "Bernese Alps")
        val area = (choice.options.single() as CoverageInstall.Area).area
        assertEquals(DownloadArea.RADIUS_M, area.radiusM, 0.0)
        assertEquals(GeoBounds(46.0, 7.0, 48.0, 9.0), area.terrain)
        assertEquals(47.0, area.point.latitude, 1e-9)
        assertEquals(8.0, area.point.longitude, 1e-9)
        assertEquals(4, area.tiles.size)
        assertTrue(validates(area))
        // Standing inside it, that is the viewpoint.
        val here = GeoPoint(46.6, 7.9)
        assertEquals(here, (Coverage.plan(rectangle, null, emptyList(), here, "A").options.single() as CoverageInstall.Area).area.point)
        // One tile far north still makes a (narrower) area; the last rows do not.
        val north = (Coverage.plan(cells("N58E010.hgt"), null, emptyList(), null, "North").options.single() as CoverageInstall.Area).area
        assertTrue(north.radiusM < DownloadArea.RADIUS_M && north.radiusM > Coverage.MIN_AREA_RADIUS_M)
        assertTrue(validates(north))
        assertTrue(validates((Coverage.plan(cells("S30W070.hgt"), null, emptyList(), null, "Andes").options.single() as CoverageInstall.Area).area))
        assertTrue(validates((Coverage.plan(Coverage.rectangle(TileCell(-1, -1), TileCell(0, 0)).toSet(), null, emptyList(), null, "Equator").options.single() as CoverageInstall.Area).area))
        assertEquals(CoverageProblem.NEEDS_AREA, Coverage.plan(cells("N59E010.hgt"), null, emptyList(), null, "Edge").problem)
    }

    @Test fun installChoiceFollowsShapeReachAndWhereTheUserStands() {
        val active = pack("area", listOf("N28E083.hgt"))
        assertEquals(CoverageProblem.NOTHING_SELECTED, Coverage.plan(emptySet(), active, emptyList(), null, "A").problem)
        // Scattered cells near the active area extend its view.
        val scattered = cells("N29E084.hgt", "N27E082.hgt")
        val far = Coverage.plan(scattered, active, emptyList(), null, "A").options.single() as CoverageInstall.Far
        assertEquals(scattered.map { it.name }.toSet(), far.plan.tiles.toSet())
        assertEquals(active, far.plan.area)
        assertTrue(far.plan.search.contains(GeoPoint(28.5, 83.5)) || far.plan.search.south >= 27.0)
        // Scattered and with no active area: nothing to extend.
        assertEquals(CoverageProblem.NEEDS_AREA, Coverage.plan(scattered, null, emptyList(), null, "A").problem)
        // A rectangle near the area offers both; which comes first depends on where the user stands.
        val nearby = Coverage.rectangle(TileCell(29, 83), TileCell(29, 84)).toSet()
        val elsewhere = Coverage.plan(nearby, active, emptyList(), GeoPoint(28.5, 83.5), "A").options
        assertTrue(elsewhere[0] is CoverageInstall.Far && elsewhere[1] is CoverageInstall.Area)
        val standing = Coverage.plan(nearby, active, emptyList(), GeoPoint(29.5, 84.5), "A").options
        assertTrue(standing[0] is CoverageInstall.Area && standing[1] is CoverageInstall.Far)
        // Beyond the farthest any ground could be seen (Horizon.limitM from Everest's height, about 725 km), only a new area makes sense.
        val distant = Coverage.plan(cells("N36E083.hgt"), active, emptyList(), null, "A").options
        assertTrue(distant.single() is CoverageInstall.Area)
        assertEquals(CoverageProblem.OUT_OF_REACH, Coverage.plan(cells("N36E083.hgt", "N38E083.hgt"), active, emptyList(), null, "A").problem)
        // Within it, a distant cell can still extend the area's view.
        assertTrue(Coverage.plan(cells("N34E083.hgt"), active, emptyList(), null, "A").options.any { it is CoverageInstall.Far })
        assertEquals(CoverageProblem.TOO_LARGE, Coverage.plan(Coverage.rectangle(TileCell(40, 0), TileCell(44, 3)).toSet(), active, emptyList(), null, "A").problem)
        assertEquals(CoverageProblem.CROSSES_ANTIMERIDIAN, Coverage.plan(Coverage.rectangle(TileCell(-17, 179), TileCell(-17, -179)).toSet(), null, emptyList(), null, "A").problem)
        // A far view only ever extends a hiking area.
        assertTrue(Coverage.plan(scattered, pack("ring", listOf("N30E083.hgt"), PackKind.FAR), emptyList(), null, "A").options.none { it is CoverageInstall.Far })
    }

    @Test fun selectionSizesAreEstimates() {
        val area = Coverage.plan(Coverage.rectangle(TileCell(46, 7), TileCell(46, 8)).toSet(), null, emptyList(), null, "A").options.single()
        assertEquals(2 * FarView.ESTIMATED_DOWNLOAD_BYTES, area.downloadBytes)
        assertEquals(2 * HgtTerrain.ONE_ARC_SECOND_BYTES, area.installedBytes)
        assertFalse(area.exactSize)
        val far = Coverage.plan(cells("N29E084.hgt"), pack("area", listOf("N28E083.hgt")), emptyList(), null, "A").options.first { it is CoverageInstall.Far }
        val plan = (far as CoverageInstall.Far).plan
        assertEquals(plan.sources.size * FarView.ESTIMATED_SOURCE_BYTES, far.downloadBytes)
        assertEquals(HgtTerrain.THREE_ARC_SECOND_BYTES, far.installedBytes)
        assertFalse(far.exactSize)
        // A cell picked far from the area is planned coarser: about 600 km away, posts every 12″ from zoom 9.
        val distant = (Coverage.plan(cells("N34E083.hgt"), pack("area", listOf("N28E083.hgt")), emptyList(), null, "A").options
            .first { it is CoverageInstall.Far } as CoverageInstall.Far).plan
        assertEquals(TileDetail(9, 12), distant.detail.getValue("N34E083.hgt"))
        assertTrue(distant.installedBytes < HgtTerrain.THREE_ARC_SECOND_BYTES / 10)
    }

    // The in-use set comes from the view's own terrain pool

    private fun tile(side: Int, height: Int) = ByteArray(side * side * 2).also { bytes ->
        for (i in 0 until side * side) { bytes[i * 2] = (height shr 8).toByte(); bytes[i * 2 + 1] = height.toByte() }
    }
    private fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun install(store: RegionStore, id: String, tiles: Map<String, ByteArray>, terrain: GeoBounds, kind: String? = null, radiusM: Double = 1000.0): RegionPack {
        val viewpoint = GeoPoint(28.5, 83.5)
        fun bounds(b: GeoBounds) = JSONObject().put("south", b.south).put("west", b.west).put("north", b.north).put("east", b.east)
        val files = tiles.mapKeys { "terrain/${it.key}" } + mapOf("peaks.json" to "[]".toByteArray(), "attribution.txt" to "Synthetic.".toByteArray())
        val manifest = JSONObject().put("schemaVersion", 1).put("id", id).put("name", id).put("version", "1")
            .put("horizontalCrs", "EPSG:4326").put("verticalDatum", "EGM96").put("radiusM", radiusM).put("terrainBounds", bounds(terrain))
            .put("observerBounds", bounds(GeoBounds(28.49, 83.49, 28.51, 83.51)))
            .put("viewpoint", JSONObject().put("latitude", viewpoint.latitude).put("longitude", viewpoint.longitude)).put("source", "TEST ONLY")
            .put("files", JSONArray(files.map { (path, data) -> JSONObject().put("path", path).put("size", data.size).put("sha256", hash(data)) }))
        if (kind != null) manifest.put("kind", kind).put("extends", "area")
        return store.installPrepared(manifest.toString()) { staging, _ ->
            files.forEach { (path, data) -> staging.resolve(path).also { it.parent!!.toFile().mkdirs() }.writeBytes(data) }
        }
    }

    @Test fun inUseTilesAreThoseTheViewReadsWithinItsRadius() {
        val root = Files.createTempDirectory("peakbud-coverage").toFile()
        try {
            val store = RegionStore(root.resolve("installed"))
            val area = install(store, "area", mapOf("N28E083.hgt" to tile(3601, 100)), GeoBounds(28.0, 83.0, 29.0, 84.0))
            assertEquals(setOf("N28E083.hgt"), store.viewTerrain(area, area.viewpoint, store.installed()).tiles)
            // N29E085 is about 157 km away: with no fixed range it is part of the view (the old 150 km cap left it out).
            install(store, "far-area", mapOf("N29E083.hgt" to tile(1201, 300), "N29E085.hgt" to tile(1201, 300)), GeoBounds(28.0, 83.0, 30.0, 86.0), "far", 120_000.0)
            val view = store.viewTerrain(area, area.viewpoint, store.installed())
            assertEquals(Geography.distance(area.viewpoint, GeoPoint(30.0, 86.0)), view.radiusM, 1.0)
            assertEquals(setOf("N28E083.hgt", "N29E083.hgt", "N29E085.hgt"), view.tiles)
            view.terrain.close()
            // A shorter limit still drops tiles whose nearest point lies beyond it, though they sit inside the square box.
            val limited = store.viewTerrain(area, area.viewpoint, store.installed(), maxRadiusM = 150_000.0)
            assertEquals(setOf("N28E083.hgt", "N29E083.hgt"), limited.tiles)
            limited.terrain.close()
        } finally { root.deleteRecursively() }
    }

    // A map-picked far tile with no source is skipped, not fatal

    private class Response(private val status: Int, private val bytes: ByteArray) : HttpURLConnection(URL("https://example.test/tile")) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderField(name: String?) = if (name == "Content-Length" && status == 200) bytes.size.toString() else null
        override fun getInputStream() = if (status == 200) ByteArrayInputStream(bytes) else throw java.io.FileNotFoundException()
    }

    @Test fun missingSourceTilesAreSkippedUnlessNoneExist() {
        val root = Files.createTempDirectory("peakbud-coverage-404").toFile()
        try {
            val store = RegionStore(root.resolve("installed"))
            val area = install(store, "area", mapOf("N28E083.hgt" to tile(3601, 100)), GeoBounds(28.0, 83.0, 29.0, 84.0))
            val png = terrariumPng { _, _ -> 700.0 }
            // No source for any Terrarium tile under N29E084 (as over open ocean). N29E083 still installs; only its posts
            // on the shared edge, which need those tiles, are left void.
            val missing = Terrarium.tilesFor(29, 84, 11).map { (x, y) -> Terrarium.url(11, x, y) }.toSet()
            fun installer(downloads: File) = AreaInstaller(root.resolve("work"), store, RegionDownloader(downloads) { url ->
                if (url.toString() in missing) Response(404, ByteArray(0)) else Response(200, png)
            }) { address, _, _ -> if (address.contains("overpass")) """{"elements":[]}""" else "Synthetic terrain, test attribution only." }
            val plan = (Coverage.plan(cells("N29E083.hgt", "N29E084.hgt"), area, emptyList(), null, "A").options.first() as CoverageInstall.Far).plan
            val ring = installer(root.resolve("downloads")).installFarView(plan).pack
            assertEquals(listOf("terrain/N29E083.hgt"), ring.files.map { it.path }.filter { it.endsWith(".hgt") })
            val none = (Coverage.plan(cells("N29E084.hgt"), area, emptyList(), null, "A").options.first() as CoverageInstall.Far).plan
            val all = none.sources.map { (z, x, y) -> Terrarium.url(z, x, y) }.toSet()
            assertTrue(runCatching { AreaInstaller(root.resolve("work"), store, RegionDownloader(root.resolve("downloads2")) { Response(404, ByteArray(0)) }) { _, _, _ -> "x" }
                .installFarView(none) }.isFailure)
            assertTrue(all.isNotEmpty())
        } finally { root.deleteRecursively() }
    }
}
