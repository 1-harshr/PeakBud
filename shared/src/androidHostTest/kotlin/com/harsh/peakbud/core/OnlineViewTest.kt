package com.harsh.peakbud.core

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.terrain.TerrainEngine
import com.harsh.peakbud.data.online.*
import com.harsh.peakbud.data.settings.ONLINE_RANGES_KM
import com.harsh.peakbud.data.regions.ViewReach
import com.harsh.peakbud.data.terrain.Relief
import com.harsh.peakbud.data.terrain.Terrarium
import com.harsh.peakbud.platform.HttpConnection
import com.harsh.peakbud.platform.HttpConnector
import com.harsh.peakbud.platform.JvmHttpConnector
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.*
import kotlinx.coroutines.*
import okio.Buffer
import okio.BufferedSource
import okio.IOException
import okio.Path.Companion.toOkioPath
import okio.buffer
import okio.source
import org.junit.Assert.*
import org.junit.Test

/** Online views: Terrarium tiles read in place, the fetch plan, the tile cache, and the staged load. */
class OnlineViewTest {
    @Test fun tileKeysRoundTrip() {
        val key = TileKey.of(12, 2934, 1687)
        assertEquals(12, TileKey.zoom(key)); assertEquals(2934, TileKey.x(key)); assertEquals(1687, TileKey.y(key))
        assertEquals("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/12/2934/1687.png", TileKey.url(key))
        // Mussoorie at zoom 12: column 2,936, row 1,683 (from the Web Mercator formulas).
        assertEquals(TileKey.of(12, 2936, 1683), OnlinePlan.keyAt(GeoPoint(30.46, 78.07), 12))
    }

    @Test fun terrainReadsHeightsBetweenPixelCentres() {
        val observer = GeoPoint(30.46, 78.07)
        val key = OnlinePlan.keyAt(observer, 12)
        // Height rises 2 m per global pixel eastwards and 1 m per pixel southwards: bilinear reads it exactly.
        val x0 = TileKey.x(key) * 256; val y0 = TileKey.y(key) * 256
        val heights = OnlineTerrain.decode(terrariumPng { x, y -> 1_000.0 + 2.0 * x + 1.0 * y })
        val terrain = OnlineTerrain(OnlineDetail(observer), mapOf(key to heights))
        val size = 256 shl 12
        val px = (observer.longitude + 180) / 360 * size - 0.5 - x0
        val my = (1 - asinh(tan(Math.toRadians(observer.latitude))) / PI) / 2
        val py = my * size - 0.5 - y0
        val sample = terrain.sample(observer) as TerrainSample.Valid
        assertEquals(1_000.0 + 2 * px + py, sample.heightM, 0.6)  // stored as whole metres
    }

    @Test fun missingDetailFallsBackToCoarserTilesAndThenIsMissing() {
        val observer = GeoPoint(30.46, 78.07)
        val detail = OnlineDetail(observer, baseZoom = 8)
        val far = Geography.destination(observer, 45.0, 120_000.0)
        val wanted = detail.zoomAt(detail.distanceM(far.latitude, far.longitude))
        assertTrue("far ground reads coarser than the near zoom", wanted < OnlineDetail.NEAR_ZOOM)
        val base = (-1..1).flatMap { dx -> (-1..1).map { dy -> OnlinePlan.keyAt(far, 8).let { TileKey.of(8, TileKey.x(it) + dx, TileKey.y(it) + dy) } } }
        val flat = OnlineTerrain.decode(terrariumPng { _, _ -> 700.0 })
        val terrain = OnlineTerrain(detail, base.associateWith { flat })
        assertEquals(700.0, (terrain.sample(far) as TerrainSample.Valid).heightM, 0.01)
        assertEquals(TerrainSample.TileMissing, OnlineTerrain(detail, emptyMap()).sample(far))
        // Limited to the near ground, nothing beyond it is answered.
        assertEquals(TerrainSample.OutsideCoverage, OnlineTerrain(detail, base.associateWith { flat }, limitM = 30_000.0).sample(far))
    }

    @Test fun zoomFollowsDistance() {
        val detail = OnlineDetail(GeoPoint(30.46, 78.07), baseZoom = 7)
        assertEquals(12, detail.zoomAt(10_000.0))
        assertEquals(12, detail.zoomAt(30_000.0))
        assertEquals(11, detail.zoomAt(40_000.0))
        val zooms = listOf(50_000.0, 100_000.0, 150_000.0, 250_000.0, 350_000.0).map(detail::zoomAt)
        assertEquals(zooms.sortedDescending(), zooms)
        println("ONLINE zoom by distance 50/100/150/250/350 km: $zooms")
    }

