package com.harsh.peakbud.core

import com.harsh.peakbud.core.geo.Atmosphere
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.geo.Horizon
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.data.peaks.SAME_NAME_M
import com.harsh.peakbud.data.peaks.WorldPeaks
import com.harsh.peakbud.data.peaks.mergePeaks
import com.harsh.peakbud.data.peaks.spellingKey
import com.harsh.peakbud.data.peaks.withoutRespelled
import com.harsh.peakbud.data.peaks.normalizedName
import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.data.terrain.Relief
import com.harsh.peakbud.data.terrain.Terrarium
import com.harsh.peakbud.core.terrain.TerrainEngine
import com.harsh.peakbud.core.projection.PanoramaOutline
import com.harsh.peakbud.core.projection.toLabel
import com.harsh.peakbud.platform.writeBytes
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.math.*
import okio.Buffer
import okio.Path.Companion.toPath
import okio.buffer
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Long views without a fixed range: how far ground can be seen (horizon geometry), what detail distant terrain needs
 * (angular resolution), Terrarium tiles, the terrain pool's precedence, the bundled world peaks, and clear-day haze.
 */
class LongRangeTest {
    // Reach from geometry

    @Test fun reachFormulaMatchesKnownHorizonDistances() {
        // Geometric horizon of 8,000 m: √(2Rh) ≈ 319 km (the "3.57 √h km" rule); refraction k = 0.13 stretches it by 1/√(1 − k).
        assertEquals(319_300.0, Horizon.distanceM(8_000.0, k = 0.0), 500.0)
        assertEquals(342_300.0, Horizon.reachM(0.0, 8_000.0), 500.0)
        assertEquals(Horizon.distanceM(8_000.0, 0.0) / sqrt(1 - Geography.REFRACTION_K), Horizon.reachM(0.0, 8_000.0), 50.0)
        // A 2 m eye on the shore sees about 5 km of sea; heights add as two horizon distances.
        assertEquals(5_400.0, Horizon.distanceM(2.0), 100.0)
        assertEquals(Horizon.distanceM(2_000.0) + Horizon.distanceM(7_816.0), Horizon.reachM(2_000.0, 7_816.0), 1e-6)
        // The only hard bound: nothing on Earth can be seen past the horizon of Everest from the eye.
        assertEquals(360_100.0, Horizon.limitM(0.0), 500.0)
        assertEquals(720_200.0, Horizon.limitM(Horizon.HIGHEST_GROUND_M), 1_000.0)
        assertEquals(0.0, Horizon.distanceM(-400.0), 0.0)
    }

    private fun relief(height: (lat: Int, lon: Int) -> Int?): Relief {
        val tiles = HashMap<Pair<Int, Int>, Pair<IntArray, IntArray>>()
        for (lat in 40..52) for (lon in 0..16) {
            val metres = height(lat, lon) ?: continue
            val stored = ((metres + Relief.BASE_M) / Relief.STEP_M).toInt()
            tiles[lat to lon] = IntArray(64) { stored } to IntArray(64) { stored }
        }
        return Relief.read(Buffer().write(gzip(Relief.encode(tiles))))
    }

    @Test fun reachIsWorkedOutPerDirectionFromTheReliefTable() {
        // A spot on the shore at 2 m. East: a 4,000 m range 250 to 330 km away (lon 10 to 11). West: 1,000 m hills at a
        // similar distance. Everything else is sea.
        val spot = GeoPoint(46.5, 6.8)
        val table = relief { lat, lon -> if (lat != 46) null else when (lon) { 10 -> 4_000; 3 -> 1_000; 4 -> 200; else -> null } }
        val result = ViewReach.visibleTiles(spot, 2.0, null, table, rangeM = null)
        // 4,100 m (with the summit margin) shows out to √(2R′·2) + √(2R′·4100) ≈ 250 km: the range's near edge only.
        val east = Geography.distance(spot, GeoPoint(46.5, 10.0))
        assertTrue("N46E010.hgt" in result.tiles)
        assertEquals(east, result.tiles.getValue("N46E010.hgt"), 5_000.0)
        assertTrue(result.reachM <= Horizon.reachM(2.0, 4_000.0 + ViewReach.SUMMIT_MARGIN_M) + 1.0)
        assertTrue(result.reachM > 240_000)
        // West: 1,100 m drops below the horizon beyond about 125 km; those hills are farther, so nothing there is planned.
        assertFalse("N46E003.hgt" in result.tiles)
        assertFalse("N46E004.hgt" in result.tiles)
        // Twice as high an eye sees farther east, never beyond the horizon sum.
        val high = ViewReach.visibleTiles(spot, 1_500.0, null, table, rangeM = null)
        assertTrue("N46E003.hgt" in high.tiles)
        assertTrue(high.reachM <= Horizon.reachM(1_500.0, 4_100.0) + 1.0)
    }

