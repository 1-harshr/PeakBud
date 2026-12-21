package com.harsh.peakbud.core

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.data.terrain.Relief
import okio.Buffer
import okio.Path.Companion.toPath
import okio.buffer
import okio.source
import org.junit.Assert.*
import org.junit.Test

/** The bundled relief table and how far a spot can see: what decides which distant terrain is worth downloading. */
class ViewReachTest {
    // The bundled table

    private val bundled by lazy { Relief.read(sharedAssets.resolve(Relief.ASSET).source().buffer()) }

    @Test fun bundledTableKnowsTheHighestGroundAndTheSea() {
        // Cells hold the top rounded up to 40 m, from a 30″ source that reads a little low on sharp summits.
        assertEquals(4_773.0, bundled.highestM(GeoPoint(45.8326, 6.8652))!!, 40.0)   // Mont Blanc, 4,808 m
        assertEquals(8_747.0, bundled.highestM(GeoPoint(27.9881, 86.9250))!!, 40.0)  // Everest, 8,849 m
        assertTrue(bundled.lowestM(GeoPoint(45.92, 6.87))!! < 1_100)                   // Chamonix valley in the same area
        assertNull("open Atlantic", bundled.highestM(GeoPoint(0.5, -30.5)))
        assertTrue(bundled.hasLand(45, 6))
        assertFalse(bundled.hasLand(0, -31))
        assertNull("beyond 60° N", bundled.highestM(GeoPoint(61.0, 10.0)))
    }

    @Test fun tableRoundTripsAndRejectsOtherFiles() {
        val high = IntArray(64) { 50 }.also { it[63] = 255 }
        val low = IntArray(64) { 20 }.also { it[63] = 255 }
        val relief = Relief.read(Buffer().write(gzip(Relief.encode(mapOf((46 to 7) to (high to low))))))
        assertEquals(50 * 40.0 - 500, relief.highestM(GeoPoint(46.01, 7.01))!!, 0.0)
        assertEquals(20 * 40.0 - 500, relief.lowestM(GeoPoint(46.01, 7.01))!!, 0.0)
        assertNull("sea cell in the north-east corner", relief.highestM(GeoPoint(46.99, 7.99)))
        assertNull(relief.highestM(GeoPoint(45.5, 7.5)))
        assertThrows(IllegalArgumentException::class.java) { Relief.read(Buffer().write(gzip("NOPE".encodeToByteArray()))) }
    }

    // Sight lines

    /** A relief table where every land cell around (46°N, 7°E) has [height] at both ends, except where [at] says otherwise. */
    private fun relief(height: (lat: Int, lon: Int) -> Int?): Relief {
        val tiles = HashMap<Pair<Int, Int>, Pair<IntArray, IntArray>>()
        for (lat in 43..48) for (lon in 4..10) {
            val metres = height(lat, lon) ?: continue
            val stored = ((metres + Relief.BASE_M) / Relief.STEP_M).toInt()
            tiles[lat to lon] = IntArray(64) { stored } to IntArray(64) { stored }
        }
        return Relief.read(Buffer().write(gzip(Relief.encode(tiles))))
    }

    private fun terrain(height: (GeoPoint) -> Double?) = object : Terrain {
        override val datum = VerticalDatum.EGM96
        override val resolutionM = 30.0
        override val heightErrorM = 0.0
        override fun sample(point: GeoPoint) = height(point)?.let { TerrainSample.Valid(it) } ?: TerrainSample.TileMissing
    }

    private val spot = GeoPoint(46.5, 7.5)
    private fun inHomeTile(p: GeoPoint) = p.latitude in 46.0..47.0 && p.longitude in 7.0..8.0

    @Test fun deepValleySeesNothingBeyondItsWalls() {
        // 2,000 m walls 3 km away on every side; 4,000 m ranges everywhere beyond the home tile.
        val valley = terrain { p -> if (!inHomeTile(p)) null else if (Geography.distance(spot, p) > 3_000) 2_000.0 else 500.0 }
        val result = ViewReach.visibleTiles(spot, 502.0, valley, relief { _, _ -> 4_000 })
        assertEquals(setOf("N46E007.hgt"), result.tiles.keys)
        assertTrue(result.reachM < 4_000)
    }