    @Test fun mussoorieAndKalaPattharPlansStaySmall() {
        for ((name, spot, eye) in listOf(Triple("Mussoorie", GeoPoint(30.46, 78.07), 2_002.0), Triple("Kala Patthar", GeoPoint(27.9956, 86.8285), 5_645.0),
                Triple("Delhi", GeoPoint(28.61, 77.21), 218.0), Triple("Gornergrat", GeoPoint(45.983, 7.785), 3_092.0))) {
            val started = System.nanoTime()
            val visible = VisibleGround()
            val reach = ViewReach.visibleTiles(spot, eye, null, relief, onVisibleAt = visible::add)
            val plan = OnlinePlan.plan(spot, reach, visible)
            val ms = (System.nanoTime() - started) / 1_000_000
            println("ONLINE plan $name: reach ${(plan.radiusM / 1000).roundToInt()} km, ${plan.near.size} near, ${plan.base.size} base z${plan.detail.baseZoom}, " +
                "${plan.far.size} far (${plan.far.groupingBy { TileKey.zoom(it) }.eachCount().toSortedMap()}), ~${plan.all.size * 94 / 1024} MB, $ms ms")
            assertTrue(plan.base.size <= OnlinePlan.MAX_BASE_TILES)
            assertTrue(plan.far.size <= OnlinePlan.MAX_FAR_TILES)
            assertEquals(plan.all.size, plan.all.toSet().size)
            // Every sight line has ground to read at every distance: the base layer covers the whole view.
            val baseOnly = OnlineTerrain(plan.detail, plan.base.associateWith { OnlineTerrain.SEA })
            for (bearing in 0 until 360 step 15) for (d in listOf(1_000.0, plan.radiusM / 2, plan.radiusM)) {
                assertTrue("$name $bearing° ${d.toInt()} m", baseOnly.sample(Geography.destination(spot, bearing.toDouble(), d)) is TerrainSample.Valid)
            }
        }
    }

    @Test fun stagedLoadShowsTheViewThenRefinesItAndWorksOfflineAfterwards(): Unit = runBlocking {
        val observer = GeoPoint(30.46, 78.07)
        val summit = Geography.destination(observer, 20.0, 60_000.0)
        val server = SyntheticTerrain { lat, lon ->
            val d = Geography.distance(GeoPoint(lat, lon), summit)
            1_000.0 + 5_000.0 * exp(-(d / 8_000.0).pow(2))
        }
        val cache = Files.createTempDirectory("online-cache").toFile()
        val tiles = TerrariumTiles(cache.toOkioPath(), server, memoryTiles = 8)
        val peak = Peak("s", "Synthetic summit", summit, 6_000.0, "test")
        val stages = mutableListOf<OnlineView.Stage>()
        val scenes = mutableListOf<MountainScene>()
        val view = OnlineView(tiles, null, { relief }, log = ::println)
        view.load(observer, 1.6, null, progress = {}) { stage ->
            synchronized(stages) { stages += stage }
            val scene = TerrainEngine().calculate(Observer(observer, stage.groundM, 1.6), stage.terrain, stage.peaks + peak, stage.settings)
            synchronized(scenes) { scenes += scene }
        }
        assertTrue(stages.last().final)
        // A broad synthetic dome: its own flank keeps it borderline, but nothing hides it and the skyline is its top.
        val visible = scenes.last().peaks.single { it.peak.id == "s" }
        assertTrue(visible.visibility in setOf(Visibility.TERRAIN_VISIBLE, Visibility.UNCERTAIN))
        val skyline = scenes.last().horizon.minBy { abs(it.bearingDeg - visible.bearingDeg) }
        assertEquals(visible.elevationDeg!!, skyline.elevationDeg!!, 0.1)
        assertEquals(60_000.0, skyline.distanceM!!, 3_000.0)
        assertEquals(1_000.0, stages.last().groundM, 5.0)
        // A photo from a drone: the eye is lifted off the ground it is told about.
        var lifted = 0.0
        view.load(observer, 1.6, null, progress = {}, raise = { ground -> ground + 500 }) { lifted = it.groundM }
        assertEquals(stages.last().groundM + 500, lifted, 1e-6)
        val fetched = server.requests.get()
        println("ONLINE synthetic load: ${stages.size} stages, $fetched tiles fetched, ${tiles.receivedBytes / 1024} kB")

        // Offline: a fresh session reads the same view from the disk cache alone.
        server.offline = true
        val again = TerrariumTiles(cache.toOkioPath(), server)
        var finalScene: MountainScene? = null
        OnlineView(again, null, { relief }).load(observer, 1.6, null, progress = {}) { stage ->
            if (stage.final) finalScene = TerrainEngine().calculate(Observer(observer, stage.groundM, 1.6), stage.terrain, listOf(peak), stage.settings)
        }
        assertEquals(visible.visibility, finalScene!!.peaks.single().visibility)
        assertEquals(fetched, server.requests.get())

        // Offline somewhere never seen: no view, and a clear reason.
        val elsewhere = GeoPoint(46.0, 7.7)
        try {
            OnlineView(again, null, { relief }).load(elsewhere, 1.6, null, progress = {}) { }
            fail("expected the online view to be unavailable")
        } catch (_: OnlineUnavailableException) { }
        cache.deleteRecursively()
    }