    @Test fun stoppingBoundIsTheHighestAngleAnyFartherGroundCanReach() {
        val r = Horizon.effectiveRadiusM()
        fun angle(eye: Double, h: Double, d: Double) = (h - d * d / (2 * r) - eye) / d
        for ((eye, h, from) in listOf(Triple(2_000.0, 7_000.0, 50_000.0), Triple(2_000.0, 500.0, 10_000.0), Triple(2_000.0, 500.0, 300_000.0))) {
            val best = (0..4000).maxOf { angle(eye, h, from + it * 250.0) }
            assertEquals(best, ViewReach.maxAngleFrom(eye, h, from), 1e-6)
        }
        assertEquals(Double.NEGATIVE_INFINITY, ViewReach.maxAngleFrom(10.0, Double.NEGATIVE_INFINITY, 1.0), 0.0)
    }

    // Haze

    @Test fun hazeModelFollowsKoschmiederAndThinsWithHeight() {
        // Horizontal at sea level, the meteorological range is where contrast falls to 2 %.
        assertEquals(Atmosphere.CONTRAST_THRESHOLD, Atmosphere.contrast(0.0, 0.0, 23_000.0, 23_000.0), 0.002)
        // A sight line from 2,000 m to Nanda Devi 190 km away crosses little haze: seen in "clear" air, not in "hazy".
        assertTrue(Atmosphere.visible(2_002.0, 7_816.0, 190_000.0, Atmosphere.CLEAR_RANGE_M))
        assertFalse(Atmosphere.visible(2_002.0, 7_816.0, 190_000.0, Atmosphere.HAZY_RANGE_M))
        assertTrue(Atmosphere.needsClearAir(2_002.0, 7_816.0, 190_000.0))
        // From the plains at 220 m the same range, 290 km off, stays hidden even in clear air.
        assertFalse(Atmosphere.visible(220.0, 6_316.0, 290_000.0, Atmosphere.CLEAR_RANGE_M))
        // A ridge 10 km away shows through ordinary haze.
        assertFalse(Atmosphere.needsClearAir(2_000.0, 2_500.0, 10_000.0))
        // 16 Simpson intervals agree with 256 to well under 1 %.
        for ((eye, target, d) in listOf(Triple(2_000.0, 7_816.0, 190_000.0), Triple(200.0, 6_000.0, 300_000.0), Triple(0.0, 0.0, 23_000.0))) {
            val fine = Atmosphere.opticalDepth(eye, target, d, 23_000.0, steps = 256)
            assertEquals(fine, Atmosphere.opticalDepth(eye, target, d, 23_000.0), fine * 0.01)
        }
    }

    @Test fun clearAirLeavesOutGroundOnlyExceptionalDaysReveal() {
        // A spot on the plains at 220 m with a 6,000 m range 250 km east: in line of sight, but never through clear air.
        val spot = GeoPoint(46.5, 6.8)
        val table = relief { lat, lon -> if (lat != 46) null else when (lon) { 6 -> 200; 7 -> 200; 8 -> 200; 9 -> 200; 10 -> 6_000; else -> null } }
        assertTrue("N46E010.hgt" in ViewReach.visibleTiles(spot, 220.0, null, table, rangeM = null).tiles)
        assertFalse("N46E010.hgt" in ViewReach.visibleTiles(spot, 220.0, null, table).tiles)
        // From a 2,500 m hill top the same range is in view on clear days.
        assertTrue("N46E010.hgt" in ViewReach.visibleTiles(spot, 2_500.0, null, table).tiles)
    }

    // Detail by angular size

