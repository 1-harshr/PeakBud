package com.harsh.peakbud.core

import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.data.settings.Preferences
import com.harsh.peakbud.device.PositionFix
import com.harsh.peakbud.feature.panorama.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import okio.Path.Companion.toPath
import org.junit.Assert.*
import org.junit.Test

/** Where a view can be worked out from, and the UI rules built on it (opening an area, the Home header, distances). */
class StandingAreaTest {
    private val village = GeoPoint(46.0207, 7.7486)  // Zermatt, just north of the catalogue's observer box
    private fun tile(name: String) = PackFile("terrain/$name", 3601L * 3601 * 2, "0".repeat(64))
    /** Like the catalogue's Zermatt pack: two 1° tiles (45–47°N, 7–8°E), a tight observer box and a 15 km view. */
    private fun zermatt(tiles: List<String> = listOf("N45E007.hgt", "N46E007.hgt"), kind: PackKind = PackKind.AREA) =
        RegionPack("zermatt".toPath(), "zermatt", "Zermatt", "1", GeoBounds(45.0, 7.0, 47.0, 8.0), GeoBounds(45.96, 7.72, 46.02, 7.8),
            15_000.0, GeoPoint(45.9836, 7.7843), 0.0, "test", tiles.map(::tile), kind, if (kind == PackKind.FAR) "other" else null)
    private val strings = TrailStrings.Default

    @Test fun villageJustOutsideTheObserverBoxCanStand() {
        val pack = zermatt()
        assertFalse(pack.observerBounds.contains(village))
        assertTrue(pack.canStand(village))
        assertTrue(pack.canStand(pack.viewpoint))
    }

    @Test fun sharedPicturesNeverCarryALocationStatus() {
        val searching = PanoramaState(followingGps = true)
        assertEquals("Zermatt" to "0° N", shareDetails(searching.copy(activePack = zermatt()), strings, "0° N"))
        assertEquals("0° N" to "", shareDetails(searching, strings, "0° N"))
        assertEquals("Zermatt" to "0° N", shareDetails(searching.copy(activePack = zermatt(), followingGps = false), strings, "0° N"))
    }

    @Test fun spotWhoseViewLeavesTheTerrainIsRefused() {
        val pack = zermatt()
        // 15 km is about 0.135° of latitude and, at 47°N, about 0.2° of longitude.
        assertFalse(pack.canStand(GeoPoint(46.9, 7.5)))
        assertFalse(pack.canStand(GeoPoint(46.5, 7.9)))
        assertFalse(pack.canStand(GeoPoint(46.5, 7.1)))
        assertTrue(pack.canStand(GeoPoint(46.5, 7.5)))
        assertFalse(pack.canStand(GeoPoint(48.0, 7.5)))
    }

    @Test fun farPacksAndIncompleteTerrainAreNeverStandable() {
        assertNull(zermatt(kind = PackKind.FAR).standingBounds)
        assertFalse(zermatt(kind = PackKind.FAR).canStand(GeoPoint(45.99, 7.75)))
        // With a tile missing only the observer box is trusted.
        val partial = zermatt(listOf("N45E007.hgt"))
        assertNull(partial.standingBounds)
        assertFalse(partial.canStand(village))
        assertTrue(partial.canStand(GeoPoint(45.99, 7.75)))
    }

    @Test fun insetCollapsesWhenTheRadiusIsTooLarge() {
        assertNull(standingArea(GeoBounds(45.0, 7.0, 46.0, 8.0), 60_000.0))
        assertNotNull(standingArea(GeoBounds(45.0, 7.0, 46.0, 8.0), 30_000.0))
    }

    @Test fun catalogueSuggestionsCountTheStandingAreaAsHere() {
        val catalog = loadCatalog { sharedAssets.resolve(it).inputStream() }
        val zermatt = Vicinity.suggestions(village, catalog).first()
        assertEquals("zermatt", zermatt.region.id)
        assertEquals(0.0, zermatt.distanceM, 0.0)
    }

    @Test fun openingTheAreaYouStandInKeepsFollowingLocation() {
        val pack = zermatt()
        val following = PanoramaState(followingGps = true, gpsFresh = true, gpsFix = PositionFix(village, 5f, 0))
        assertEquals(village, standingPoint(pack, following))
        assertNull("location was off", standingPoint(pack, following.copy(followingGps = false)))
        assertNull("no fix yet", standingPoint(pack, following.copy(gpsFix = null)))
        assertNull("fix outside the area", standingPoint(pack, following.copy(gpsFix = PositionFix(GeoPoint(30.5, 79.5), 5f, 0))))
        assertNull("demo", standingPoint(null, following))
    }

    @Test fun headerShowsLocationProblemsAndOtherwiseThePlace() {
        val fine = PanoramaState(followingGps = true, gpsFresh = true, gpsFix = PositionFix(village, 5f, 0), placeName = "Zermatt",
            gpsStatus = strings(Str.location_accurate_to_m, 5))
        assertEquals("Zermatt", headerStatus(fine, strings))
        assertEquals(strings(Str.finding_your_location), headerStatus(fine.copy(gpsFresh = false, gpsFix = null, gpsStatus = strings(Str.finding_your_location)), strings))
        // A good fix being refreshed keeps the place: no "updating" text in place of where you are.
        assertEquals("Zermatt", headerStatus(fine.copy(gpsFresh = false, gpsStatus = strings(Str.location_is_out_of_date_updating)), strings))
        val rough = fine.copy(gpsFix = PositionFix(village, 120f, 0), gpsStatus = strings(Str.location_accurate_to_m, 120))
        assertEquals(strings(Str.location_accurate_to_m, 120), headerStatus(rough, strings))
        // Not following location: the view is from the area's own spot, so the header names the area, not the last GPS place.
        val pack = zermatt()
        assertEquals(pack.name, headerStatus(fine.copy(followingGps = false, activePack = pack, placeName = "Mori, Uttarakhand"), strings))
        assertEquals(strings(Str.location_off), headerStatus(PanoramaState(), strings))
    }

    @Test fun distancesFromTenUpAreWholeUnits() {
        val metric = PanoramaState()
        val imperial = PanoramaState(preferences = Preferences(useFeet = true))
        assertEquals("15 km", roundedDistance(15_000.0, metric, strings))
        assertEquals("62 km", roundedDistance(62_400.0, metric, strings))
        assertEquals("3.4 km", roundedDistance(3_400.0, metric, strings))
        assertEquals("19 mi", roundedDistance(30_000.0, imperial, strings))
    }

    @Test fun aSpotChosenOnlineIsNamedOnceAndOnSharedPictures() {
        val online = PanoramaState(preferences = Preferences(onlineMode = true), point = GeoPoint(30.5222, 79.1277), spotName = "Deoria Tal")
        assertEquals("Deoria Tal" to "0° N", shareDetails(online, strings, "0° N"))
        assertEquals("Online · Deoria Tal", onlineTitle(online, strings))
        assertEquals("Online", onlineTitle(online, strings, place = false))
        // Bare coordinates in a form that fits; nothing while following or before a spot is chosen.
        val typed = online.copy(spotName = null)
        assertEquals("30.52° N, 79.13° E", chosenPlace(typed, strings))
        assertEquals("30.52° N, 79.13° E", headerStatus(typed, strings))
        assertNull(chosenPlace(typed.copy(followingGps = true), strings))
        val fresh = PanoramaState(preferences = Preferences(onlineMode = true))
        assertNull(chosenPlace(fresh, strings))
        assertTrue(needsSpot(fresh))
        assertFalse(needsSpot(typed))
        assertFalse(needsSpot(fresh.copy(followingGps = true)))
    }
}