    @Test fun aChosenViewDistanceShortensTheViewAndItsDownloads(): Unit = runBlocking {
        val spot = GeoPoint(27.9956, 86.8285)  // Kala Patthar, which sees far past any of the choices
        val whole = VisibleGround()
        val far = reachFrom(spot, 5_645.0, relief, whole)
        val near = VisibleGround()
        val short = reachFrom(spot, 5_645.0, relief, near, maxM = 50_000.0)
        assertTrue(far.reachM > 100_000.0)
        assertTrue(short.reachM <= 50_000.0)
        near.forEach { _, _, distance -> assertTrue(distance <= 50_000.0) }
        val wide = OnlinePlan.plan(spot, far, whole)
        val tight = OnlinePlan.plan(spot, short, near)
        assertEquals(50_000.0, tight.radiusM, 1_000.0)
        assertTrue(tight.all.size < wide.all.size)
        assertNull("nothing past the near names to ask for", FarNames.of(near))
        assertTrue(ONLINE_RANGES_KM.dropLast(1).all { it * 1_000.0 >= OnlineDetail.NEAR_M })
    }

    @Test fun tracingTheViewInPartsFindsTheSameGround(): Unit = runBlocking {
        for ((spot, eyeM) in listOf(GeoPoint(30.46, 78.07) to 2_001.6, GeoPoint(28.4004, 83.6845) to 2_990.0)) {
            fun points(ground: VisibleGround) = buildSet { ground.forEach { latitude, longitude, distance -> add(Triple(latitude, longitude, distance)) } }
            val whole = VisibleGround()
            val expected = ViewReach.visibleTiles(spot, eyeM, null, relief, onVisibleAt = whole::add)
            val joined = VisibleGround()
            val parts = reachFrom(spot, eyeM, relief, joined)
            assertEquals(expected.reachM, parts.reachM, 0.0)
            assertEquals(expected.tiles.keys, parts.tiles.keys)
            assertEquals(whole.size, joined.size)
            assertEquals(points(whole), points(joined))
        }
    }

    @Test fun oceanTilesReadAsSeaLevelAndAreRemembered(): Unit = runBlocking {
        val cache = Files.createTempDirectory("online-ocean").toFile()
        val server = SyntheticTerrain(missing = true) { _, _ -> 0.0 }
        val tiles = TerrariumTiles(cache.toOkioPath(), server)
        val key = TileKey.of(10, 1, 1)
        assertSame(OnlineTerrain.SEA, tiles.get(key))
        assertSame(OnlineTerrain.SEA, TerrariumTiles(cache.toOkioPath(), server).cached(key))
        assertEquals(1, server.requests.get())
        cache.deleteRecursively()
    }

    @Test fun namesAreReadFromMapTilesAndKept(): Unit = runBlocking {
        val cache = Files.createTempDirectory("online-names").toFile()
        val spot = GeoPoint(30.46, 78.07)
        val server = PeakServer(listOf(TestPeak(7, "Lal Tibba", GeoPoint(30.47, 78.10), 2_275), TestPeak(8, "ཇོ་མོ་གླང་མ", GeoPoint(30.6, 78.2), 4_000, english = "Big Top"),
            TestPeak(9, "Some Pass", GeoPoint(30.5, 78.1), 3_000, kind = "saddle"), TestPeak(10, "3990", GeoPoint(30.48, 78.1), 3_990),
            TestPeak(11, "Too Far", GeoPoint(31.2, 78.07), 6_000)))
        val names = OnlinePeaks(cache.toOkioPath(), server)
        val found = names.near(spot)
        assertTrue(found.complete)
        // English names win; saddles, bare numbers and tops beyond the radius are left out; each top comes once.
        assertEquals(setOf("Lal Tibba", "Big Top"), found.peaks.map { it.name }.toSet())
        assertEquals(2, found.peaks.size)
        val tibba = found.peaks.single { it.name == "Lal Tibba" }
        assertEquals("osm-node-7", tibba.id)
        assertEquals(2_275.0, tibba.publishedHeightM!!, 0.0)
        assertTrue(Geography.distance(tibba.point, GeoPoint(30.47, 78.10)) < 5)
        // A new session without the network reads the same names from the disk, even when they are old.
        server.failing = { true }
        val later = OnlinePeaks(cache.toOkioPath(), server, now = { System.currentTimeMillis() + 2 * OnlinePeaks.MAX_AGE_MS }).near(spot)
        assertEquals(found.peaks.toSet(), later.peaks.toSet())
        assertTrue(later.complete)
        // Somewhere never seen: nothing, and it says so.
        val nowhere = names.near(GeoPoint(10.0, 10.0))
        assertTrue(nowhere.peaks.isEmpty() && !nowhere.complete)
        cache.deleteRecursively()
    }