    @Test fun detailIsTheCoarsestThatStaysUnderOnePixel() {
        // One pixel at the default zoom: 100° across 2,400 px.
        assertEquals(Math.toRadians(100.0 / 2400), FarDetail.PIXEL_RAD, 1e-12)
        assertEquals(3, FarDetail.postingArcSec(50_000.0))      // 36 m per pixel: the finest a far view keeps
        assertEquals(4, FarDetail.postingArcSec(190_000.0))     // 138 m: 4″ (124 m) fits, 5″ (154 m) doesn't
        assertEquals(6, FarDetail.postingArcSec(300_000.0))     // 218 m: 6″ (185 m); 8″ (247 m) is too coarse
        assertEquals(12, FarDetail.postingArcSec(600_000.0))
        // Never coarser than one pixel at that distance, at any distance.
        var previous = 0
        for (d in (10..725).map { it * 1_000.0 }) {
            val p = FarDetail.postingArcSec(d)
            assertTrue(p >= previous); previous = p
            assertTrue(p == FarDetail.FINEST_ARC_SEC || p * FarDetail.ARC_SECOND_M <= d * FarDetail.PIXEL_RAD)
        }
        // Zoom: the coarsest whose pixels are no wider than a post, at every latitude (the latitude cancels).
        for (p in FarDetail.POSTINGS.take(12)) {
            val z = FarDetail.zoom(p)
            for (lat in listOf(0.0, 30.0, 46.0, 59.0)) {
                val pixel = Terrarium.EQUATOR_M * cos(Math.toRadians(lat)) / (256 shl z)
                val post = p * FarDetail.ARC_SECOND_M * cos(Math.toRadians(lat))
                assertTrue("zoom $z for $p″", pixel <= post + 1e-6)
                assertTrue("zoom ${z - 1} would do for $p″", Terrarium.EQUATOR_M * cos(Math.toRadians(lat)) / (256 shl (z - 1)) > post)
            }
        }
        assertEquals(11, FarDetail.zoom(3)); assertEquals(11, FarDetail.zoom(4)); assertEquals(10, FarDetail.zoom(6)); assertEquals(9, FarDetail.zoom(12))
    }

    // Terrarium tiles

    @Test fun terrariumPngsDecodeToHeights() {
        // Varied heights so the encoder uses all its scanline filters; sub-metre steps check the blue byte.
        fun height(x: Int, y: Int) = -10_000.0 + x * 37.25 + y * 51.5 + ((x * 7919 + y * 104729) % 97) / 4.0
        for (alpha in listOf(false, true)) {
            val decoded = Terrarium.decode(terrariumPng(alpha) { x, y -> height(x, y) })
            for (y in 0 until 256) for (x in 0 until 256) assertEquals(height(x, y), decoded[y * 256 + x].toDouble(), 1.0 / 256)
        }
        assertThrows(IllegalArgumentException::class.java) { Terrarium.decode("not a png".encodeToByteArray()) }
        assertEquals("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/11/1478/842.png", Terrarium.url(11, 1478, 842))
    }

    @Test fun terrariumTilesResampleToAnHgtGrid() {
        // Height = the global pixel column at zoom 9, so interpolated posts can be checked exactly; west of 79° is sea.
        val zoom = 9
        val tiles = Terrarium.tilesFor(30, 79, zoom)
        assertTrue(tiles.size in 4..9)
        val heights = { x: Int, y: Int -> FloatArray(256 * 256) { i -> (x * 256 + i % 256 + 0.5f) - Terrarium.pixelX(79.0, zoom).toFloat() } }
        val grid = Terrarium.resample(30, 79, 30, zoom) { x, y -> if ((x to y) in tiles) heights(x, y) else null }
        val side = 121
        assertEquals(side * side * 2, grid.size)
        fun post(r: Int, c: Int) = ((grid[(r * side + c) * 2].toInt() shl 8) or (grid[(r * side + c) * 2 + 1].toInt() and 255))
        for (c in listOf(0, 1, 60, 120)) {
            val expected = Terrarium.pixelX(79.0 + c / 120.0, zoom) - Terrarium.pixelX(79.0, zoom)
            assertEquals(expected.roundToInt(), post(60, c))
        }
        assertEquals("sea depths are written as the sea surface", 0, post(0, 0))
        // A missing source tile leaves voids rather than flat ground.
        val holes = Terrarium.resample(30, 79, 30, zoom) { _, _ -> null }
        assertEquals(Short.MIN_VALUE.toInt(), ((holes[0].toInt() shl 8) or (holes[1].toInt() and 255)).toShort().toInt())
        // The planned sources of a far tile are exactly these.
        val plan = FarViewPlan(area(), "x", GeoBounds(30.0, 79.0, 31.0, 80.0), GeoBounds(30.0, 79.0, 31.0, 80.0), listOf("N30E079.hgt"),
            mapOf("N30E079.hgt" to TileDetail(zoom, 30)))
        assertEquals(tiles.map { (x, y) -> Triple(zoom, x, y) }.toSet(), plan.sources)
        assertEquals(HgtTerrain.gridBytes(30), plan.installedBytes)
    }

