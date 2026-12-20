package com.harsh.peakbud.core

import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.regions.AutoSwitch
import com.harsh.peakbud.data.regions.PackFile
import com.harsh.peakbud.data.regions.PackKind
import com.harsh.peakbud.data.regions.RegionPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import okio.Path.Companion.toPath

class AutoSwitchTest {
    private fun pack(id: String, observer: GeoBounds, kind: PackKind = PackKind.AREA) =
        RegionPack("/regions/$id".toPath(), id, id, "1", observer, observer, 30_000.0,
            GeoPoint((observer.south + observer.north) / 2, (observer.west + observer.east) / 2), 0.0, "test", emptyList(), kind)

    private val west = pack("west", GeoBounds(46.0, 7.0, 46.5, 7.5))
    private val east = pack("east", GeoBounds(46.0, 7.5, 46.5, 8.0))
    private val packs = listOf(west, east)

    @Test fun staysInsideTheActiveArea() =
        assertNull(AutoSwitch.choose(GeoPoint(46.25, 7.25), 10.0, west, packs))

    @Test fun staysJustPastTheEdgeSoBordersDoNotFlipBackAndForth() =
        // ~230 m east of the shared edge: inside "east", but within the 500 m margin of "west".
        assertNull(AutoSwitch.choose(GeoPoint(46.25, 7.503), 10.0, west, packs))

    @Test fun switchesOnceClearlyInsideAnotherArea() =
        assertEquals("east", AutoSwitch.choose(GeoPoint(46.25, 7.6), 10.0, west, packs)?.id)

    @Test fun coarseFixesNeverSwitch() =
        assertNull(AutoSwitch.choose(GeoPoint(46.25, 7.75), 250.0, west, packs))

    @Test fun poorAccuracyWidensTheMargin() {
        // ~1.5 km past the edge switches even at ±90 m; ~300 m past it does not.
        assertEquals("east", AutoSwitch.choose(GeoPoint(46.25, 7.52), 90.0, west, packs)?.id)
        assertNull(AutoSwitch.choose(GeoPoint(46.25, 7.504), 90.0, west, packs))
    }

    @Test fun picksTheAreaThePhoneIsDeepestInside() {
        val big = pack("big", GeoBounds(45.0, 9.0, 47.0, 11.0))
        val small = pack("small", GeoBounds(45.9, 9.9, 46.1, 10.1))
        assertEquals("big", AutoSwitch.choose(GeoPoint(46.0, 10.0), 10.0, west, listOf(west, small, big))?.id)
    }

    @Test fun ignoresFarViewPacksAndPlacesWithNoArea() {
        val far = pack("far", GeoBounds(40.0, 0.0, 50.0, 20.0), PackKind.FAR)
        assertNull(AutoSwitch.choose(GeoPoint(46.25, 9.0), 10.0, west, listOf(west, far)))
        assertNull(AutoSwitch.choose(GeoPoint(10.0, 10.0), 10.0, west, packs))
    }

    @Test fun picksAnAreaWhenNoneIsActive() =
        assertEquals("west", AutoSwitch.choose(GeoPoint(46.25, 7.25), 10.0, null, packs)?.id)

    @Test fun theStandingAreaCountsAsInside() {
        // Like Zermatt: a tight observer box on two complete 1° tiles, so the standing area reaches far beyond it.
        fun tile(name: String) = PackFile("terrain/$name", 3601L * 3601 * 2, "0".repeat(64))
        val zermatt = RegionPack("/regions/zermatt".toPath(), "zermatt", "Zermatt", "1", GeoBounds(45.0, 7.0, 47.0, 8.0),
            GeoBounds(45.96, 7.72, 46.02, 7.8), 15_000.0, GeoPoint(45.9836, 7.7843), 0.0, "test",
            listOf(tile("N45E007.hgt"), tile("N46E007.hgt")))
        val outsideBoxButStandable = GeoPoint(46.3, 7.5)
        assertTrue(zermatt.canStand(outsideBoxButStandable))
        assertTrue(AutoSwitch.standDepthM(zermatt, outsideBoxButStandable) > 0)
        // Walking there with Zermatt active keeps it; arriving from elsewhere switches to it.
        val elsewhere = pack("elsewhere", GeoBounds(44.0, 9.0, 44.5, 9.5))
        assertNull(AutoSwitch.choose(outsideBoxButStandable, 10.0, zermatt, listOf(zermatt, elsewhere)))
        assertEquals("zermatt", AutoSwitch.choose(outsideBoxButStandable, 10.0, elsewhere, listOf(zermatt, elsewhere))?.id)
        // Past the standing area (view would leave the terrain) it is no longer a candidate.
        assertTrue(AutoSwitch.standDepthM(zermatt, GeoPoint(46.95, 7.5)) < 0)
    }

    @Test fun depthIsPositiveInsideAndNegativeOutside() {
        val box = GeoBounds(46.0, 7.0, 46.5, 7.5)
        assertTrue(AutoSwitch.depthM(box, GeoPoint(46.25, 7.25)) > 19_000)
        val outside = AutoSwitch.depthM(box, GeoPoint(46.509, 7.25))  // ~1 km north
        assertTrue("$outside", outside in -1_100.0..-900.0)
    }
}
