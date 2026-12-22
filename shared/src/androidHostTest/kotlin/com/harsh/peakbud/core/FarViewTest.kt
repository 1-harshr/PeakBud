package com.harsh.peakbud.core

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.terrain.TerrainEngine
import com.harsh.peakbud.data.download.RegionDownloader
import com.harsh.peakbud.data.peaks.PeakRecord
import com.harsh.peakbud.data.peaks.distinctPeaks
import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.platform.writeBytes
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import okio.Buffer
import okio.Path.Companion.toPath
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Far view: refraction, the terrain pool across packs, multi-pack peaks, the far-ring plan and its 3″ tiles. */
class FarViewTest {
    private val origin = GeoPoint(28.5, 83.5)

    // Curvature and refraction

    @Test fun refractionReducesCurvatureDropByStandardCoefficient() {
        val d = 100_000.0
        assertEquals(785.0, d * d / (2 * Geography.EARTH_RADIUS_M), 1.0)
        assertEquals(102.0, Geography.refractionLift(d), 1.0)
        val geometric = Geography.elevationAngle(2000.0, 2000.0, d)
        val refracted = Geography.elevationAngle(2000.0, 2000.0, d, Geography.REFRACTION_K)
        assertEquals(-Math.toDegrees(d / Geography.EARTH_RADIUS_M) / 2, geometric, 1e-6)
        assertEquals(geometric * (1 - Geography.REFRACTION_K), refracted, 1e-4)
        assertEquals(0.0, Geography.elevationAngle(2000.0, 2000.0, 1.0, Geography.REFRACTION_K), 1e-5)
    }

    @Test fun skylineAndSummitsUseTheSameRefractedSightLine() {
        val wall = object : Terrain {
            override val datum = VerticalDatum.EGM96
            override val resolutionM = 30.0
            override val heightErrorM = 0.0
            override fun sample(point: GeoPoint) = TerrainSample.Valid(if (Geography.distance(origin, point) in 99_000.0..101_000.0) 3000.0 else 0.0)
        }
        val observer = Observer(origin, 0.0, heightUncertaintyM = 0.0)
        val peak = Peak("w", "Wall", Geography.destination(origin, 90.0, 100_000.0), 3000.0, "test")
        val scene = TerrainEngine().calculate(observer, wall, listOf(peak), CalculationSettings(150_000.0))
        for (sample in scene.horizon) {
            val d = sample.distanceM!!
            assertEquals(Geography.elevationAngle(observer.heightM, 3000.0, d, Geography.REFRACTION_K), sample.elevationDeg!!, 1e-9)
        }
        val view = scene.peaks.single()
        assertEquals(Geography.elevationAngle(observer.heightM, 3000.0, view.distanceM, Geography.REFRACTION_K), view.elevationDeg!!, 1e-9)
        // About 0.06° above the purely geometric angle at 100 km.
        assertTrue(view.elevationDeg!! - Geography.elevationAngle(observer.heightM, 3000.0, view.distanceM) in 0.05..0.07)
    }

    // Long views end where downloaded terrain ends

    private fun halfMissing(gapFromM: Double) = object : Terrain {
        override val datum = VerticalDatum.EGM96
        override val resolutionM = 30.0
        override val heightErrorM = 0.0
        override fun sample(point: GeoPoint): TerrainSample {
            val d = Geography.distance(origin, point)
            return if (Geography.bearing(origin, point) < 180 && d > gapFromM) TerrainSample.TileMissing else TerrainSample.Valid(100.0)
        }
    }

    @Test fun beyondTheAreasCoverageMissingTerrainEndsTheViewInsteadOfMarkingItIncomplete() {
        val observer = Observer(origin, 100.0, heightUncertaintyM = 0.0)
        val far = Peak("far", "Far", Geography.destination(origin, 90.0, 100_000.0), 100.0, "test")
        val near = Peak("near", "Near", Geography.destination(origin, 90.0, 20_000.0), 100.0, "test")
        val extended = TerrainEngine().calculate(observer, halfMissing(60_000.0), listOf(far, near), CalculationSettings(150_000.0, coverageM = 30_000.0))
        assertTrue(extended.horizon.all { it.complete })
        assertEquals(listOf("near"), extended.peaks.map { it.peak.id })
        // Inside the area's own radius, missing terrain still means "unknown", exactly as before.
        val gap = TerrainEngine().calculate(observer, halfMissing(10_000.0), listOf(near), CalculationSettings(150_000.0, coverageM = 30_000.0))
        assertFalse(gap.horizon.filter { it.bearingDeg in 1.0..179.0 }.any { it.complete })
        assertEquals(Visibility.UNKNOWN, gap.peaks.single().visibility)
    }

