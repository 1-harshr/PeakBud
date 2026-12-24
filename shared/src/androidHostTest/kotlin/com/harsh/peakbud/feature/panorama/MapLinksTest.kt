package com.harsh.peakbud.feature.panorama

import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.feature.panorama.MapLinks.Found
import com.harsh.peakbud.platform.HttpConnection
import com.harsh.peakbud.platform.HttpConnector
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class MapLinksTest {
    private fun assertSpot(link: String, latitude: Double, longitude: Double, name: String? = null, within: Double = 1e-9) {
        val spot = MapLinks.parse(link) as? Found.Spot ?: return fail("$link gave ${MapLinks.parse(link)}")
        assertEquals(link, latitude, spot.point.latitude, within)
        assertEquals(link, longitude, spot.point.longitude, within)
        assertEquals(link, name, spot.name)
    }

    @Test fun readsDegreesMinutesAndSeconds() {
        fun at(text: String) = SpotSearch.parseCoordinates(text)!!.point
        val point = at("30°44'06.7\"N 79°04'00.8\"E")
        assertEquals(30.735194, point.latitude, 1e-6); assertEquals(79.066889, point.longitude, 1e-6)
        assertEquals(point, at("30° 44′ 06.7″ N, 79° 04′ 00.8″ E"))
        assertEquals(point, at("E79°04'00.8\" N30°44'06.7\""))
        assertEquals(GeoPoint(-33.5, -70.25), at("33°30'S 70°15'W"))
        for (bad in listOf("30°44'06.7\" 79°04'00.8\"", "30°64'N 79°04'E", "95°00'N 79°00'E", "30°44'N 79°04'N", "30°44'N", "N30°44'N 79°04'E", "30°44'N 79°04'E 12°01'E"))
            assertNull(bad, SpotSearch.parseCoordinates(bad))
    }

    @Test fun readsGeoLinks() {
        assertSpot("geo:30.7352,79.0669", 30.7352, 79.0669)
        assertSpot("geo:30.7352,79.0669,3583;crs=wgs84;u=35", 30.7352, 79.0669)
        assertSpot("GEO:-33.5,-70.25?z=12", -33.5, -70.25)
        assertSpot("geo:0,0?q=30.7352,79.0669(Kedarnath+Temple)", 30.7352, 79.0669, "Kedarnath Temple")
        assertSpot("geo:0,0?q=30.7352%2C79.0669(Kedarnath%20Temple)", 30.7352, 79.0669, "Kedarnath Temple")
        assertEquals(Found.Name("Kala Patthar"), MapLinks.parse("geo:0,0?q=Kala+Patthar"))
        for (bad in listOf("geo:91,10", "geo:10,181", "geo:NaN,1", "geo:1e2,1", "geo:10", "geo:", "geo:1,2;crs=moon")) assertEquals(bad, Found.Unsupported, MapLinks.parse(bad))
    }

    @Test fun readsGoogleMapsLinks() {
        assertSpot("https://www.google.com/maps/search/?api=1&query=30.7352%2C79.0669", 30.7352, 79.0669)
        assertSpot("https://maps.google.com/?q=30.7352,79.0669", 30.7352, 79.0669)
        assertSpot("https://maps.google.co.in/maps?q=loc:30.7352,79.0669", 30.7352, 79.0669)
        assertSpot("https://www.google.com/maps/@30.7352,79.0669,14z", 30.7352, 79.0669)
        assertSpot("https://www.google.com/maps/search/30.7352,+79.0669?entry=tts", 30.7352, 79.0669)
        // The pin, not the middle of the map.
        assertSpot("https://www.google.co.in/maps/place/Kedarnath+Temple/@30.70,79.00,15z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d30.7352!4d79.0669!16s", 30.7352, 79.0669, "Kedarnath Temple")
        assertSpot("https://www.google.com/maps/place/30%C2%B044'06.7%22N+79%C2%B004'00.8%22E/@30.1,79.1,17z", 30.735194, 79.066889, within = 1e-6)
        assertSpot("https://www.google.com/maps/dir/30.5,79.1/30.7352,79.0669/@30.6,79.0,11z", 30.7352, 79.0669)
        assertEquals(Found.Name("Everest Base Camp"), MapLinks.parse("https://www.google.com/maps/search/?api=1&query=Everest+Base+Camp"))
        assertEquals(Found.Unsupported, MapLinks.parse("https://www.google.com/maps"))
        assertEquals(Found.Unsupported, MapLinks.parse("https://www.google.com/maps/@99,79,14z"))
        assertEquals(Found.Short("https://maps.app.goo.gl/AbC123?g_st=ac"), MapLinks.parse("Kedarnath Temple\nhttps://maps.app.goo.gl/AbC123?g_st=ac"))
        assertEquals(Found.Short("https://goo.gl/maps/AbC123"), MapLinks.parse("http://goo.gl/maps/AbC123"))
    }

    @Test fun readsAppleOpenStreetMapAndOrganicMapsLinks() {
        assertSpot("https://maps.apple.com/?ll=30.7352,79.0669&q=Kedarnath", 30.7352, 79.0669, "Kedarnath")
        assertSpot("https://maps.apple.com/place?coordinate=30.7352,79.0669&name=Kedarnath%20Temple&map=h", 30.7352, 79.0669, "Kedarnath Temple")
        assertSpot("https://maps.apple.com/?q=30.7352,79.0669", 30.7352, 79.0669)
        assertEquals(Found.Name("Sankri"), MapLinks.parse("https://maps.apple.com/?q=Sankri"))
        assertEquals(Found.Unsupported, MapLinks.parse("https://maps.apple/p/AbC123"))
        assertSpot("https://www.openstreetmap.org/?mlat=30.7352&mlon=79.0669#map=15/30.1/79.1", 30.7352, 79.0669)
        assertSpot("https://www.openstreetmap.org/#map=15/30.7352/79.0669&layers=C", 30.7352, 79.0669)
        assertSpot("https://osm.org/go/0EEQjE--?m=", 51.510772705078125, 0.054931640625)
        assertEquals(Found.Unsupported, MapLinks.parse("https://www.openstreetmap.org/node/123"))
        assertSpot("om://map?v=1&ll=30.7352,79.0669&n=Kedarnath", 30.7352, 79.0669, "Kedarnath")
        // Organic Maps' own published example.
        assertSpot("ge0://B4srhdHVVt/Some_Name", 64.5234, 12.1234, "Some Name", within = 1e-4)
        assertSpot("https://omaps.app/B4srhdHVVt/Some_Name", 64.5234, 12.1234, "Some Name", within = 1e-4)
        assertEquals(Found.Unsupported, MapLinks.parse("https://omaps.app/"))
        assertSpot("peakbud://spot?ll=30.7352,79.0669&q=Kedarnath", 30.7352, 79.0669, "Kedarnath")
        assertSpot("peakbud://spot?link=geo%3A30.7352%2C79.0669", 30.7352, 79.0669)
        assertEquals(Found.Unsupported, MapLinks.parse("peakbud://spot?link=peakbud%3A%2F%2Fspot%3Flink%3Dgeo%253A1%252C2"))
    }

    @Test fun ignoresOtherLinksAndHostileText() {
        for (other in listOf("", "Kedarnath", "30.7352, 79.0669", "https://example.com/maps/@30.7,79.0,14z", "https://google.com@evil.example/maps/@30.7,79.0,14z",
            "https://www.google.com.evil.example/maps/@30.7,79.0,14z", "https://evilgoogle.com/maps/@30.7,79.0,14z", "https://www.google.com:8443/maps/@30.7,79.0,14z",
            "https://www.google.com/search?q=30.7,79.0", "https://", "ageo:1,2", "javascript:geo", "https://maps.app.goo.gl.evil.example/x"))
            assertNull(other, MapLinks.parse(other))
        // Broken escapes, long input and hidden characters never throw.
        assertEquals("%zz ok", (MapLinks.parse("geo:1,2?q=1,2(%zz+ok%)") as Found.Spot).name?.removeSuffix("%"))
        assertEquals("ab", (MapLinks.parse("geo:1,2?q=1,2(a%E2%80%AEb%00)") as Found.Spot).name)
        assertEquals(80, (MapLinks.parse("geo:1,2?q=1,2(" + "x".repeat(3000) + ")") as Found.Spot).name!!.length)
        MapLinks.parse("https://www.google.com/maps/place/" + "%".repeat(100_000))
        assertSpot("See you here (https://maps.google.com/?q=30.7352,79.0669).", 30.7352, 79.0669)
    }

    @Test fun aPlaceSurvivesGoingBackToText() {
        for (spot in listOf(Found.Spot(GeoPoint(30.7352, 79.0669), "Kedarnath Temple"), Found.Spot(GeoPoint(-33.5, -70.25)), Found.Spot(GeoPoint(27.9, 86.9), "केदारनाथ")))
            assertEquals(spot, MapLinks.parse(MapLinks.asText(spot)))
        assertEquals("A b", (MapLinks.parse(MapLinks.asText(Found.Spot(GeoPoint(1.0, 2.0), "A (b)&ll=9,9".take(5)))) as Found.Spot).name)
    }

    private class Reply(override val responseCode: Int, private val location: String?) : HttpConnection {
        override fun header(name: String) = location.takeIf { name == "Location" }
        override val body get() = Buffer()
        override fun close() = Unit
    }

    @Test fun resolvesShortLinksOnlyThroughGoogleMaps() {
        val asked = ArrayList<String>()
        fun resolve(vararg hops: Pair<String, Reply>): Found? {
            asked.clear()
            val http = HttpConnector { url, _, _, _ -> asked += url; hops.toMap().getValue(url) }
            return MapLinks.resolve(Found.Short("https://maps.app.goo.gl/a"), http)
        }
        val start = "https://maps.app.goo.gl/a"
        val place = "https://www.google.com/maps/place/Kedarnath/data=!3d30.7352!4d79.0669"
        assertEquals(Found.Spot(GeoPoint(30.7352, 79.0669), "Kedarnath"), resolve(start to Reply(302, place)))
        assertEquals(listOf(start), asked)  // the page itself is never fetched
        assertEquals(Found.Spot(GeoPoint(30.7352, 79.0669), "Kedarnath"),
            resolve(start to Reply(302, "https://consent.google.com/ml?continue=https%3A%2F%2Fwww.google.com%2Fmaps%2Fplace%2FKedarnath%2Fdata%3D!3d30.7352!4d79.0669")))
        // Anywhere else, plain HTTP, no redirect, or going round in circles: nothing, and no request goes there.
        for (bad in listOf("https://example.com/maps/@1,2,3z", "http://www.google.com/maps/@1,2,3z", "https://www.google.com/search?q=x")) {
            assertNull(bad, resolve(start to Reply(302, bad))); assertEquals(listOf(start), asked)
        }
        assertNull(resolve(start to Reply(200, null))); assertNull(resolve(start to Reply(302, null)))
        assertNull(resolve(start to Reply(302, start))); assertEquals(4, asked.size)
    }
}