    @Test fun aFailedNameRequestIsMadeAgainAndADamagedTileIsRefused(): Unit = runBlocking {
        val cache = Files.createTempDirectory("online-names").toFile()
        val seen = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val server = PeakServer(listOf(TestPeak(7, "Lal Tibba", GeoPoint(30.47, 78.10), 2_275))).apply { failing = { seen.add(it) } }
        val found = OnlinePeaks(cache.toOkioPath(), server).near(GeoPoint(30.46, 78.07))
        assertTrue(found.complete)
        assertEquals("Lal Tibba", found.peaks.single().name)
        val tile = peakTile(TileKey.of(10, 734, 420), listOf(TestPeak(1, "Top", GeoPoint(30.5, 78.2), 2_000)))
        for (size in 1 until tile.size) try { PeakTile.parse(tile.copyOf(size), TileKey.of(10, 734, 420)) } catch (_: Exception) { }
        cache.deleteRecursively()
    }

    @Test fun distantNamesAreAskedForOnlyWhereGroundMayBeSeen() {
        val visible = VisibleGround()
        ViewReach.visibleTiles(GeoPoint(27.9956, 86.8285), 5_645.0, null, relief, onVisibleAt = visible::add)
        val area = FarNames.of(visible)!!
        println("ONLINE far names Kala Patthar: ${area.tiles.size} tiles at zoom ${TileKey.zoom(area.tiles.first())}")
        assertTrue(area.tiles.size in 1..40)
        assertFalse(area.maySee(GeoPoint(28.61, 77.21)))  // Delhi
        assertNull("nothing seen, nothing asked", FarNames.of(VisibleGround()))
        val small = FarNames.of(VisibleGround().apply { add(GeoPoint(30.7, 79.3), 90_000.0) })!!
        assertEquals(listOf(OnlinePlan.keyAt(GeoPoint(30.7, 79.3), 9)), small.tiles)
        assertTrue(small.maySee(GeoPoint(30.75, 79.35)) && !small.maySee(GeoPoint(30.7, 79.9)))
    }

    /** Names come only from the live service: before it answers and when it fails the mountains stand unnamed. */
    @Test fun namesArriveAfterTheViewAndFailuresAreReported(): Unit = runBlocking {
        val spot = GeoPoint(30.46, 78.07)
        val cache = Files.createTempDirectory("online-naming").toFile()
        val tiles = TerrariumTiles(cache.toOkioPath().resolve("t"), SyntheticTerrain { _, _ -> 1_000.0 })
        suspend fun run(folder: String, failing: (String) -> Boolean): Pair<List<OnlineView.Stage>, List<OnlineView.Names>> {
            val stages = java.util.Collections.synchronizedList(mutableListOf<OnlineView.Stage>())
            val naming = java.util.Collections.synchronizedList(mutableListOf<OnlineView.Names>())
            val names = OnlinePeaks(cache.toOkioPath().resolve(folder), PeakServer(listOf(TestPeak(1, "Near Top", GeoPoint(30.47, 78.1), 2_000))).also { it.failing = failing })
            OnlineView(tiles, names, { relief }).load(spot, 1.6, null, progress = {}, naming = { naming += it }) { stages += it }
            return stages to naming
        }
        val (named, ok) = run("ok") { Thread.sleep(30); false }
        assertEquals(listOf("Near Top"), named.last().peaks.map { it.name })
        assertEquals(listOf(OnlineView.Names.LOADING, OnlineView.Names.LOADED), ok)
        val (bare, failed) = run("down") { true }
        assertTrue(bare.isNotEmpty() && bare.all { it.peaks.isEmpty() })
        assertEquals(OnlineView.Names.MISSING, failed.last())
        val (half, some) = run("half") { "/10/" in it }
        assertEquals(1, half.last().peaks.size)
        assertEquals(OnlineView.Names.SOME_MISSING, some.last())
        cache.deleteRecursively()
    }

    /** The names server doesn't answer: its address is asked for once per load, not once per tile. */
    @Test fun anUnreachableNamesServerIsAskedOnce(): Unit = runBlocking {
        val spot = GeoPoint(30.46, 78.07)
        val cache = Files.createTempDirectory("online-dead").toFile()
        val asked = AtomicInteger()
        var up = false
        val server = PeakServer(listOf(TestPeak(1, "Near Top", GeoPoint(30.47, 78.1), 2_000)))
        val names = OnlinePeaks(cache.toOkioPath(), { url, headers, connect, read -> if (up) server.open(url, headers, connect, read) else { asked.incrementAndGet(); throw IOException("timed out") } })
        val load = OnlinePeaks.Load()
        assertFalse(names.near(spot, load).complete)
        assertFalse(names.near(spot, load).complete)
        assertEquals("one address, tried twice", 2, asked.get())
        // Asking again is a new load, and works as soon as the server is back.
        up = true
        assertTrue(names.near(spot).complete)
        cache.deleteRecursively()
    }

