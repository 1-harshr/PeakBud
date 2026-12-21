package com.harsh.peakbud.core

import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.data.regions.AreaRecommendation.Result
import com.harsh.peakbud.data.terrain.Relief
import okio.Buffer
import okio.buffer
import okio.source
import org.junit.Assert.*
import org.junit.Test

/** Which area to download first: the area you're in, the area around you, this view, or the nearest areas. */
class AreaRecommendationTest {
    private val catalog = loadCatalog { sharedAssets.resolve(it).inputStream() }
    private fun read(path: String) = sharedAssets.resolve(path).readText()
    private val bundled by lazy { Relief.read(sharedAssets.resolve(Relief.ASSET).source().buffer()) }

    /** Inland Australia: no catalogue area for thousands of kilometres, so only the synthetic relief decides. */
    private val outback = GeoPoint(-25.56, 135.5)
    /** A stand-in around-me plan (no tiles: the far part of a view is then every visible tile). */
    private val aroundYou = CatalogRegion("nearby-test", "Around test", "Near you", "", "nearby/nearby-test", emptyList(), "{}")
    /** A small catalogue: a few real areas, so the nearest list has something to sort. */
    private val small by lazy { catalog.filter { it.offered }.take(4) }

    /** Relief around [outback]: every 1/8° cell gets [height] at its centre, both as its highest and lowest ground. */
    private fun relief(height: (GeoPoint) -> Double): Relief {
        val tiles = HashMap<Pair<Int, Int>, Pair<IntArray, IntArray>>()
        for (lat in -30..-21) for (lon in 130..140) {
            val cells = IntArray(64) { i ->
                val centre = GeoPoint(lat + (i / 8 + .5) / 8, lon + (i % 8 + .5) / 8)
                ((height(centre) + Relief.BASE_M) / Relief.STEP_M).toInt().coerceIn(0, 254)
            }
            tiles[lat to lon] = cells to cells.copyOf()
        }
        return Relief.read(Buffer().write(gzip(Relief.encode(tiles))))
    }

    @Test fun noLocationIsUnknown() {
        assertEquals(Result.Unknown, AreaRecommendation.recommend(null, catalog, bundled, aroundYou))
    }

    @Test fun aFlatPlainGetsTheNearestAreasNotAnEmptySkyline() {
        val result = AreaRecommendation.recommend(outback, small, relief { 300.0 }, aroundYou)
        assertTrue(result is Result.Nearest)
        val distances = (result as Result.Nearest).areas.map { it.distanceM }
        assertEquals(minOf(3, small.size), distances.size)
        assertEquals(distances.sorted(), distances)
    }

    @Test fun lowHillsDoNotCount() {
        // A 600 m ridge 7 km away: a hill, not mountains (rise below MIN_RISE_M).
        val hills = relief { if (it.latitude in -25.45..-25.42) 900.0 else 300.0 }
        assertTrue(AreaRecommendation.recommend(outback, small, hills, aroundYou) is Result.Nearest)
    }

    @Test fun aValleyAmongMountainsGetsTheAreaAroundYou() {
        // Valley floor at 500 m, a 2,500 m range 7–21 km north.
        val valley = relief { if (it.latitude in -25.45..-25.30) 2_500.0 else 500.0 }
        val result = AreaRecommendation.recommend(outback, small, valley, aroundYou, peakCount = 12)
        assertEquals(Result.AroundYou(aroundYou, 12), result)
    }

