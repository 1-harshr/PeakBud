package com.harsh.peakbud.feature.panorama

import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Peak
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.device.AreaPlace
import okio.Path.Companion.toPath
import org.junit.Assert.*
import org.junit.Test

class SpotSearchTest {
    private fun peak(id: String, name: String, lat: Double, lon: Double, height: Double? = null) =
        Peak(id, name, GeoPoint(lat, lon), height, "test")
    private fun pack(name: String, observer: GeoBounds) = RegionPack("/tmp/$name".toPath(), name.lowercase(), name, "1",
        observer, observer, 30_000.0, GeoPoint((observer.south + observer.north) / 2, (observer.west + observer.east) / 2), 0.0, "test", emptyList())

    @Test fun foldsCaseAccentsAndPunctuation() {
        assertEquals("bandarpunch", SpotSearch.fold("Bandarpūnch"))
        assertEquals("bandarpunch", SpotSearch.fold("Bandarpūnch"))  // ū as u plus a combining macron
        assertEquals("grossglockner", SpotSearch.fold("Großglockner"))
        assertEquals("cerro aconcagua", SpotSearch.fold("  Cerro   Aconcágua! "))
        assertEquals("nanga parbat", SpotSearch.fold("Nanga-Parbat"))
        assertEquals("hawaii", SpotSearch.fold("Hawaiʻi"))
        assertEquals("oresund", SpotSearch.fold("Øresund"))
        assertEquals("", SpotSearch.fold(" ,.- "))
    }

    @Test fun ranksExactThenPrefixThenWordThenAnywhere() {
        assertEquals(0, SpotSearch.rank("kedarkantha", "kedarkantha"))
        assertEquals(1, SpotSearch.rank("kedarkantha", "kedar"))
        assertEquals(2, SpotSearch.rank("mount everest", "ever"))
        assertEquals(3, SpotSearch.rank("bandarpunch", "punch"))
        assertEquals(0, SpotSearch.rank("kedar kanta", "kedarkanta"))  // spaces don't matter
        assertEquals(1, SpotSearch.rank("kedarkanta", "kedar ka"))
        assertNull(SpotSearch.rank("kedarkantha", "everest"))
        assertNull(SpotSearch.rank("kedarkantha", ""))
    }

    @Test fun parsesCoordinatesInCommonForms() {
        fun at(text: String) = SpotSearch.parseCoordinates(text)
        assertEquals(GeoPoint(31.02, 78.17), at("31.02, 78.17")?.point)
        assertEquals(GeoPoint(31.02, 78.17), at("31.02 78.17")?.point)
        assertEquals(GeoPoint(31.02, 78.17), at("31.02,78.17")?.point)
        assertEquals(GeoPoint(31.02, 78.17), at("31.02N 78.17E")?.point)
        assertEquals(GeoPoint(31.02, 78.17), at("31.02° N, 78.17° E")?.point)
        assertEquals(GeoPoint(31.02, 78.17), at("N31.02 E78.17")?.point)
        assertEquals(GeoPoint(31.02, 78.17), at("78.17E 31.02N")?.point)
        assertEquals(GeoPoint(-33.5, -70.25), at("33.5 S, 70.25 W")?.point)
        assertEquals(GeoPoint(-33.5, -70.25), at("-33.5, −70.25")?.point)
        assertEquals(GeoPoint(31.02, 78.17), at("31,02; 78,17")?.point)
        assertEquals(GeoPoint(31.02, 78.17), at("31,02 78,17")?.point)
        assertEquals(GeoPoint(-31.5, 78.25), at("31,5 S 78,25 E")?.point)
        val withHeight = at("31.02, 78.17, 3800 m")
        assertEquals(GeoPoint(31.02, 78.17), withHeight?.point)
        assertEquals(3800.0, withHeight?.groundM!!, 0.0)
        assertNull(at("31.02, 78.17")?.groundM)
    }