    // Terrain pool

    private fun withRoot(block: (File, RegionStore) -> Unit) {
        val root = Files.createTempDirectory("peakbud-far-view").toFile()
        try { block(root, RegionStore(root.resolve("installed"))) } finally { root.deleteRecursively() }
    }
    private fun tile(side: Int, height: Int, edit: (ByteArray) -> Unit = {}) = ByteArray(side * side * 2).also { bytes ->
        for (i in 0 until side * side) { bytes[i * 2] = (height shr 8).toByte(); bytes[i * 2 + 1] = height.toByte() }
        edit(bytes)
    }
    private fun setPost(bytes: ByteArray, side: Int, row: Int, col: Int, height: Int) {
        val i = (row * side + col) * 2
        bytes[i] = (height shr 8).toByte(); bytes[i + 1] = height.toByte()
    }
    private fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun bounds(b: GeoBounds) = JSONObject().put("south", b.south).put("west", b.west).put("north", b.north).put("east", b.east)

    /** Installs a pack through the store's validating installer. */
    private fun install(store: RegionStore, id: String, tiles: Map<String, ByteArray>, viewpoint: GeoPoint, terrain: GeoBounds,
                        kind: String? = null, extends: String? = null, radiusM: Double = 1000.0,
                        peaks: String = """[{"id":"osm-node-1","name":"Shared summit","latitude":${viewpoint.latitude},"longitude":${viewpoint.longitude},"elevationM":null}]"""): RegionPack {
        val files = (tiles.mapKeys { "terrain/${it.key}" } + mapOf("peaks.json" to peaks.toByteArray(), "attribution.txt" to "Synthetic test raster.".toByteArray()))
        val manifest = JSONObject().put("schemaVersion", 1).put("id", id).put("name", id).put("version", "1")
            .put("horizontalCrs", "EPSG:4326").put("verticalDatum", "EGM96").put("radiusM", radiusM)
            .put("terrainBounds", bounds(terrain))
            .put("observerBounds", bounds(GeoBounds(viewpoint.latitude - .01, viewpoint.longitude - .01, viewpoint.latitude + .01, viewpoint.longitude + .01)))
            .put("viewpoint", JSONObject().put("latitude", viewpoint.latitude).put("longitude", viewpoint.longitude)).put("source", "TEST ONLY")
            .put("files", JSONArray(files.map { (path, data) -> JSONObject().put("path", path).put("size", data.size).put("sha256", hash(data)) }))
        if (kind != null) manifest.put("kind", kind)
        if (extends != null) manifest.put("extends", extends)
        return store.installPrepared(manifest.toString()) { staging, _ ->
            files.forEach { (path, data) -> staging.resolve(path).also { it.parent!!.toFile().mkdirs() }.writeBytes(data) }
        }
    }
    private fun oneDegree(lat: Int, lon: Int) = GeoBounds(lat.toDouble(), lon.toDouble(), lat + 1.0, lon + 1.0)