    // The terrain pool

    private fun area() = RegionPack("/regions/a".toPath(), "a", "a", "1", GeoBounds(30.0, 78.0, 31.0, 79.0),
        GeoBounds(30.43, 78.04, 30.49, 78.10), 30_000.0, GeoPoint(30.46, 78.07), 0.0, "test",
        listOf(PackFile("terrain/N30E078.hgt", HgtTerrain.ONE_ARC_SECOND_BYTES, "0".repeat(64))))

    private fun grid(side: Int, height: Int) = ByteArray(side * side * 2).also { bytes ->
        for (i in 0 until side * side) { bytes[i * 2] = (height shr 8).toByte(); bytes[i * 2 + 1] = height.toByte() }
    }
    private fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun install(store: RegionStore, id: String, tiles: Map<String, ByteArray>, terrain: GeoBounds, far: Boolean): RegionPack {
        fun bounds(b: GeoBounds) = JSONObject().put("south", b.south).put("west", b.west).put("north", b.north).put("east", b.east)
        val files = tiles.mapKeys { "terrain/${it.key}" } + mapOf("peaks.json" to "[]".toByteArray(), "attribution.txt" to "Synthetic.".toByteArray())
        val manifest = JSONObject().put("schemaVersion", 1).put("id", id).put("name", id).put("version", "1")
            .put("horizontalCrs", "EPSG:4326").put("verticalDatum", "EGM96").put("radiusM", 1_000.0).put("terrainBounds", bounds(terrain))
            .put("observerBounds", bounds(GeoBounds(30.45, 78.06, 30.47, 78.08)))
            .put("viewpoint", JSONObject().put("latitude", 30.46).put("longitude", 78.07)).put("source", "TEST ONLY")
            .put("files", JSONArray(files.map { (path, data) -> JSONObject().put("path", path).put("size", data.size).put("sha256", hash(data)) }))
        if (far) manifest.put("kind", "far").put("extends", "area")
        return store.installPrepared(manifest.toString()) { staging, _ ->
            files.forEach { (path, data) -> staging.resolve(path).also { it.parent!!.toFile().mkdirs() }.writeBytes(data) }
        }
    }

    @Test fun nearDetailWinsOverCoarseInThePool() {
        val root = Files.createTempDirectory("peakbud-pool").toFile()
        try {
            val store = RegionStore(root.resolve("installed"))
            val area = install(store, "area", mapOf("N30E078.hgt" to grid(3601, 100)), GeoBounds(30.0, 78.0, 31.0, 79.0), far = false)
            // Two far packs hold N30E079: one at 3″, one at 12″; a third holds N31E079 only at 30″.
            install(store, "far-coarse", mapOf("N30E079.hgt" to grid(301, 300), "N30E078.hgt" to grid(301, 999)), GeoBounds(30.0, 78.0, 31.0, 80.0), far = true)
            install(store, "far-fine", mapOf("N30E079.hgt" to grid(1201, 200)), GeoBounds(30.0, 79.0, 31.0, 80.0), far = true)
            install(store, "far-other", mapOf("N31E079.hgt" to grid(121, 400)), GeoBounds(31.0, 79.0, 32.0, 80.0), far = true)
            val view = store.viewTerrain(area, area.viewpoint, store.installed())
            view.terrain.use { terrain ->
                assertEquals("the area's own 1″ tile beats a coarse copy", TerrainSample.Valid(100.0), terrain.sample(GeoPoint(30.5, 78.5)))
                assertEquals("3″ beats 12″", TerrainSample.Valid(200.0), terrain.sample(GeoPoint(30.5, 79.5)))
                assertEquals("30″ where nothing finer exists", TerrainSample.Valid(400.0), terrain.sample(GeoPoint(31.5, 79.5)))
            }
            assertEquals(setOf("N30E078.hgt", "N30E079.hgt", "N31E079.hgt"), view.tiles)
        } finally { root.deleteRecursively() }
    }

    // Peaks