    @Test fun aPeakPickStandsOnTheHighPointNearItsListedPoint() {
        // A cone whose top is 300 m north-east of the listed point; outside 2 km there is no data.
        val top = GeoPoint(31.0 + 200 / 111_320.0, 78.0 + 200 / (111_320.0 * kotlin.math.cos(31.0 * kotlin.math.PI / 180)))
        val terrain = object : com.harsh.peakbud.core.model.Terrain {
            override val datum = com.harsh.peakbud.core.model.VerticalDatum.EGM96
            override val resolutionM = 30.0
            override val heightErrorM = 10.0
            override fun sample(point: GeoPoint): com.harsh.peakbud.core.model.TerrainSample {
                val d = com.harsh.peakbud.core.geo.Geography.distance(point, top)
                return if (d > 2_000) com.harsh.peakbud.core.model.TerrainSample.NoData else com.harsh.peakbud.core.model.TerrainSample.Valid(4000 - d)
            }
        }
        val listed = GeoPoint(31.0, 78.0)
        val found = SpotSearch.summitNear(terrain, listed)
        assertTrue("within one step of the top", com.harsh.peakbud.core.geo.Geography.distance(found, top) < 45)
        // Nothing higher nearby (the listed point is the top): it stays.
        assertEquals(top, SpotSearch.summitNear(terrain, top))
        // A top farther than the search radius is not taken: only the nearby ground counts.
        val far = SpotSearch.summitNear(terrain, listed, radiusM = 100.0)
        assertTrue(com.harsh.peakbud.core.geo.Geography.distance(far, listed) <= 101)
    }

    @Test fun lettersThatLookLikeUnitsOrHemispheresAreNotCoordinates() {
        // "M" was read as "metres" and left nothing to parse: typing "Mont Blanc" froze the app.
        for (text in listOf("M", "m", "Ma", "Mo", "MM", " m ", "N", "S", "E", "W", "NE", "N M", "°", "-", ",", ";", "."))
            assertNull(text, SpotSearch.parseCoordinates(text))
    }

    @Test fun rejectsThingsThatAreNotCoordinates() {
        for (text in listOf("", "kedar", "K2", "31.02", "91, 78", "31, 181", "31.02N 78.17N", "1 2 3 4", "31.02, 78.17, 20000", "31.02, 78.17 m", "31,02,78,17"))
            assertNull(text, SpotSearch.parseCoordinates(text))
    }

    @Test fun peaksMatchAccentFreeAndPreferDownloadedThenHigher() {
        val gangotri = pack("Gangotri", GeoBounds(30.8, 78.4, 31.1, 78.7))
        val entries = listOf(
            SpotSearch.Entry(peak("osm-1", "Bandarpūnch", 30.999, 78.541, 6316.0), "gangotri"),
            // The world list's record of the same summit, a little off and spelt without the macron.
            SpotSearch.Entry(peak("wikidata-Q1", "Bandarpunch", 30.9992, 78.5417, 6316.0), null),
            SpotSearch.Entry(peak("wikidata-Q2", "Kedarnath", 30.795, 79.0694, 6940.0), null),
            SpotSearch.Entry(peak("wikidata-Q3", "Kedar Kanta", 31.0167, 78.2333, 3888.0), null),
            SpotSearch.Entry(peak("osm-2", "Kedar Dome", 30.85, 78.55, 6831.0), "gangotri"),
        )
        val from = GeoPoint(30.95, 78.5)
        val bandar = SpotSearch.peaks("bandar", entries, listOf(gangotri), from)
        assertEquals(listOf("osm-1"), bandar.map { it.peak.id })  // one row for the summit, the area's own record
        assertEquals("Gangotri", bandar.single().area?.name)
        assertEquals(listOf("osm-1"), SpotSearch.peaks("punch", entries, listOf(gangotri), from).map { it.peak.id })
        // All three start with "kedar": the one in a downloaded area first, then the higher of the others.
        assertEquals(listOf("osm-2", "wikidata-Q2", "wikidata-Q3"), SpotSearch.peaks("KEDAR", entries, listOf(gangotri), from).map { it.peak.id })
        // An exact name beats a prefix.
        assertEquals("wikidata-Q3", SpotSearch.peaks("kedarkanta", entries, listOf(gangotri), from).first().peak.id)
        assertTrue(SpotSearch.peaks("   ", entries, listOf(gangotri), from).isEmpty())
    }