    @Test fun poolResolvesEachTileFromAnyPackPrefersDetailAndLeavesGapsMissing() = withRoot { root, store ->
        val area = install(store, "area", mapOf("N28E083.hgt" to tile(3601, 100)), origin, oneDegree(28, 83))
        val neighbour = install(store, "neighbour", mapOf("N28E084.hgt" to tile(3601, 200)), GeoPoint(28.5, 84.5), oneDegree(28, 84))
        val ring = install(store, "far-area", mapOf("N28E084.hgt" to tile(1201, 300),
            "N29E083.hgt" to tile(1201, 400) { setPost(it, 1201, 600, 600, 1000) }), origin, GeoBounds(28.0, 83.0, 30.0, 85.0), "far", "area", 120_000.0)
        assertEquals(PackKind.FAR, ring.kind)
        assertEquals("area", ring.extends)
        val view = store.viewTerrain(area, origin, store.installed())
        view.terrain.use { terrain ->
            assertEquals(TerrainSample.Valid(100.0), terrain.sample(origin))
            // The 1″ copy wins over the far ring's 3″ copy of the same tile.
            assertEquals(TerrainSample.Valid(200.0), terrain.sample(GeoPoint(28.5, 84.5)))
            // 3″ posts: row 600 of 1201 is the tile's middle.
            assertEquals(TerrainSample.Valid(1000.0), terrain.sample(GeoPoint(29.5, 83.5)))
            assertEquals(TerrainSample.Valid(400.0), terrain.sample(GeoPoint(29.25, 83.75)))
            // No pack holds it: missing, not flat ground.
            assertEquals(TerrainSample.TileMissing, terrain.sample(GeoPoint(27.5, 83.5)))
        }
        // No fixed range: the view reaches the farthest corner of the borrowed tiles.
        val corner = listOf(GeoPoint(28.0, 85.0), GeoPoint(29.0, 85.0), GeoPoint(30.0, 83.0), GeoPoint(30.0, 84.0)).maxOf { Geography.distance(origin, it) }
        assertEquals(corner, view.radiusM, 1.0)
        // All the way round, only the far view made for this spot counts: 120 km, not the borrowed corner.
        assertEquals(120_000.0, view.rangeM, 0.0)
        assertEquals(setOf(area.key, neighbour.key, ring.key), view.packs.map { it.key }.toSet())
        assertEquals(area.key, view.packs.first().key)

        // A damaged borrowed tile is passed over (checked after a restart, like every pack) and the next copy is used.
        RandomAccessFile(neighbour.directory.resolve("terrain/N28E084.hgt").toFile(), "rw").use { it.seek(10); it.writeShort(1) }
        val restarted = RegionStore(root.resolve("installed"))
        restarted.viewTerrain(area, origin, restarted.installed()).terrain.use {
            assertEquals(TerrainSample.Valid(300.0), it.sample(GeoPoint(28.5, 84.5)))
        }
    }

    @Test fun aPatchBorrowedFromAnotherAreaDoesNotStretchTheRange() = withRoot { _, store ->
        val area = install(store, "area", mapOf("N28E083.hgt" to tile(3601, 100)), origin, oneDegree(28, 83))
        install(store, "neighbour", mapOf("N28E084.hgt" to tile(3601, 200)), GeoPoint(28.5, 84.5), oneDegree(28, 84))
        val view = store.viewTerrain(area, origin, store.installed())
        view.terrain.close()
        assertTrue(view.radiusM > area.radiusM)
        assertEquals(area.radiusM, view.rangeM, 0.0)
    }

    @Test fun withNothingToBorrowTheViewIsTheAreasOwn() = withRoot { _, store ->
        val area = install(store, "area", mapOf("N28E083.hgt" to tile(3601, 100)), origin, oneDegree(28, 83))
        val view = store.viewTerrain(area, origin, store.installed())
        assertEquals(area.radiusM, view.radiusM, 0.0)
        assertEquals(listOf(area.key), view.packs.map { it.key })
        view.terrain.use { assertEquals(TerrainSample.OutsideCoverage, it.sample(GeoPoint(29.5, 83.5))) }
    }

    @Test fun damagedActiveAreaIsStillRefused() = withRoot { root, store ->
        val area = install(store, "area", mapOf("N28E083.hgt" to tile(3601, 100)), origin, oneDegree(28, 83))
        RandomAccessFile(area.directory.resolve("terrain/N28E083.hgt").toFile(), "rw").use { it.seek(10); it.writeShort(1) }
        val restarted = RegionStore(root.resolve("installed"))
        assertTrue(runCatching { restarted.viewTerrain(restarted.installed().single(), origin, restarted.installed()) }.isFailure)
    }

    // Manifest validation