    @Test fun aFlatTownFacingADistantRangeGetsThisView() {
        // Dehradun-like: a flat 400 m plain, a 5,000 m range about 100 km north (beyond the 30 km around-me radius).
        val distant = relief { if (it.latitude in -24.70..-24.55) 5_000.0 else 400.0 }
        val result = AreaRecommendation.recommend(outback, small, distant, aroundYou)
        assertTrue("$result", result is Result.DistantView)
        result as Result.DistantView
        // The range is nearest about 90 km due north; seen obliquely it runs on to the 150 km limit.
        assertEquals(90_000.0, AreaRecommendation.sightings(outback, distant)!!.nearestM!!, 10_000.0)
        assertTrue(result.reachM in 90_000.0..RegionStore.FAR_VIEW_M)
        assertTrue(result.farTiles.isNotEmpty())
        // Unpinned tiles are estimated, and the total includes the area around you.
        // Distant tiles come as Terrarium tiles at the detail their distance resolves: far less than full-detail tiles.
        assertEquals(0L, result.farBytes % FarView.ESTIMATED_SOURCE_BYTES)
        assertTrue(result.farBytes in 1 until result.farTiles.size * FarView.ESTIMATED_DOWNLOAD_BYTES)
        assertEquals(aroundYou.downloadBytes + result.farBytes, result.downloadBytes)
        // The same range seen from inside 30 km is simply "around you".
        val near = relief { if (it.latitude in -25.45..-25.30) 5_000.0 else 400.0 }
        assertTrue(AreaRecommendation.recommend(outback, small, near, aroundYou) is Result.AroundYou)
    }

    @Test fun withoutAnAroundMePackTheNearestAreasAreOffered() {
        val valley = relief { if (it.latitude in -25.45..-25.30) 2_500.0 else 500.0 }
        assertTrue(AreaRecommendation.recommend(outback, small, valley, null) is Result.Nearest)
    }

    @Test fun withoutTheReliefTableTheAreaAroundYouIsStillOffered() {
        assertEquals(Result.AroundYou(aroundYou, null), AreaRecommendation.recommend(outback, small, null, aroundYou))
    }

    @Test fun insideACatalogueAreaThatAreaIsRecommended() {
        val zermatt = GeoPoint(46.0207, 7.7491)
        val result = AreaRecommendation.recommend(zermatt, catalog, bundled, Vicinity.plan(zermatt, catalog, ::read))
        assertTrue("$result", result is Result.Catalogue)
        assertTrue((result as Result.Catalogue).region.name, result.region.name.contains("Zermatt"))
    }

    // Real data

    @Test fun delhiIsFlatSoTheNearestHimalayanAreasAreSuggested() {
        val delhi = GeoPoint(28.61, 77.21)
        val started = System.nanoTime()
        val result = AreaRecommendation.recommend(delhi, catalog, bundled, Vicinity.plan(delhi, catalog, ::read))
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("$result", result is Result.Nearest)
        val areas = (result as Result.Nearest).areas
        assertTrue(areas.isNotEmpty())
        assertEquals(areas.map { it.distanceM }.sorted(), areas.map { it.distanceM })
        assertTrue("nearest ${areas.first().region.name} at ${areas.first().distanceM}", areas.first().distanceM < 400_000)
        assertTrue("took $ms ms", ms < 3_000)
    }

    @Test fun mussoorieSeesTheGarhwalHimalayaFarAway() {
        val mussoorie = GeoPoint(30.46, 78.07)
        val plan = Vicinity.plan(mussoorie, catalog, ::read)
        assertNotNull("around-me pack for Mussoorie", plan)
        // A GPS altitude on the ridge, as the phone would give.
        val result = AreaRecommendation.recommend(mussoorie, catalog, bundled, plan, groundM = 2_000.0)
        val seen = AreaRecommendation.sightings(mussoorie, bundled, 2_000.0)!!
        assertTrue("$result", result is Result.DistantView || result is Result.AroundYou || result is Result.Catalogue)
        assertTrue("mountains seen up to ${seen.farthestM}", (seen.farthestM ?: 0.0) >= 80_000)
        // From the valley floor at Dehradun the range still shows.
        val dehradun = GeoPoint(30.32, 78.03)
        val fromValley = AreaRecommendation.recommend(dehradun, catalog, bundled, Vicinity.plan(dehradun, catalog, ::read), groundM = 640.0)
        assertTrue("$fromValley", fromValley is Result.DistantView || fromValley is Result.AroundYou || fromValley is Result.Catalogue)
    }

    private fun gzip(bytes: ByteArray): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        java.util.zip.GZIPOutputStream(out).use { it.write(bytes) }
    }.toByteArray()
}