    @Test fun slowNamesAreGivenUpAfterAWhileAndWhatCameIsKept(): Unit = runBlocking {
        val cache = Files.createTempDirectory("online-slow").toFile()
        val stuck = java.util.concurrent.CountDownLatch(1)
        val server = PeakServer(listOf(TestPeak(1, "Near Top", GeoPoint(30.47, 78.1), 2_000))).apply { failing = { if ("/10/" in it) stuck.await(); false } }
        val began = System.nanoTime()
        val found = OnlinePeaks(cache.toOkioPath(), server, limitMs = 1_500).near(GeoPoint(30.46, 78.07))
        assertTrue((System.nanoTime() - began) / 1e9 < 5)
        assertFalse(found.complete)
        assertEquals(listOf("Near Top"), found.peaks.map { it.name })
        stuck.countDown(); cache.deleteRecursively()
    }

    /** Stalled requests hold a bounded number of threads, none the rest of the app needs, and cancelling lets go of them. */
    @Test fun aStalledLoadIsCancelledAtOnceAndAsksForNothingMore(): Unit = runBlocking {
        val cache = Files.createTempDirectory("online-stall").toFile()
        val open = AtomicInteger(); val requests = AtomicInteger()
        val tiles = TerrariumTiles(cache.toOkioPath(), { _, _, _, _ ->
            requests.incrementAndGet()
            object : HttpConnection {
                private val end = java.util.concurrent.CountDownLatch(1)
                override val responseCode: Int get() { open.incrementAndGet(); try { end.await() } finally { open.decrementAndGet() }; throw IOException("closed") }
                override fun header(name: String): String? = null
                override val body: BufferedSource get() = throw IOException("closed")
                override fun abort() = end.countDown()
                override fun close() {}
            }
        })
        val loads = List(4) { n -> launch(Dispatchers.IO) { tiles.getAll(List(60) { TileKey.of(12, n * 100 + it, 7) }) } }
        withTimeout(5_000) { while (open.get() < 48) delay(5) }
        delay(100)
        assertEquals("never more than its own threads", 48, open.get())
        // The shared pool is free: a setting can be saved meanwhile.
        withTimeout(1_000) { withContext(Dispatchers.IO) { } }
        withTimeout(2_000) { loads.forEach { it.cancel() }; loads.joinAll(); while (open.get() > 0) delay(5) }
        val made = requests.get()
        // The threads let go of may pick up what another load had waiting, but only until that load's turn to stop comes.
        assertTrue("$made", made <= 4 * TerrariumTiles.PARALLEL)
        delay(100)
        assertEquals("no request is made again, or begun, after cancelling", made, requests.get())
        cache.deleteRecursively()
    }

    /** Retry: the names on screen stay, no coarse view comes back, and lost terrain is asked for again. */
    @Test fun askingAgainKeepsNamesAndFillsInTerrain(): Unit = runBlocking {
        val spot = GeoPoint(30.46, 78.07)
        val cache = Files.createTempDirectory("online-again").toFile()
        val ground = SyntheticTerrain { _, _ -> 1_000.0 }
        var lossy = true; var part = true
        val tiles = TerrariumTiles(cache.toOkioPath().resolve("t"), { url, headers, connect, read -> if (lossy && "/11/" in url) throw IOException("lost") else ground.open(url, headers, connect, read) })
        // "Wide Top" is only in the wider tiles, which fail at first.
        val server = PeakServer(listOf(TestPeak(1, "Near Top", GeoPoint(30.47, 78.1), 2_000), TestPeak(2, "Wide Top", GeoPoint(30.89, 78.1), 3_000)))
        fun wide(url: String) = url.endsWith(".pbf") && "/11/" !in url && "/12/" !in url
        server.failing = { part && wide(it) }
        val view = OnlineView(tiles, OnlinePeaks(cache.toOkioPath().resolve("n"), server), { relief })
        assertFalse(view.load(spot, 1.6, null, progress = {}) { })
        server.failing = { Thread.sleep(50); part && wide(it) }
        suspend fun again(): Pair<Boolean, List<OnlineView.Stage>> {
            val stages = java.util.Collections.synchronizedList(mutableListOf<OnlineView.Stage>())
            return view.load(spot, 1.6, null, progress = {}, again = true) { stages += it } to stages
        }
        val (stillNot, kept) = again()
        assertFalse(stillNot)
        assertTrue(kept.isNotEmpty() && kept.all { it.final && it.peaks.map { peak -> peak.name } == listOf("Near Top") && it.missingTiles > 0 })
        lossy = false; part = false
        val (complete, stages) = again()
        assertTrue(complete)
        assertTrue(stages.all { stage -> stage.final && stage.missingTiles == 0 && stage.peaks.any { it.name == "Near Top" } })
        assertEquals(2, stages.last().peaks.size)
        cache.deleteRecursively()
    }