    private fun peak(id: String, name: String, lat: Double, lon: Double, height: Double? = null) = Peak(id, name, GeoPoint(lat, lon), height, "test")

    @Test fun worldPeaksMergeWithoutDuplicatingAreaPeaks() {
        val local = listOf(peak("osm-1", "Bandarpunch", 30.9990, 78.5420), peak("osm-2", "Kala Nag", 31.0200, 78.5700, 6387.0),
            peak("osm-3", "Unnamed top", 31.1000, 78.6000, 5000.0))
        val world = listOf(
            peak("wikidata-Q1", "Bandarpunch", 31.0100, 78.5500, 6316.0),       // same name, ~1.4 km off (arc-minute coordinates)
            peak("wikidata-Q2", "Kalanag", 31.0210, 78.5710, 6387.0),           // other spelling, 150 m off: same summit
            peak("wikidata-Q3", "Mount Bandarpunch", 31.0150, 78.5500, 6316.0), // "Mount" dropped: same name, 1.9 km off
            peak("wikidata-Q4", "Bandarpunch", 31.0500, 78.5400, 6100.0),       // same name, 5.7 km off: a different summit
            peak("wikidata-Q5", "Swargarohini", 31.0844, 78.5161, 6252.0))
        val merged = mergePeaks(local, world)
        assertEquals(listOf("osm-1", "osm-2", "osm-3", "wikidata-Q4", "wikidata-Q5"), merged.map { it.id })
        // The area's record wins, taking the world list's height where it had none.
        assertEquals(6316.0, merged.first { it.id == "osm-1" }.publishedHeightM!!, 0.0)
        assertEquals(6387.0, merged.first { it.id == "osm-2" }.publishedHeightM!!, 0.0)
        assertEquals("bandarpunch", normalizedName("Mt. Bandarpunch"))
        assertEquals("kalanag", normalizedName("Kala-Nag"))
        assertTrue(Geography.distance(GeoPoint(30.999, 78.542), GeoPoint(31.015, 78.55)) < SAME_NAME_M)
        assertSame(local, mergePeaks(local, emptyList()))
    }

    @Test fun worldPeakListParsesAndQueriesByBox() {
        val text = WorldPeaks.encode(listOf(peak("wikidata-Q1", "North", 31.0, 78.0, 5000.0) to 800.0,
            peak("wikidata-Q2", "South", 29.0, 78.0) to null, peak("wikidata-Q3", "East", 30.0, 81.0, 4000.0) to 100.0))
        val list = WorldPeaks.read(Buffer().write(gzip(text.encodeToByteArray())))
        assertEquals(3, list.size)
        assertEquals(listOf("North"), list.within(GeoBounds(30.5, 77.0, 31.5, 79.0)).map { it.name })
        assertEquals(listOf("South", "North"), list.within(GeoBounds(28.0, 77.0, 32.0, 79.0)).map { it.name })
        assertNull(list.within(GeoBounds(28.0, 77.0, 30.0, 79.0)).single().publishedHeightM)
        assertEquals("https://www.wikidata.org/wiki/Q3", list.within(GeoBounds(29.5, 80.5, 30.5, 81.5)).single().source)
        assertThrows(IllegalArgumentException::class.java) { WorldPeaks.read(Buffer().write(gzip("nope\n".encodeToByteArray()))) }
    }

    @Test fun bundledWorldPeaksNameTheGarhwalHimalaya() {
        val list = WorldPeaks.read(sharedAssets.resolve(WorldPeaks.ASSET).source().buffer())
        assertTrue(list.size in 10_000..60_000)
        val garhwal = list.within(GeoBounds(30.0, 78.3, 31.2, 80.2)).associateBy { it.name }
        for (name in listOf("Nanda Devi", "Kamet", "Chaukhamba", "Trisul", "Bandarpunch", "Swargarohini", "Kedarnath", "Shivling")) assertTrue(name, name in garhwal)
        assertEquals(7816.0, garhwal.getValue("Nanda Devi").publishedHeightM!!, 1.0)
        assertTrue(Geography.distance(garhwal.getValue("Nanda Devi").point, GeoPoint(30.376, 79.971)) < 1_000)
    }

    // The real relief table: Mussoorie and Delhi

    private val bundled by lazy { Relief.read(sharedAssets.resolve(Relief.ASSET).source().buffer()) }
    private val mussoorie = GeoPoint(30.46, 78.07)
    private val nandaDevi = GeoPoint(30.376, 79.971)