    @Test fun standingAreaPrefersTheOpenArea() {
        val a = pack("A", GeoBounds(30.0, 78.0, 31.0, 79.0))
        val b = pack("B", GeoBounds(30.5, 78.5, 31.5, 79.5))
        val inside = GeoPoint(30.7, 78.7)
        assertEquals("A", SpotSearch.standingArea(inside, listOf(a, b), null)?.name)
        assertEquals("B", SpotSearch.standingArea(inside, listOf(a, b), b)?.name)
        assertEquals("A", SpotSearch.standingArea(GeoPoint(30.2, 78.2), listOf(a, b), b)?.name)
        assertNull(SpotSearch.standingArea(GeoPoint(10.0, 10.0), listOf(a, b), a))
    }

    @Test fun areasListDownloadedFirst() {
        val packs = listOf(pack("Mussoorie", GeoBounds(30.4, 78.0, 30.5, 78.1)), pack("Kedarkantha trek", GeoBounds(31.0, 78.1, 31.1, 78.3)))
        val hits = SpotSearch.areas("kedar", packs, emptyList())
        assertEquals(listOf("Kedarkantha trek"), hits.map { it.name })
        assertNotNull(hits.single().pack)
        assertTrue(SpotSearch.areas("zermatt", packs, emptyList()).isEmpty())
    }

    @Test fun placesSkipSummitsAlreadyListed() {
        val hit = SpotSearch.PeakHit(peak("osm-1", "Kedarkantha", 31.0228, 78.1714, 3810.0), 0, null, 1_000.0)
        val places = listOf(AreaPlace("Kedarkantha", "Uttarakhand", GeoPoint(31.0229, 78.1715)), AreaPlace("Sankri", "Uttarakhand", GeoPoint(31.077, 78.183)),
            AreaPlace("Sankri", "Uttarakhand", GeoPoint(31.077, 78.183)))
        assertEquals(listOf("Sankri"), SpotSearch.places(places, listOf(hit)).map { it.name })
        // A geocoder's point for the mountain can be over a kilometre off; a different place that near stays.
        val off = listOf(AreaPlace("Mount Kedarkantha", "", GeoPoint(31.033, 78.1714)), AreaPlace("Kedarkantha Base", "", GeoPoint(31.033, 78.1714)))
        assertEquals(listOf("Kedarkantha Base"), SpotSearch.places(off, listOf(hit)).map { it.name })
    }

    @Test fun suggestionsPutCoordinatesFirstMixByRankAndKeepRoomForPlaces() {
        val area = SpotSearch.AreaHit("Kedarkantha trek", 1)
        val peaks = (0 until 8).map { SpotSearch.PeakHit(peak("p$it", "Kedar $it", 31.0 + it / 100.0, 78.0, null), if (it == 0) 0 else 1, null, 0.0) }
        val places = listOf(AreaPlace("Kedar Tal", "", GeoPoint(30.9, 78.9)), AreaPlace("Kedarnath town", "", GeoPoint(30.73, 79.06)), AreaPlace("Third", "", GeoPoint(30.0, 79.0)))
        val rows = SpotSearch.suggestions(null, peaks, listOf(area), places)
        assertEquals(SpotSearch.MAX_SUGGESTIONS, rows.size)
        assertEquals("p0", (rows[0] as SpotSearch.Suggestion.Summit).hit.peak.id)  // exact match first
        assertTrue(rows[1] is SpotSearch.Suggestion.Area)  // an area wins a tie with peaks
        assertEquals(2, rows.count { it is SpotSearch.Suggestion.Place })
        assertTrue(rows.takeLast(2).all { it is SpotSearch.Suggestion.Place })
        // Without local matches, places fill the list; typed coordinates always come first.
        val c = SpotSearch.Coordinates(GeoPoint(31.0, 78.0))
        val onlyPlaces = SpotSearch.suggestions(c, emptyList(), emptyList(), places)
        assertTrue(onlyPlaces.first() is SpotSearch.Suggestion.Spot)
        assertEquals(4, onlyPlaces.size)
        assertTrue(SpotSearch.suggestions(null, emptyList(), emptyList(), emptyList()).isEmpty())
    }

