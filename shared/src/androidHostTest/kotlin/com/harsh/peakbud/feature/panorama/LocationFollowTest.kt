package com.harsh.peakbud.feature.panorama

import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.regions.PackKind
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.device.PositionFix
import com.harsh.peakbud.feature.panorama.LocationStart.Action
import okio.Path.Companion.toPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When location following starts on its own (#30, #31) and what opens after deleting the open area (#32). */
class LocationFollowTest {
    @Test fun followsOnlyOnceAtLaunchSoRebuildsKeepTheChoice() {
        val start = LocationStart()
        assertEquals(Action.START, start.launch(granted = true))
        // Rotating, switching Simple/Full: a new composition launches again but nothing happens.
        assertEquals(Action.NONE, start.launch(granted = true))
        assertEquals(Action.NONE, start.checked(granted = true, following = false))
    }

    @Test fun asksOnceWhenAccessIsMissingAtLaunch() {
        val start = LocationStart()
        assertEquals(Action.ASK, start.launch(granted = false))
        assertEquals(Action.NONE, start.launch(granted = false))
        assertEquals(Action.DENIED, start.answered(granted = false, following = false))
        assertEquals(Action.NONE, start.checked(granted = false, following = false))
    }

    @Test fun accessGrantedLaterInSettingsStartsFollowing() {
        val start = LocationStart()
        start.launch(granted = false)
        start.answered(granted = false, following = false)
        assertEquals(Action.START, start.checked(granted = true, following = false))
        // Picked up once, not on every return.
        assertEquals(Action.NONE, start.checked(granted = true, following = true))
    }

    @Test fun aChosenSpotIsKeptWhenAccessIsGrantedLater() {
        val start = LocationStart()
        start.launch(granted = false)
        start.spotChosen = true
        assertEquals(Action.NONE, start.checked(granted = true, following = false))
    }

    @Test fun resumeBeforeLaunchOnlyRecords() {
        val start = LocationStart()
        assertEquals(Action.NONE, start.checked(granted = true, following = false))
        assertEquals(Action.START, start.launch(granted = true))
    }

    @Test fun grantFromTheDialogStartsOnceWhicheverArrivesFirst() {
        // The resume check comes first, then the dialog's answer.
        LocationStart().run {
            launch(granted = false)
            assertEquals(Action.START, checked(granted = true, following = false))
            assertEquals(Action.NONE, answered(granted = true, following = true))
        }
        // The answer comes first, then the resume check.
        LocationStart().run {
            launch(granted = false)
            assertEquals(Action.START, answered(granted = true, following = false))
            assertEquals(Action.NONE, checked(granted = true, following = true))
        }
    }

    @Test fun accessTakenAwayWhileFollowingStopsIt() {
        val start = LocationStart()
        start.launch(granted = true)
        assertEquals(Action.DENIED, start.checked(granted = false, following = true))
    }

    @Test fun aFreshFixSurvivesUpdatesRestarting() {
        assertTrue(keepsFix(gpsFresh = true, lastFixElapsedMs = 10_000, nowMs = 25_000))
        assertFalse("old fix", keepsFix(gpsFresh = true, lastFixElapsedMs = 10_000, nowMs = 10_000 + FRESH_FIX_MS + 1))
        assertFalse("no fix yet", keepsFix(gpsFresh = false, lastFixElapsedMs = null, nowMs = 25_000))
        assertFalse("already out of date", keepsFix(gpsFresh = false, lastFixElapsedMs = 10_000, nowMs = 25_000))
    }

    private fun pack(id: String, observer: GeoBounds, kind: PackKind = PackKind.AREA) =
        RegionPack("/regions/$id".toPath(), id, id, "1", observer, observer, 30_000.0,
            GeoPoint((observer.south + observer.north) / 2, (observer.west + observer.east) / 2), 0.0, "test", emptyList(), kind)
    private val west = pack("west", GeoBounds(46.0, 7.0, 46.5, 7.5))
    private val east = pack("east", GeoBounds(46.0, 7.5, 46.5, 8.0))
    private val far = pack("far", GeoBounds(46.0, 7.0, 46.5, 7.5), PackKind.FAR)
    private val packs = listOf(far, west, east)
    private fun fix(point: GeoPoint, accuracy: Float = 10f) = PositionFix(point, accuracy, 0)

    @Test fun deletingTheOpenAreaFallsBackToTheAreaYouStandIn() {
        val next = areaAfterDelete(east, packs, fix(GeoPoint(46.25, 7.25)), following = true, recent = listOf("east"))
        assertEquals("west", next.pack?.id)
        assertTrue(next.follow)
        // Also when a spot was chosen but a fix was had.
        assertEquals(AfterDelete(west, true), areaAfterDelete(east, packs, fix(GeoPoint(46.25, 7.25)), following = false, recent = emptyList()))
    }

    @Test fun deletingTheOpenAreaKeepsFollowingWhenNoOtherAreaCoversYou() {
        val next = areaAfterDelete(east, packs, fix(GeoPoint(47.5, 9.0)), following = true, recent = listOf("west", "east"))
        assertNull(next.pack)
        assertTrue("location following stays on", next.follow)
        // A coarse fix never picks an area; following stays on so a better fix can.
        assertEquals(AfterDelete(null, true), areaAfterDelete(east, packs, fix(GeoPoint(46.25, 7.25), 300f), following = true, recent = emptyList()))
    }

    @Test fun followingWithNoFixYetOpensTheMostRecentAreaAndKeepsFollowing() {
        // Location off, or no fix yet: Home was left empty although other areas were downloaded.
        assertEquals(AfterDelete(west, true), areaAfterDelete(east, packs, null, following = true, recent = listOf("west", "east")))
        assertEquals(AfterDelete(null, true), areaAfterDelete(east, packs, null, following = true, recent = emptyList()))
    }

    @Test fun withoutLocationTheMostRecentAreaOpens() {
        assertEquals(AfterDelete(west, false), areaAfterDelete(east, packs, null, following = false, recent = listOf("west", "east")))
        assertEquals(AfterDelete(null, false), areaAfterDelete(east, packs, null, following = false, recent = listOf("east")))
        // Far views are never opened as an area.
        assertEquals(AfterDelete(null, false), areaAfterDelete(east, packs, null, following = false, recent = listOf("far")))
    }

    @Test fun leavingDemoModeForAChosenSpotKeepsIt() {
        // Demo mode switched off: the real location comes back, with or without an area to restore.
        assertTrue(PanoramaState().followAfterDemo(areaRestored = false, spotChosen = false))
        assertTrue(PanoramaState(activePack = area).followAfterDemo(areaRestored = true, spotChosen = false))
        // Left through a map link (#121) or by opening an area somewhere else.
        assertFalse(PanoramaState(activePack = area).followAfterDemo(areaRestored = false, spotChosen = true))
        assertFalse(PanoramaState(activePack = area).followAfterDemo(areaRestored = false, spotChosen = false))
        assertFalse(PanoramaState(activePack = area, gpsFix = PositionFix(GeoPoint(10.0, 10.0), 5f, 0)).followAfterDemo(areaRestored = false, spotChosen = false))
        assertTrue(PanoramaState(activePack = area, gpsFix = PositionFix(GeoPoint(30.7, 79.1), 5f, 0)).followAfterDemo(areaRestored = false, spotChosen = false))
    }

    private val area = RegionPack("/tmp/a".toPath(), "a", "A", "1", GeoBounds(30.6, 79.0, 30.8, 79.2), GeoBounds(30.0, 79.0, 31.0, 80.0), 30_000.0,
        GeoPoint(30.7, 79.1), 0.0, "test", emptyList())
}