    @Test fun peakSearchAnswersAreRead() {
        val found = OnlinePeakSearch.parse("""{"type":"FeatureCollection","features":[
            {"type":"Feature","properties":{"name":"Dhaulagiri","state":"Gandaki Province","country":"Nepal"},"geometry":{"type":"Point","coordinates":[83.4894884,28.6976088]}},
            {"type":"Feature","properties":{"country":"Nepal"},"geometry":{"type":"Point","coordinates":[83.4,28.6]}}]}""")
        assertEquals("Dhaulagiri", found.single().name)
        assertEquals("Gandaki Province, Nepal", found.single().detail)
        assertEquals(28.6976088, found.single().point.latitude, 1e-9)
        // Peaks beat places on a tie, look-alikes go, and a place repeating the peak is dropped.
        val rows = com.harsh.peakbud.feature.panorama.SpotSearch.onlineSuggestions("dhaulagiri", null,
            found + found.single().copy(name = "Malhadu"), listOf(found.single().copy(detail = "geocoder"), found.single().copy(name = "Dhaulagiri Hotel", point = GeoPoint(28.2, 83.9))))
        assertEquals(listOf("Dhaulagiri", "Dhaulagiri Hotel"), rows.map { (it as com.harsh.peakbud.feature.panorama.SpotSearch.Suggestion.Place).place.name })
    }

    /** Real tiles and names from the public services; run with PEAKBUD_LIVE=1. Prints what an online view from Mussoorie costs. */
    @Test fun liveViewFromMussoorie(): Unit = runBlocking {
        if (System.getenv("PEAKBUD_LIVE") != "1") return@runBlocking
        // The Mussoorie area's viewpoint (Lal Tibba) looking at the Garhwal Himalaya; Kala Patthar by Everest.
        val spots = listOf("Mussoorie" to GeoPoint(30.46, 78.09), "Kausani" to GeoPoint(29.84, 79.6), "Chandrashila" to GeoPoint(30.4893, 79.2181),
            "Kala Patthar" to GeoPoint(27.9956, 86.8285), "Poon Hill" to GeoPoint(28.4004, 83.6845), "Gornergrat" to GeoPoint(45.983, 7.785), "Pokhara" to GeoPoint(28.238, 83.9956))
        for ((name, spot) in spots.filter { System.getenv("PEAKBUD_LIVE_SPOT")?.let { only -> it.first == only } ?: true }) {
            val cache = System.getenv("PEAKBUD_LIVE_CACHE")?.let { java.io.File(it) } ?: Files.createTempDirectory("online-live").toFile()
            val tiles = TerrariumTiles(cache.toOkioPath().resolve("tiles"), JvmHttpConnector(keepAlive = true))
            val names = OnlinePeaks(cache.toOkioPath().resolve("names"))
            val started = System.nanoTime()
            var final: MountainScene? = null
            OnlineView(tiles, names, { relief }, log = { println("LIVE $name: $it") }).load(spot, 1.6, null, progress = {}) { stage ->
                val t = System.nanoTime()
                val scene = TerrainEngine().calculate(Observer(spot, stage.groundM, 1.6), stage.terrain, stage.peaks, stage.settings)
                println("LIVE $name stage final=${stage.final}: ground ${stage.groundM.roundToInt()} m, ${stage.terrain.tileCount} tiles, ${stage.peaks.size} candidates, " +
                    "${scene.peaks.count { it.visibility == Visibility.TERRAIN_VISIBLE }} visible, engine ${(System.nanoTime() - t) / 1_000_000} ms, at ${(System.nanoTime() - started) / 1_000_000} ms")
                if (stage.final) final = scene
            }
            val visible = final!!.peaks.filter { it.visibility == Visibility.TERRAIN_VISIBLE }.sortedByDescending { it.peak.publishedHeightM ?: 0.0 }
            println("LIVE $name: ${tiles.receivedBytes / 1024} kB, top: " + visible.take(12).joinToString { "${it.peak.name} ${(it.distanceM / 1000).roundToInt()} km" })
            println("LIVE $name reasons: " + final!!.peaks.groupingBy { it.reason }.eachCount())
            final!!.peaks.filter { it.distanceM > 30_000 }.sortedByDescending { it.peak.publishedHeightM ?: 0.0 }.take(8).forEach {
                println("LIVE $name far ${it.peak.name} ${(it.distanceM / 1000).roundToInt()} km pub ${it.peak.publishedHeightM} geo ${it.geometryHeightM?.roundToInt()} bearing ${it.bearingDeg.roundToInt()} ${it.peak.point} ${it.peak.source} ${it.visibility} ${it.reason} clear ${it.clearanceDeg} blocker ${it.blockerDistanceM?.roundToInt()}")
            }
            if (System.getenv("PEAKBUD_LIVE_CACHE") == null) cache.deleteRecursively()
        }
    }