    @Test fun aMountainsTitleDoesNotHideIt() {
        assertEquals(0, SpotSearch.peakRank("mount everest", "everest"))
        assertEquals(0, SpotSearch.peakRank("mount everest", "mt everest"))
        assertEquals(1, SpotSearch.peakRank("mount everest", "mt ever"))
        assertEquals(0, SpotSearch.peakRank("shivling", "mount shivling"))
        assertNull(SpotSearch.peakRank("broad peak", "mont b"))
        assertEquals(1, SpotSearch.peakRank("mount everest", "mount"))
        val entries = listOf(SpotSearch.Entry(peak("a", "Everest Mountain", -30.0, 150.6, 9000.0), null), SpotSearch.Entry(peak("b", "Mount Everest", 27.99, 86.93, 8849.0), null))
        assertEquals(listOf("b", "a"), SpotSearch.peaks("everest", entries, emptyList(), GeoPoint(0.0, 0.0)).map { it.peak.id })
        val online = listOf(AreaPlace("Fuji Mountain", "Oregon", GeoPoint(43.66, -122.1)), AreaPlace("Mount Fuji", "Japan", GeoPoint(35.36, 138.73)))
        val rows = SpotSearch.onlineSuggestions("fuji", null, online, listOf(AreaPlace("Fuji", "Shizuoka", GeoPoint(35.16, 138.68))))
        assertEquals(listOf("Mount Fuji", "Fuji", "Fuji Mountain"), rows.map { (it as SpotSearch.Suggestion.Place).place.name })
    }

    @Test fun downloadSearchMixesMountainsAndPlacesByName() {
        fun hit(id: String, name: String, rank: Int, lat: Double) = SpotSearch.PeakHit(peak(id, name, lat, 78.0), rank, null, 0.0)
        fun names(rows: List<SpotSearch.Suggestion>) = rows.map { when (it) {
            is SpotSearch.Suggestion.Summit -> it.hit.peak.name; is SpotSearch.Suggestion.Place -> it.place.name; else -> error("unexpected $it") } }
        // A town typed in full stays above summits that only start with its name.
        val town = AreaPlace("Manali", "Himachal Pradesh", GeoPoint(32.24, 77.19))
        assertEquals(listOf("Manali", "Manali Peak"), names(SpotSearch.downloadSuggestions("manali", listOf(hit("a", "Manali Peak", 1, 32.5)), listOf(town))))
        // A mountain wins a tie, and the geocoder's copy of the same summit is dropped.
        val devi = hit("b", "Nanda Devi", 0, 30.37)
        val rows = SpotSearch.downloadSuggestions("nanda devi", listOf(devi), listOf(AreaPlace("Nanda Devi", "copy", devi.peak.point), AreaPlace("Nanda Devi", "village", GeoPoint(29.0, 80.0))))
        assertTrue(rows.first() is SpotSearch.Suggestion.Summit)
        assertEquals(2, rows.size)
        // Many summits still leave two rows for places; before places arrive the summits stand alone.
        val many = (0 until 9).map { hit("m$it", "Kedar $it", 1, 31.0 + it / 10.0) }
        val places = (0 until 4).map { AreaPlace("Kedar town $it", "", GeoPoint(29.0 + it / 10.0, 79.0)) }
        val full = SpotSearch.downloadSuggestions("kedar", many, places)
        assertEquals(SpotSearch.MAX_SUGGESTIONS, full.size)
        assertEquals(2, full.count { it is SpotSearch.Suggestion.Place })
        assertEquals(listOf("Nanda Devi"), names(SpotSearch.downloadSuggestions("nanda devi", listOf(devi), emptyList())))
    }