    @Test fun summitSeesDistantRangesButNotWhatTheyHide() {
        // A 3,000 m summit rising steeply from a 1,000 m plateau. 2,500 m ranges fill the tiles to the east; a 1,000 m plain lies beyond them.
        val home = terrain { p -> if (!inHomeTile(p)) null else (3_000.0 - 2 * Geography.distance(spot, p)).coerceAtLeast(1_000.0) }
        // Geometry alone here (rangeM = null); the haze is tested on its own below.
        val result = ViewReach.visibleTiles(spot, 3_002.0, home, relief { _, lon -> when (lon) { 8 -> 2_500; 9 -> 2_500; else -> 1_000 } }, rangeM = null)
        assertTrue(result.tiles.keys.containsAll(listOf("N46E008.hgt", "N46E009.hgt")))
        assertFalse("hidden behind the eastern ranges", "N46E010.hgt" in result.tiles)
        assertTrue("west is open plain, seen from the top", "N46E005.hgt" in result.tiles)
        assertTrue(result.reachM > 100_000)
        assertTrue(result.tiles.getValue("N46E008.hgt") < result.tiles.getValue("N46E009.hgt"))
    }

    @Test fun earthsCurveHidesLowGroundFarAwayButNotHighGround() {
        // A spot by the sea at 2 m; the only land is one low tile and one high tile, both 120 to 200 km east.
        val sea = terrain { null }
        val low = ViewReach.visibleTiles(spot, 2.0, sea, relief { _, lon -> if (lon == 9) 200 else null }, rangeM = null)
        assertTrue(low.tiles.isEmpty())  // about 1 km of ground drops out of sight at 120 km
        val high = ViewReach.visibleTiles(spot, 2.0, sea, relief { _, lon -> if (lon == 9) 3_000 else null }, rangeM = null)
        assertTrue("N46E009.hgt" in high.tiles)
        assertTrue(high.tiles.keys.all { it.endsWith("E009.hgt") })  // the sea itself is never downloaded
    }

    @Test fun planDownloadsOnlyVisibleMissingTilesNearestFirst() {
        fun pack(id: String, tiles: List<String>, kind: PackKind = PackKind.AREA) = RegionPack("/regions/$id".toPath(), id, id, "1",
            GeoBounds(46.0, 7.0, 47.0, 8.0), GeoBounds(46.47, 7.47, 46.53, 7.53), 30_000.0, spot, 0.0, "test",
            tiles.map { PackFile("terrain/$it", HgtTerrain.ONE_ARC_SECOND_BYTES, "0".repeat(64)) }, kind)
        val area = pack("area", listOf("N46E007.hgt"))
        val reach = ViewReachResult(mapOf("N46E007.hgt" to 30.0, "N46E009.hgt" to 120_000.0, "N46E008.hgt" to 40_000.0, "N45E007.hgt" to 60_000.0), 140_000.0)
        val plan = FarView.plan(area, listOf(area, pack("held", listOf("N45E007.hgt"), PackKind.FAR)), emptyList(), reach)!!
        assertEquals(listOf("N46E008.hgt", "N46E009.hgt"), plan.tiles)
        assertEquals(140_000.0, plan.reachM, 0.0)
        assertNull("all seen ground is held", FarView.plan(area, listOf(area), emptyList(), ViewReachResult(mapOf("N46E007.hgt" to 30.0), 5_000.0)))
        // Without a reach (no relief table), the old ring.
        assertEquals(FarView.RADIUS_M, FarView.plan(area, listOf(area), emptyList())!!.reachM, 0.0)
    }

    private fun gzip(bytes: ByteArray): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.GZIPOutputStream(out).use { it.write(bytes) }
    }.toByteArray()
}