    @Test fun mussoorieSeesTheGarhwalHimalayaOutToNandaDevi() {
        // Mussoorie's ridge stands about 2,000 m high; only the relief table, as before an area's terrain is known.
        val started = System.nanoTime()
        val reach = ViewReach.visibleTiles(mussoorie, 2_000.0 + 1.6, null, bundled)
        val seconds = (System.nanoTime() - started) / 1e9
        println("LONG RANGE Mussoorie: reach ${(reach.reachM / 1000).roundToInt()} km, ${reach.tiles.size} tiles, ${"%.2f".format(seconds)} s")
        val toNandaDevi = Geography.distance(mussoorie, nandaDevi)
        assertTrue(toNandaDevi > 180_000)
        assertTrue(reach.reachM >= toNandaDevi)
        assertTrue("Nanda Devi's tile", "N30E079.hgt" in reach.tiles)
        assertTrue("Bandarpunch's tile", "N30E078.hgt" in reach.tiles || "N31E078.hgt" in reach.tiles)
        val area = area()
        val plan = FarView.plan(area, listOf(area), emptyList(), reach)!!
        assertTrue("N30E079.hgt" in plan.tiles)
        assertFalse("the area's own tile", "N30E078.hgt" in plan.tiles)
        // Nanda Devi's tile is first seen well inside 190 km, so it keeps fine detail; the farthest tiles are coarser.
        assertTrue(plan.detail.values.all { it.postingArcSec >= FarDetail.FINEST_ARC_SEC })
        println("LONG RANGE Mussoorie plan: ${plan.tiles.size} tiles, ${plan.sources.size} Terrarium tiles, " +
            "~${plan.downloadBytes / 1_048_576} MB download, ${plan.installedBytes / 1_048_576} MB stored; " +
            plan.tiles.joinToString { "$it ${plan.detail.getValue(it).postingArcSec}″/z${plan.detail.getValue(it).zoom}" })
    }

    @Test fun delhiPlansLittleOrNothing() {
        val delhi = GeoPoint(28.61, 77.21)
        val reach = ViewReach.visibleTiles(delhi, 216.0 + 1.6, null, bundled)
        println("LONG RANGE Delhi: reach ${(reach.reachM / 1000).roundToInt()} km, tiles ${reach.tiles.keys.sorted()}")
        // From the plains the Himalaya are in line of sight but hidden by haze on all but exceptional days.
        assertTrue(reach.tiles.keys.none { FarView.tileCorner(it).first >= 30 })
        assertTrue(reach.reachM < 100_000)
    }

    @Test fun reachStaysFastForAHimalayanObserver() {
        // Worst cases: a high summit looking over the highest ranges (Kala Patthar, 5,600 m, by Everest), and Mussoorie.
        ViewReach.visibleTiles(mussoorie, 2_000.0, null, bundled) // warm up
        for ((name, spot, eye) in listOf(Triple("Kala Patthar", GeoPoint(27.9956, 86.8285), 5_645.0), Triple("Mussoorie", mussoorie, 2_002.0))) {
            val started = System.nanoTime()
            val reach = ViewReach.visibleTiles(spot, eye, null, bundled)
            val seconds = (System.nanoTime() - started) / 1e9
            println("LONG RANGE timing $name: ${"%.3f".format(seconds)} s, reach ${(reach.reachM / 1000).roundToInt()} km, ${reach.tiles.size} tiles")
            assertTrue("$name took $seconds s", seconds < 0.5)
        }
    }