    @Test fun onlyFarPacksAcceptCoarseGridsAndOnly3ArcSecondOrCoarser() = withRoot { _, store ->
        val far = GeoBounds(28.0, 83.0, 30.0, 85.0)
        assertTrue(runCatching { install(store, "area", mapOf("N28E083.hgt" to tile(1201, 0)), origin, oneDegree(28, 83)) }.isFailure)
        assertTrue(runCatching { install(store, "far-a", mapOf("N29E083.hgt" to tile(3601, 0)), origin, far, "far", "a") }.isFailure)
        assertTrue(runCatching { install(store, "far-a", mapOf("N29E083.hgt" to ByteArray(1201 * 1201 * 2 - 2)), origin, far, "far", "a") }.isFailure)
        // 7″ doesn't divide a degree into whole posts; 2″ is finer than a far view stores.
        assertTrue(runCatching { install(store, "far-a", mapOf("N29E083.hgt" to tile(3600 / 7 + 1, 0)), origin, far, "far", "a") }.isFailure)
        assertTrue(runCatching { install(store, "far-a", mapOf("N29E083.hgt" to tile(1801, 0)), origin, far, "far", "a") }.isFailure)
        // Outside the declared bounds, unknown kinds, and far packs that extend nothing are refused.
        assertTrue(runCatching { install(store, "far-a", mapOf("N31E083.hgt" to tile(1201, 0)), origin, far, "far", "a") }.isFailure)
        assertTrue(runCatching { install(store, "far-a", mapOf("N29E083.hgt" to tile(1201, 0)), origin, far, "ring", "a") }.isFailure)
        assertTrue(runCatching { install(store, "far-a", mapOf("N29E083.hgt" to tile(1201, 0)), origin, far, "far") }.isFailure)
        assertTrue(store.installed().isEmpty())
        // A far ring needs no full coverage around its viewpoints.
        assertEquals(PackKind.FAR, install(store, "far-a", mapOf("N29E083.hgt" to tile(1201, 0), "N29E084.hgt" to tile(601, 0)), origin, far, "far", "a").kind)
        assertEquals(PackKind.AREA, install(store, "area", mapOf("N28E083.hgt" to tile(3601, 0)), origin, oneDegree(28, 83)).kind)
    }

    // Peaks

    @Test fun peaksFromSeveralPacksAreOnePerSourceIdPreferringTheActiveArea() {
        fun record(key: String, id: String, name: String) = PeakRecord(key, id, name, 28.5, 83.5, null, key)
        val peaks = distinctPeaks(listOf(record("far", "osm-node-1", "Far copy"), record("active", "osm-node-1", "Area copy"),
            record("neighbour", "osm-node-1", "Neighbour copy"), record("far", "osm-node-2", "Only far"), record("unknown", "osm-node-3", "Elsewhere")),
            listOf("active", "neighbour", "far"))
        assertEquals(listOf("osm-node-1", "osm-node-2", "osm-node-3"), peaks.map { it.id }.sorted())
        assertEquals("Area copy", peaks.first { it.id == "osm-node-1" }.name)
    }

    // Far-ring plan

    private fun pack(id: String, tiles: List<String>, kind: PackKind = PackKind.AREA) = RegionPack("/regions/$id".toPath(), id, id, "1",
        oneDegree(28, 83), GeoBounds(28.47, 83.47, 28.53, 83.53), 30_000.0, origin, 0.0, "test",
        tiles.map { PackFile("terrain/$it", HgtTerrain.ONE_ARC_SECOND_BYTES, "0".repeat(64)) }, kind)

    @Test fun farPlanListsOnlyTilesNoInstalledPackHolds() {
        val area = pack("area", listOf("N28E083.hgt"))
        val ring = FarView.tilesAround(area.observerBounds, FarView.RADIUS_M)
        assertEquals((27..29).flatMap { lat -> (82..84).map { lon -> HgtTerrain.tileName(lat, lon) } }.sorted(), ring.sorted())
        val plan = FarView.plan(area, listOf(area, pack("neighbour", listOf("N28E084.hgt")), pack("old-far", listOf("N27E082.hgt"), PackKind.FAR)), emptyList())!!
        assertEquals(ring.toSet() - setOf("N28E083.hgt", "N28E084.hgt", "N27E082.hgt"), plan.tiles.toSet())
        // Neighbouring tiles are within about 60 km of the viewpoints: the finest far detail, 3″ from zoom 11.
        assertTrue(plan.tiles.all { plan.detail.getValue(it) == TileDetail(11, 3) })
        assertEquals(6 * HgtTerrain.THREE_ARC_SECOND_BYTES, plan.installedBytes)
        assertEquals(plan.sources.size * FarView.ESTIMATED_SOURCE_BYTES, plan.downloadBytes)
        assertFalse(plan.exactSize)
        assertEquals(GeoBounds(27.0, 82.0, 30.0, 85.0), plan.terrain)
        assertTrue(plan.search.contains(origin))
        assertNull(FarView.plan(area, listOf(area, pack("all", ring)), emptyList()))
        assertEquals(29 to 83, FarView.tileCorner("N29E083.hgt"))
        assertEquals(-1 to -1, FarView.tileCorner("S01W001.hgt"))
    }

