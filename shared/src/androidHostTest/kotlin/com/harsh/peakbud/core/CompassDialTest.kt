package com.harsh.peakbud.core

import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Peak
import com.harsh.peakbud.core.model.PeakReason
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.model.Visibility
import com.harsh.peakbud.core.projection.CompassDial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompassDialTest {
    @Test fun distanceGrowsFromCentreToRimAndSpreadsNearPeaks() {
        assertEquals(0.0, CompassDial.radiusFraction(0.0, 100_000.0), 1e-9)
        assertEquals(1.0, CompassDial.radiusFraction(100_000.0, 100_000.0), 1e-9)
        assertEquals(1.0, CompassDial.radiusFraction(150_000.0, 100_000.0), 1e-9)  // beyond the reach stays on the rim
        val near = CompassDial.radiusFraction(5_000.0, 100_000.0)
        assertTrue("a peak at 5 % of the reach is not squeezed into the centre: $near", near > .3)
        assertTrue(CompassDial.radiusFraction(10_000.0, 100_000.0) > near)
    }

    @Test fun headingPointsUpAndBearingsRunClockwise() {
        val (ux, uy) = CompassDial.offset(90.0, 90.0, 1.0)
        assertEquals(0.0, ux, 1e-9); assertEquals(-1.0, uy, 1e-9)  // facing east, east is up
        val (rx, ry) = CompassDial.offset(180.0, 90.0, 1.0)
        assertEquals(1.0, rx, 1e-9); assertEquals(0.0, ry, 1e-9)  // south is then to the right
        assertEquals(180.0, CompassDial.bearingAt(rx, ry, 90.0), 1e-9)
        assertEquals(350.0, CompassDial.bearingAt(0.0, -1.0, 350.0), 1e-9)
    }

    @Test fun reachFitsTheFarthestPeakInsideTheScene() {
        assertEquals(54_000.0, CompassDial.reach(listOf(10_000.0, 50_000.0), 200_000.0), 1e-6)
        assertEquals(60_000.0, CompassDial.reach(listOf(59_000.0), 60_000.0), 1e-6)
        assertEquals(30_000.0, CompassDial.reach(emptyList(), 30_000.0), 1e-6)
    }

    @Test fun ringsAreRoundAndInsideTheReach() {
        val rings = CompassDial.rings(120_000.0)
        assertTrue("$rings", rings.isNotEmpty() && rings.size <= 3)
        assertTrue("$rings", rings.all { it < 120_000.0 * .9 })
        assertEquals(rings.sorted(), rings)
    }

    private fun view(id: String, distanceM: Double) = PeakView(Peak(id, id, GeoPoint(30.0, 78.0), 4000.0, "test"), distanceM, 90.0, 1.0, 4000.0,
        Visibility.TERRAIN_VISIBLE, reason = PeakReason.VISIBLE)

    @Test fun hiddenPeaksAreTheTallestOccludedOnesWithoutTheFocused() {
        fun hidden(id: String, heightM: Double, distanceM: Double = 20_000.0) = view(id, distanceM).copy(
            peak = Peak(id, id, GeoPoint(30.0, 78.0), heightM, "test"), visibility = Visibility.OCCLUDED)
        val peaks = listOf(view("seen", 5_000.0), hidden("low", 3_000.0), hidden("giant", 8_000.0), hidden("mid", 6_000.0), hidden("underfoot", 9_000.0, 50.0))
        assertEquals(listOf("giant", "mid"), CompassDial.hiddenAround(peaks, focusedId = null, limit = 2).map { it.peak.id })
        assertEquals(listOf("mid", "low"), CompassDial.hiddenAround(peaks, focusedId = "giant", limit = 8).map { it.peak.id })
    }

    @Test fun aMountainListedTwiceShowsOnce() {
        fun entry(id: String, name: String, visibility: Visibility) = view(id, 90_000.0).copy(
            peak = Peak(id, name, GeoPoint(30.0, 78.0), 7816.0, "test"), visibility = visibility)
        val twice = listOf(entry("a", "Nanda Devi", Visibility.OCCLUDED), entry("b", "Nanda Devi", Visibility.OCCLUDED))
        assertEquals(1, CompassDial.hiddenAround(twice, focusedId = null, limit = 8).size)
        val oneSeen = listOf(entry("a", "Nanda Devi", Visibility.TERRAIN_VISIBLE), entry("b", "Nanda Devi", Visibility.OCCLUDED))
        assertTrue(CompassDial.hiddenAround(oneSeen, focusedId = null, limit = 8).isEmpty())
    }

    @Test fun peaksUnderfootAreLeftOutUnlessFocused() {
        val peaks = listOf(view("summit", 40.0), view("shoulder", 299.0), view("next", 300.0), view("far", 25_000.0))
        assertEquals(listOf("next", "far"), CompassDial.aroundYou(peaks, focusedId = null).map { it.peak.id })
        assertEquals(listOf("summit", "next", "far"), CompassDial.aroundYou(peaks, focusedId = "summit").map { it.peak.id })
    }

    @Test fun farHiddenPeaksDoNotStretchTheDial() {
        fun hidden(id: String, distanceM: Double) = view(id, distanceM).copy(visibility = Visibility.OCCLUDED)
        val peaks = listOf(view("seen", 12_000.0), hidden("behind the ridge", 25_000.0), hidden("Dhaulagiri", 480_000.0))
        assertEquals(listOf("behind the ridge"), CompassDial.hiddenAround(peaks, focusedId = null, limit = 8, withinM = 30_000.0).map { it.peak.id })
    }
}