    private fun gzip(bytes: ByteArray): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.GZIPOutputStream(out).use { it.write(bytes) }
    }.toByteArray()

    /**
     * Nanda Devi from Lal Tibba, reduced to its geometry: a 7,816 m summit 180 km east of a 2,293 m lookout, with the
     * Landour ridge 8 km out. Measured on the real tiles (Terrarium z12 and the app's own packs), from the DEM top of
     * Lal Tibba the ridge stands 0.4° below the summit; from a spot 400 m west and 86 m lower (the first emulator
     * spot) it rises 0.36° above it. The far summit must be labelled in the first case and hidden in the second.
     */
    private fun lookout(eyeGroundM: Double, ridgeM: Double): Pair<MountainScene, PeakView?> {
        val spot = GeoPoint(30.46, 78.10)
        val summit = Geography.destination(spot, 90.0, 180_000.0)
        val terrain = object : Terrain {
            override val datum = VerticalDatum.EGM96
            override val resolutionM = 30.0
            override val heightErrorM = 15.0
            override fun sample(point: GeoPoint): TerrainSample {
                val d = Geography.distance(spot, point)
                val ground = when {
                    d < 1_000 -> eyeGroundM
                    abs(d - 8_000) < 300 && abs(Geography.wrap180(Geography.bearing(spot, point) - 90)) < 20 -> ridgeM
                    else -> 1_000.0
                }
                val cone = 7_816.0 - Geography.distance(summit, point) * 0.8  // Nanda Devi's flanks average about 40°
                return TerrainSample.Valid(max(ground, cone))
            }
        }
        val peak = Peak("nanda-devi", "Nanda Devi", summit, 7_816.0, "test")
        val scene = TerrainEngine().calculate(Observer(spot, eyeGroundM), terrain, listOf(peak), CalculationSettings(250_000.0))
        val outline = PanoramaOutline.build(scene.horizon, scene.peaks, null)
        return scene to outline.peaks.toLabel(showUncertain = true, focusedId = null).firstOrNull { it.peak.id == peak.id }
    }

    @Test fun aSevenKilometrePeak180KmAwayIsLabelledWhenNothingNearRisesInFront() {
        val (scene, label) = lookout(eyeGroundM = 2_293.0, ridgeM = 2_390.0)
        assertTrue(scene.radiusM >= 180_000)
        assertNotNull("labelled from the lookout", label)
        assertEquals(Visibility.TERRAIN_VISIBLE, label!!.visibility)
        val (_, hidden) = lookout(eyeGroundM = 2_207.0, ridgeM = 2_405.0)
        assertNull("hidden behind the ridge from lower down", hidden)
    }

    @Test fun theEngineAcceptsAnyRadiusTheViewCanReach() {
        // From Gornergrat the far view's tiles reach past 300 km, the engine's old fixed limit, which threw.
        val relief = Relief.read(sharedAssets.resolve(Relief.ASSET).source().buffer())
        val reach = ViewReach.visibleTiles(GeoPoint(45.983, 7.785), 3_091.6, null, relief)
        val corners = reach.tiles.keys.maxOf { tile ->
            val (lat, lon) = FarView.tileCorner(tile)
            listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1).maxOf { (a, b) -> Geography.distance(GeoPoint(45.983, 7.785), GeoPoint(lat + a.toDouble(), lon + b.toDouble())) }
        }
        assertTrue("corners at ${corners.toInt()} m", corners > 300_000)
        CalculationSettings(corners)
        CalculationSettings(Horizon.limitM(Horizon.HIGHEST_GROUND_M))
        assertThrows(IllegalArgumentException::class.java) { CalculationSettings(Horizon.limitM(Horizon.HIGHEST_GROUND_M) + 1) }
    }

    @Test fun aSummitSpelledTwoWaysIsListedOnce() {
        val fourth = peak("geonames:7302359", "Dhaulagiri IV", 28.73575, 83.31478, 7661.0)
        val again = peak("geonames:12739451", "Dhawalāgiri\u0307\u0304 Four", 28.73539, 83.31245)
        val fifth = peak("geonames:7302368", "Dhaulagiri V", 28.73402, 83.36207, 7618.0)
        assertEquals("dlgr4", spellingKey(again.name))
        // The record with a height stays, whichever comes first.
        assertEquals(listOf(fourth, fifth), withoutRespelled(listOf(again, fourth, fifth)))
        // Neighbours whose names only differ by number, or whose heights say they are two hills, both stay.
        val twins = listOf(peak("a", "Annapurna II", 28.535, 84.122, 7937.0), peak("b", "Annapurna III", 28.54, 84.13, 7555.0),
            peak("c", "Galihorn", 46.24, 8.0, 2577.0), peak("d", "Guggilihorn", 46.25, 8.01, 2351.0))
        assertSame(twins, withoutRespelled(twins))
        // Between the area's list and the world's, a kilometre apart.
        val merged = mergePeaks(listOf(peak("osm", "Mīsappuli Malai", 10.045, 77.2)), listOf(peak("wikidata-Q1", "Meesapulimala", 10.055, 77.2, 2640.0)))
        assertEquals(listOf("osm"), merged.map { it.id })
        assertEquals(2640.0, merged.single().publishedHeightM!!, 0.0)
    }
}
