package com.harsh.peakbud.core

import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.data.terrain.Relief
import okio.buffer
import okio.source
import org.junit.Assert.*
import org.junit.Test

/** Treks: catalogue areas along a whole route, downloadable from anywhere, with the distant mountains seen from it. */
class TrekTest {
    private val catalog = loadCatalog { sharedAssets.resolve(it).inputStream() }
    private val treks = catalog.filter { it.trek != null }
    private val relief by lazy { Relief.read(sharedAssets.resolve(Relief.ASSET).source().buffer()) }
    private fun trek(id: String) = treks.first { it.id == id }
    /** The pack a catalogue entry installs as (files are not needed to decide where it can be stood). */
    private fun pack(region: CatalogRegion) = RegionStore(okio.FileSystem.SYSTEM_TEMPORARY_DIRECTORY.resolve("trek-test"))
        .parse(region.manifest, okio.FileSystem.SYSTEM_TEMPORARY_DIRECTORY.resolve("trek-test/${region.id}"))

    @Test fun theCatalogueHasTreksInIndiaAndNepal() {
        assertTrue("${treks.size} treks", treks.size >= 20)
        assertEquals(setOf("India", "Nepal"), treks.map { it.country }.toSet())
        listOf("kedarkantha-trek", "kedarnath-trek", "everest-base-camp-trek", "annapurna-base-camp-trek").forEach { assertNotNull(it, treks.firstOrNull { t -> t.id == it }) }
    }

    @Test fun everyTrekIsOfferedAndCoversEveryStop() {
        for (region in treks) {
            val trek = region.trek!!
            assertTrue("${region.id} is ${region.downloadBytes} bytes", region.offered)
            val pack = pack(region)
            // The view works at every stop, from the trailhead to the top, not only at one viewpoint.
            trek.stops.forEach { stop -> assertTrue("${region.id}: ${stop.name}", pack.observerBounds.contains(stop.point) && pack.canStand(stop.point)) }
            // Opening it away from the route shows the view from the highest stop.
            assertEquals(trek.highest.point, pack.viewpoint)
            assertTrue(region.description.startsWith(trek.stops.first().name))
            assertTrue(trek.stops.all { it.elevationM in 500.0..6_000.0 })
        }
    }

    @Test fun standingOnATrekRecommendsIt() {
        // Sankri, the Kedarkantha trailhead; Gaurikund, the start of the Kedarnath walk.
        val sankri = Vicinity.suggestions(GeoPoint(31.078, 78.184), catalog, 5)
        assertTrue(sankri.filter { it.distanceM == 0.0 }.map { it.region.id }.contains("kedarkantha-trek"))
        val gaurikund = Vicinity.suggestions(GeoPoint(30.653, 79.027), catalog, 5)
        assertTrue(gaurikund.filter { it.distanceM == 0.0 }.map { it.region.id }.contains("kedarnath-trek"))
    }

    @Test fun mergeKeepsEveryTileAtItsNearestDistanceAndTheFarthestReach() {
        val merged = TrekPlanner.merge(listOf(
            ViewReachResult(mapOf("N30E078.hgt" to 5_000.0, "N30E079.hgt" to 90_000.0), 150_000.0),
            ViewReachResult(mapOf("N30E079.hgt" to 40_000.0, "N31E079.hgt" to 70_000.0), 210_000.0)))
        assertEquals(mapOf("N30E078.hgt" to 5_000.0, "N30E079.hgt" to 40_000.0, "N31E079.hgt" to 70_000.0), merged.tiles)
        assertEquals(210_000.0, merged.reachM, 0.0)
        assertEquals(ViewReachResult(emptyMap(), 0.0), TrekPlanner.merge(emptyList()))
    }

    @Test fun theDistantMountainsOfATrekAreEstimatedBeforeDownloading() {
        val region = trek("kedarkantha-trek")
        val started = System.nanoTime()
        val far = TrekPlanner.farEstimate(region, emptyList(), relief)!!
        val ms = (System.nanoTime() - started) / 1_000_000
        // From Kedarkantha's 3,800 m summit the Garhwal and Himachal ranges show far beyond the trek's own terrain.
        assertTrue("reach ${far.reachM}", far.reachM > 100_000)
        val own = region.tiles.map { it.path.removePrefix("terrain/") }.toSet()
        assertTrue(far.tiles.none { it in own })
        assertTrue(far.downloadBytes > 0 && far.downloadBytes % FarView.ESTIMATED_SOURCE_BYTES == 0L)
        assertTrue("took $ms ms", ms < 10_000)
        // Installed packs' tiles are not fetched again.
        val held = pack(catalog.first { it.id == "uttarakhand-himalaya" })
        val less = TrekPlanner.farEstimate(region, listOf(held), relief)
        assertTrue(less == null || less.tiles.size < far.tiles.size)
        // Not a trek: nothing to estimate.
        assertNull(TrekPlanner.farEstimate(catalog.first { it.id == "zermatt" }, emptyList(), relief))
    }
}