    // 3″ downsampling

    private fun fullTile(value: (Int, Int) -> Int) = ByteArray(3601 * 3601 * 2).also { bytes ->
        for (r in 0 until 3601) for (c in 0 until 3601) setPost(bytes, 3601, r, c, value(r, c))
    }
    private fun post(bytes: ByteArray, side: Int, row: Int, col: Int) =
        (((bytes[(row * side + col) * 2].toInt() and 255) shl 8) or (bytes[(row * side + col) * 2 + 1].toInt() and 255)).toShort().toInt()

    @Test fun downsamplingKeepsEveryThirdPostAndFillsVoidsFromNeighbours() {
        val source = fullTile { r, c -> (r * 31 + c * 17) % 20_000 }
        setPost(source, 3601, 30, 30, -32768)
        for (r in 89..91) for (c in 89..91) setPost(source, 3601, r, c, -32768)
        val output = Buffer()
        downsampleHgt(Buffer().write(source), output)
        val small = output.readByteArray()
        assertEquals(HgtTerrain.THREE_ARC_SECOND_BYTES.toInt(), small.size)
        for ((r, c) in listOf(0 to 0, 0 to 1200, 1200 to 0, 1200 to 1200, 400 to 777, 1 to 2)) assertEquals((3 * r * 31 + 3 * c * 17) % 20_000, post(small, 1201, r, c))
        val around = (29..31).flatMap { r -> (29..31).map { c -> r to c } }.filter { it != 30 to 30 }.map { (r, c) -> (r * 31 + c * 17) % 20_000 }
        assertEquals(Math.round(around.average()).toInt(), post(small, 1201, 10, 10))
        assertEquals(-32768, post(small, 1201, 30, 30))
        assertTrue(runCatching { downsampleHgt(Buffer().write(source, 0, source.size - 2), Buffer()) }.isFailure)
        assertTrue(runCatching { downsampleHgt(Buffer().write(source).writeShort(0), Buffer()) }.isFailure)
    }

    // Download

    private class Response(private val bytes: ByteArray) : HttpURLConnection(URL("https://example.test/tile")) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getHeaderField(name: String?) = if (name == "Content-Length") bytes.size.toString() else null
        override fun getInputStream() = ByteArrayInputStream(bytes)
    }

    @Test fun extendViewInstallsASeparateDeletableRingThatFeedsTheView() = withRoot { root, store ->
        val area = install(store, "area", mapOf("N28E083.hgt" to tile(3601, 100)), origin, oneDegree(28, 83))
        val png = terrariumPng { _, _ -> 700.0 }
        val plan = FarView.plan(area, store.installed(), emptyList())!!.let { it.copy(tiles = it.tiles.filter { t -> t == "N29E083.hgt" }) }
        val peaks = """{"elements":[{"type":"node","id":1,"lat":29.5,"lon":83.5,"tags":{"natural":"peak","name":"Far summit","ele":"700"}}]}"""
        val result = AreaInstaller(root.resolve("work"), store, RegionDownloader(root.resolve("downloads")) { url ->
            assertTrue(url.toString().startsWith("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/11/")); Response(png) }) { address, _, _ ->
            if (address.contains("overpass")) peaks else "Synthetic terrain, test attribution only."
        }.installFarView(plan)
        assertTrue(result.peakNamesAvailable)
        val ring = result.pack
        assertEquals(PackKind.FAR, ring.kind)
        assertEquals(listOf(HgtTerrain.THREE_ARC_SECOND_BYTES), ring.files.filter { it.path.endsWith(".hgt") }.map { it.size })
        assertEquals("Far summit", store.peaks(ring).single().name)
        assertTrue(root.resolve("downloads").listFiles().orEmpty().isEmpty())
        store.viewTerrain(area, origin, store.installed()).terrain.use { assertEquals(TerrainSample.Valid(700.0), it.sample(GeoPoint(29.5, 83.5))) }
        store.delete(ring)
        assertEquals(listOf(area.key), store.installed().map { it.key })
    }
}