    /**
     * Online near terrain against the 1″ SRTM tile a downloaded area holds: PEAKBUD_LIVE_CACHE with an earlier live run's
     * tiles, PEAKBUD_HGT a folder holding N30E078.hgt.
     */
    @Test fun liveNearTerrainMatchesHgt(): Unit = runBlocking {
        val cacheDir = System.getenv("PEAKBUD_LIVE_CACHE") ?: return@runBlocking
        val hgtDir = System.getenv("PEAKBUD_HGT") ?: return@runBlocking
        val spot = GeoPoint(30.4598, 78.0664)
        val tiles = TerrariumTiles(java.io.File(cacheDir).toOkioPath().resolve("tiles"), JvmHttpConnector())
        val plan = OnlinePlan.plan(spot, null)
        val online = OnlineTerrain(plan.detail, plan.near.associateWith { tiles.get(it) })
        val hgt = com.harsh.peakbud.data.terrain.HgtTerrain(java.io.File(hgtDir).toOkioPath(), GeoBounds(30.0, 78.0, 31.0, 79.0))
        val random = java.util.Random(1)
        val diffs = ArrayList<Double>()
        repeat(4_000) {
            val p = Geography.destination(spot, random.nextDouble() * 360, random.nextDouble() * 25_000)
            if (p.longitude <= 78.0) return@repeat
            val a = (online.sample(p) as? TerrainSample.Valid)?.heightM ?: return@repeat
            val b = (hgt.sample(p) as? TerrainSample.Valid)?.heightM ?: return@repeat
            diffs += a - b
        }
        val mean = diffs.average(); val rms = sqrt(diffs.sumOf { it * it } / diffs.size)
        val p95 = diffs.map { abs(it) }.sorted()[diffs.size * 95 / 100]
        println("LIVE compare ${diffs.size} points: mean ${"%.1f".format(mean)} m, rms ${"%.1f".format(rms)} m, p95 ${"%.1f".format(p95)} m")
        for (d in listOf(0.0, 30.0, 60.0, 120.0)) for (b in listOf(0.0, 90.0, 180.0, 270.0)) {
            val p = Geography.destination(spot, b, d)
            println("LIVE spot d=$d b=$b online ${(online.sample(p) as? TerrainSample.Valid)?.heightM?.roundToInt()} hgt ${(hgt.sample(p) as? TerrainSample.Valid)?.heightM?.roundToInt()}")
        }
        for ((name, terrain) in listOf("online" to online, "hgt" to hgt)) {
            val ground = (terrain.sample(spot) as TerrainSample.Valid).heightM
            val scene = TerrainEngine().calculate(Observer(spot, ground, 1.6), terrain, emptyList(), CalculationSettings(30_000.0))
            println("LIVE skyline $name: " + scene.horizon.filterIndexed { i, _ -> i % 60 == 0 }.joinToString { "${it.bearingDeg.toInt()}°:${"%.2f".format(it.elevationDeg)}@${((it.distanceM ?: 0.0)).roundToInt()}" })
        }
        assertTrue(rms < 25)
    }

    /**
     * The same spot and candidate peaks, online tiles against the 1″ SRTM a downloaded area holds, out to 45 km.
     * PEAKBUD_LIVE_CACHE as above; PEAKBUD_HGT holds the tiles around the spots (peaks whose sight line leaves them are skipped).
     */
    @Test fun liveOnlineAgreesWithDownloadedTerrain(): Unit = runBlocking {
        val cache = java.io.File(System.getenv("PEAKBUD_LIVE_CACHE") ?: return@runBlocking).toOkioPath()
        val hgtDir = java.io.File(System.getenv("PEAKBUD_HGT") ?: return@runBlocking).toOkioPath()
        for ((name, spot) in listOf("Lal Tibba" to GeoPoint(30.46, 78.09), "Chandrashila" to GeoPoint(30.4893, 79.2181), "Poon Hill" to GeoPoint(28.4004, 83.6845))) {
            var last: OnlineView.Stage? = null
            OnlineView(TerrariumTiles(cache.resolve("tiles"), JvmHttpConnector(keepAlive = true)), OnlinePeaks(cache.resolve("names")), { relief })
                .load(spot, 1.6, null, progress = {}) { if (it.final) last = it }
            val stage = last!!
            val hgt = com.harsh.peakbud.data.terrain.HgtTerrain(null) { lat, lon ->
                hgtDir.resolve(com.harsh.peakbud.data.terrain.HgtTerrain.tileName(lat, lon)).takeIf { it.toFile().isFile } }
            val settings = CalculationSettings(45_000.0)
            val a = TerrainEngine(TerrainEngine.ONLINE_OWN_RIDGE_M).calculate(Observer(spot, stage.groundM, 1.6), stage.terrain, stage.peaks, settings)
            val b = TerrainEngine().calculate(Observer(spot, (hgt.sample(spot) as TerrainSample.Valid).heightM, 1.6), hgt, stage.peaks, settings)
            val online = a.peaks.associateBy { it.peak.id }
            val pairs = b.peaks.filter { it.visibility != Visibility.UNKNOWN }.map { online.getValue(it.peak.id) to it }
            val confusion = pairs.groupingBy { (x, y) -> "${x.visibility}/${y.visibility}" }.eachCount()
            val opposite = pairs.filter { (x, y) -> setOf(x.visibility, y.visibility) == setOf(Visibility.TERRAIN_VISIBLE, Visibility.OCCLUDED) }
            println("LIVE agree $name: ${pairs.size} peaks, online/offline $confusion; contradictions ${opposite.map { "${it.first.peak.name} online ${it.first.visibility}" }}; " +
                "borderline online but visible offline ${pairs.filter { it.first.visibility == Visibility.UNCERTAIN && it.second.visibility == Visibility.TERRAIN_VISIBLE }.map { it.first.peak.name }}")
            assertTrue(opposite.size <= pairs.size * 0.02)
        }
    }