    @Test fun wellKnownPeaksAreFoundInTheirOtherSpellings() {
        val entries = listOf(SpotSearch.Entry(peak("a", "Machhapuchhre", 28.495, 83.949, 6993.0), null), SpotSearch.Entry(peak("b", "Kangchenjunga", 27.703, 88.147, 8586.0), null),
            SpotSearch.Entry(peak("c", "Dhaulagiri", 28.697, 83.49, 8167.0), null), SpotSearch.Entry(peak("d", "Annapurna II", 28.535, 84.122, 7937.0), null))
        fun find(query: String) = SpotSearch.peaks(query, entries, emptyList(), GeoPoint(28.0, 84.0)).map { it.peak.id }
        assertEquals(listOf("a"), find("Machapuchare"))
        assertEquals(listOf("b"), find("kanchenjunga"))
        assertEquals(listOf("c"), find("Dhawalagiri"))
        assertEquals(listOf("d"), find("annapoorna"))
        // Too little to go on, or another name altogether.
        assertTrue(find("mcp").isEmpty())
        assertTrue(find("Manaslu").isEmpty())
        // Online the service resolves the spelling; the row it answers with stays, one that is merely similar does not.
        val online = listOf(AreaPlace("Kangchenjunga", "India", GeoPoint(27.703, 88.147)), AreaPlace("Kanchi", "India", GeoPoint(12.8, 79.7)))
        assertEquals(listOf("Kangchenjunga"), SpotSearch.onlineSuggestions("Kanchanjunga", null, online, emptyList()).map { (it as SpotSearch.Suggestion.Place).place.name })
    }

    @Test fun treksAndTheirStopsAreFoundOnline() {
        val catalog = com.harsh.peakbud.core.loadCatalog { com.harsh.peakbud.core.sharedAssets.resolve(it).inputStream() }
        fun names(query: String, places: List<AreaPlace> = emptyList()) = SpotSearch.onlineSuggestions(query, null, emptyList(), places, treks = SpotSearch.trekPlaces(query, catalog))
            .map { (it as SpotSearch.Suggestion.Place).place.name }
        val texas = AreaPlace("Roopkund Trail", "Texas, United States", GeoPoint(30.0, -97.0))
        assertEquals("Roopkund trek", names("Roopkund trek", listOf(texas)).first())
        assertEquals("Everest Base Camp", names("Everest Base Camp").first())
        assertTrue("Everest Base Camp trek" in names("Everest Base Camp"))
        // The geocoder's own row for a stop isn't repeated; one elsewhere is kept.
        val stop = SpotSearch.trekPlaces("Sankri", catalog).first()
        assertEquals(listOf("Sankri"), names("Sankri", listOf(AreaPlace("Sankri", "Uttarakhand", stop.point))))
        assertEquals(2, names("Sankri", listOf(AreaPlace("Sankri", "Gujarat", GeoPoint(22.0, 72.0)))).size)
        assertTrue(SpotSearch.trekPlaces("ro", catalog).isEmpty())
    }

    @Test fun aFailedSearchSaysSoInsteadOfNothingFound() {
        val strings = com.harsh.peakbud.ui.text.TrailStrings.Default
        assertEquals("Couldn't search. Check your internet connection.", searched(emptyList(), failed = true, strings).problem)
        assertNull(searched(emptyList(), failed = false, strings).problem)
    }
}