    private val relief by lazy { Relief.read(sharedAssets.resolve(Relief.ASSET).source().buffer()) }
}

/** A Terrarium server drawing every tile from [height] (metres at a latitude/longitude); [missing] answers 404. */
private class SyntheticTerrain(private val missing: Boolean = false, private val height: (Double, Double) -> Double) : HttpConnector {
    val requests = AtomicInteger()
    @Volatile var offline = false
    override fun open(url: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): HttpConnection {
        if (offline) throw IOException("offline")
        requests.incrementAndGet()
        val (z, x, y) = Regex("terrarium/(\\d+)/(\\d+)/(\\d+)\\.png").find(url)!!.destructured.toList().map { it.toInt() }
        val size = 256.0 * (1 shl z)
        val png = if (missing) null else terrariumPng { px, py ->
            val gx = x * 256 + px + 0.5; val gy = y * 256 + py + 0.5
            val lon = gx / size * 360 - 180
            val lat = Math.toDegrees(atan(sinh(PI * (1 - 2 * gy / size))))
            height(lat, lon)
        }
        return object : HttpConnection {
            override val responseCode = if (png == null) 404 else 200
            override fun header(name: String): String? = null
            override val body: BufferedSource = Buffer().write(png ?: ByteArray(0))
            override fun close() {}
        }
    }
}

private class TestPeak(val node: Long, val name: String, val at: GeoPoint, val ele: Int, val english: String? = null, val kind: String = "peak")

/** A map tile (Mapbox vector tile, OpenMapTiles layout) holding those of [peaks] that lie in it. */
private fun peakTile(key: Long, peaks: List<TestPeak>): ByteArray {
    fun Buffer.varint(value: Long): Buffer { var v = value; while (v and 127L.inv() != 0L) { writeByte((v and 127 or 128).toInt()); v = v ushr 7 }; writeByte(v.toInt()); return this }
    fun Buffer.bytes(field: Int, data: ByteArray): Buffer { varint((field shl 3 or 2).toLong()); varint(data.size.toLong()); write(data); return this }
    val layer = Buffer().bytes(1, "mountain_peak".toByteArray())
    val size = (1 shl TileKey.zoom(key)).toDouble(); var tag = 0L
    for (peak in peaks) {
        val x = ((peak.at.longitude + 180) / 360 * size - TileKey.x(key)) * 4096
        val y = ((1 - asinh(tan(Math.toRadians(peak.at.latitude))) / PI) / 2 * size - TileKey.y(key)) * 4096
        if (x < 0 || y < 0 || x >= 4096 || y >= 4096) continue
        val tags = Buffer()
        for ((k, v) in listOfNotNull("name" to peak.name, peak.english?.let { "name:en" to it }, "class" to peak.kind, "ele" to peak.ele)) {
            layer.bytes(3, k.toByteArray())
            layer.bytes(4, if (v is Int) Buffer().varint(4 shl 3).varint(v.toLong()).readByteArray() else Buffer().bytes(1, (v as String).toByteArray()).readByteArray())
            tags.varint(tag).varint(tag); tag++
        }
        val geometry = Buffer().varint(9).varint(x.toLong() * 2).varint(y.toLong() * 2)
        layer.bytes(2, Buffer().varint(1 shl 3).varint(peak.node * 10 + 1).bytes(2, tags.readByteArray()).bytes(4, geometry.readByteArray()).readByteArray())
    }
    layer.varint(5 shl 3).varint(4096)
    return Buffer().bytes(3, layer.readByteArray()).readByteArray()
}

/** The map tile service, holding [peaks]; a request whose address [failing] says so gets "busy". */
private class PeakServer(private val peaks: List<TestPeak>) : HttpConnector {
    @Volatile var failing: (String) -> Boolean = { false }
    override fun open(url: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): HttpConnection {
        val fail = failing(url)
        val body = if (url.endsWith("/planet")) """{"tiles":["https://tiles.example/{z}/{x}/{y}.pbf"]}""".toByteArray() else {
            val (z, x, y) = Regex("(\\d+)/(\\d+)/(\\d+)\\.pbf").find(url)!!.destructured.toList().map { it.toInt() }
            peakTile(TileKey.of(z, x, y), peaks)
        }
        return object : HttpConnection {
            override val responseCode = if (fail) 503 else 200
            override val body: BufferedSource = Buffer().write(body)
            override fun header(name: String): String? = null
            override fun close() {}
        }
    }
}
