package com.harsh.peakbud.ui.simple

import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.device.PositionFix
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.ui.simple.theme.*
import com.harsh.peakbud.data.settings.HeightFilter
import org.junit.Assert.*
import org.junit.Test

class SimpleUiLogicTest {
    private fun peak(id: String, bearing: Double, distanceM: Double = 10_000.0, heightM: Double = 3000.0, visibility: Visibility = Visibility.TERRAIN_VISIBLE) =
        PeakView(Peak(id, id, GeoPoint(0.0, 0.0), heightM, "test"), distanceM, bearing, 2.0, heightM, visibility, reason = PeakReason.VISIBLE)

    private fun scene(standingM: Double, vararg peaks: PeakView) =
        MountainScene(Observer(GeoPoint(0.0, 0.0), standingM), emptyList(), peaks.toList(), 50_000.0)

    @Test fun heightFilterKeepsVisiblePeaksByHeightAboveWhereYouStand() {
        val s = scene(3000.0, peak("low", 0.0, heightM = 2900.0), peak("bit-higher", 1.0, heightM = 3200.0), peak("much-higher", 2.0, heightM = 3600.0),
            peak("hidden-giant", 3.0, heightM = 4500.0, visibility = Visibility.OCCLUDED), peak("maybe", 4.0, heightM = 4000.0, visibility = Visibility.UNCERTAIN))
        fun ids(f: HeightFilter) = simpleUiPeaks(s, f).map { it.peak.id }.toSet()
        assertEquals(setOf("low", "bit-higher", "much-higher"), ids(HeightFilter.ALL_VISIBLE))
        assertEquals(setOf("bit-higher", "much-higher"), ids(HeightFilter.HIGHER))
        assertEquals(setOf("much-higher"), ids(HeightFilter.MUCH_HIGHER))
        assertTrue(simpleUiPeaks(null, HeightFilter.ALL_VISIBLE).isEmpty())
    }

    @Test fun onASummitTheFilterCanBeEmptyAndSaysWhy() {
        val summit = scene(4400.0, peak("a", 0.0, heightM = 4000.0), peak("b", 10.0, heightM = 4300.0))
        assertTrue(simpleUiPeaks(summit, HeightFilter.HIGHER).isEmpty())
        assertEquals(2, simpleUiPeaks(summit, HeightFilter.ALL_VISIBLE).size)
        val strings = com.harsh.peakbud.ui.text.TrailStrings.Default
        assertEquals("No peaks higher than you here", emptyFilterHint(HeightFilter.HIGHER, false, strings))
        assertEquals("No peaks 500 m+ above you here", emptyFilterHint(HeightFilter.MUCH_HIGHER, false, strings))
        assertNull(emptyFilterHint(HeightFilter.ALL_VISIBLE, false, strings))
    }

    @Test fun peaksWithoutAKnownHeightPassOnlyTheAllFilter() {
        val unknown = PeakView(Peak("u", "u", GeoPoint(0.0, 0.0), null, "test"), 1000.0, 0.0, 2.0, null, Visibility.TERRAIN_VISIBLE, reason = PeakReason.VISIBLE)
        val s = scene(1000.0, unknown)
        assertEquals(1, simpleUiPeaks(s, HeightFilter.ALL_VISIBLE).size)
        assertTrue(simpleUiPeaks(s, HeightFilter.HIGHER).isEmpty())
    }

    @Test fun filterLabelsRespectUnits() {
        val strings = com.harsh.peakbud.ui.text.TrailStrings.Default
        assertEquals("500 m+ above me", filterLabel(HeightFilter.MUCH_HIGHER, false, strings))
        assertEquals("1,600 ft+ above me", filterLabel(HeightFilter.MUCH_HIGHER, true, strings))
        assertEquals("Higher than me", filterLabel(HeightFilter.HIGHER, true, strings))
    }

    @Test fun whereAmIShowsPlaceAndGroupedHeight() {
        val strings = com.harsh.peakbud.ui.text.TrailStrings.Default
        assertEquals("Gornergrat · 3,089 m", whereAmI("Gornergrat", 3089.2, false, strings))
        assertEquals("You · 3,089 m", whereAmI(null, 3089.0, false, strings))
        assertEquals("Gornergrat · 10,135 ft", whereAmI("Gornergrat", 3089.0, true, strings))
        assertEquals("Gornergrat", whereAmI("Gornergrat", null, false, strings))
        assertNull(whereAmI(null, null, false, strings))
    }

    @Test fun depthHazeAndLabelScaleGrowWithDistance() {
        assertEquals(0f, SimpleDepth.haze(500.0), 0f)
        assertEquals(.5f, SimpleDepth.haze(10_000.0), 1e-4f)
        assertEquals(1f, SimpleDepth.haze(200_000.0), 0f)
        assertEquals(1f, SimpleDepth.pinTextScale(3_000.0), 0f)
        assertEquals(.85f, SimpleDepth.pinTextScale(100_000.0), 1e-6f)
        listOf(DepthColors.Day, DepthColors.Night).forEach { c ->
            assertEquals(c.nearTop, c.fill(0f).first); assertEquals(c.haze, c.fill(1f).first)
            assertTrue(c.crestFor(1f).alpha < c.crestFor(0f).alpha)
        }
        // Far ridges sit closer to the sky colour than near ones (aerial perspective).
        assertTrue(contrast(DepthColors.Day.haze, SlateDayScene.skyBottom) < contrast(DepthColors.Day.nearTop, SlateDayScene.skyBottom))
        assertTrue(contrast(DepthColors.Night.haze, SlateNightScene.skyBottom) < contrast(DepthColors.Night.nearTop, SlateNightScene.skyBottom))
    }

    @Test fun eyeLineLabelIsQuietButReadableOnSkyAndRock() {
        listOf(EyeLineColors.Day, EyeLineColors.Night).forEach { e ->
            // No pill: the light text relies on its thin dark halo over pale sky and snow, and on itself over dark rock.
            listOf(SlateDayScene.skyTop, SlateDayScene.skyBottom, SlateNightScene.skyBottom, Color.White).forEach { sky ->
                readable("eye line label over sky $sky", e.labelText, e.labelHalo.compositeOver(sky))
            }
            listOf(DepthColors.Day.nearTop, DepthColors.Day.nearBottom, DepthColors.Night.nearTop, DepthColors.Day.haze).forEach { rock ->
                readable("eye line label over rock $rock", e.labelText, e.labelHalo.compositeOver(rock))
            }
            readable("eye line label over dark rock without halo", e.labelText, DepthColors.Day.nearBottom)
            assertTrue(e.line.alpha < 1f)
            assertTrue(e.labelHalo.alpha < 1f)
        }
    }

    @Test fun heightDifferencesAreSignedGroupedAndInTheChosenUnits() {
        val strings = com.harsh.peakbud.ui.text.TrailStrings.Default
        assertEquals("+1,436 m", heightDifference(1436.2, false, strings))
        assertEquals("−210 m", heightDifference(-210.0, false, strings))
        assertEquals("0 m", heightDifference(0.3, false, strings))
        assertEquals("+4,711 ft", heightDifference(1436.0, true, strings))
        assertEquals("1,436 m above you", relativeToYou(1436.0, false, strings))
        assertEquals("210 m below you", relativeToYou(-210.0, false, strings))
        assertEquals("About your height", relativeToYou(4.0, false, strings))
    }

    @Test fun eyeLineLabelKeepsThePlaceShort() {
        val strings = com.harsh.peakbud.ui.text.TrailStrings.Default
        assertEquals("Zermatt · 3,109 m", eyeLineLabel("Zermatt, Wallis", 3109.0, false, strings))
        assertEquals("You · 3,109 m", eyeLineLabel(null, 3109.0, false, strings))
        assertEquals("You · 3,109 m", eyeLineLabel("  ", 3109.0, false, strings))
        assertNull(eyeLineLabel(null, null, false, strings))
    }

    @Test fun labelsAreLiftedWhenTheyWouldOverlapAndStayOnScreen() {
        val boxes = listOf(SimplePins.Box("a", 100f, 500f, 120f, 30f), SimplePins.Box("b", 200f, 500f, 120f, 30f))
        val placed = SimplePins.layout(boxes, top = 0f, width = 400f, stick = 20f, rowStep = 36f, gap = 2f)
        assertEquals(listOf("a", "b"), placed.map { it.item })
        assertFalse(placed[0].card.overlaps(placed[1].card))
        assertTrue(placed[1].card.bottom < placed[0].card.top)
        // Near the right edge the card is pulled back inside.
        val edge = SimplePins.layout(listOf(SimplePins.Box("e", 395f, 500f, 120f, 30f)), 0f, 400f, 20f, 36f, 2f).single()
        assertEquals(400f, edge.card.right, 0.01f)
    }

    @Test fun labelsStayClearOfTheNavigationRail() {
        val placed = SimplePins.layout(listOf(SimplePins.Box("under", 40f, 500f, 120f, 30f), SimplePins.Box("near", 110f, 500f, 120f, 30f)),
            top = 0f, width = 800f, stick = 20f, rowStep = 36f, gap = 2f, start = 80f)
        assertEquals(listOf("near"), placed.map { it.item })
        assertEquals(80f, placed.single().card.left, .01f)
    }

    @Test fun zoomFactorIsTheCameraFieldOfViewOverTheSkylines() {
        assertEquals(1.0, SimpleZoom.factor(66.0, 66.0), 1e-9)
        assertEquals(2.0, SimpleZoom.factor(33.0, 66.0), 1e-9)
        assertEquals(.5, SimpleZoom.factor(132.0, 66.0), 1e-9)
        assertEquals(66.0, SimpleZoom.fovFor(1.0, 66.0), 1e-9)
        // Clamped to the skyline's own limits (35°–120°).
        assertEquals(120.0, SimpleZoom.fovFor(.5, 66.0), 1e-9)
        assertEquals(35.0, SimpleZoom.fovFor(4.0, 66.0), 1e-9)
        // Without a camera reading the skyline's default view is 1×.
        assertEquals(1.0, SimpleZoom.factor(100.0, SimpleZoom.DEFAULT_REFERENCE_FOV), 1e-9)
    }

    @Test fun zoomLabelsLookLikeACameraApp() {
        assertEquals("1×", SimpleZoom.label(1.0))
        assertEquals("1×", SimpleZoom.label(1.02))
        assertEquals("0.5×", SimpleZoom.label(.5))
        assertEquals("0.7×", SimpleZoom.label(.68))
        assertEquals("1.5×", SimpleZoom.label(1.46))
        assertEquals("1.9×", SimpleZoom.label(1.9))
        assertEquals("2×", SimpleZoom.label(1.96))
        assertEquals("3×", SimpleZoom.label(2.86))
    }

    @Test fun tappingTheZoomChipStepsThroughTheReachableStops() {
        // Reference 100°: 0.5× would be 200°, clamped to 120° (0.83×); 2× is 50°.
        assertEquals(100.0, SimpleZoom.nextStopFov(120.0, 100.0), 1e-9)   // 0.83× → 1×
        assertEquals(50.0, SimpleZoom.nextStopFov(100.0, 100.0), 1e-9)    // 1× → 2×
        assertEquals(50.0, SimpleZoom.nextStopFov(70.0, 100.0), 1e-9)     // 1.4× → next stop up, 2×
        assertEquals(120.0, SimpleZoom.nextStopFov(50.0, 100.0), 1e-9)    // 2× → wraps to the widest
        assertEquals(120.0, SimpleZoom.nextStopFov(35.0, 100.0), 1e-9)    // beyond 2× → widest
        // Reference 66° (a phone camera): 0.5× = 120° is reachable, 2× = 35° (1.89×) is the clamped top stop.
        assertEquals(66.0, SimpleZoom.nextStopFov(120.0, 66.0), 1e-9)
        assertEquals(35.0, SimpleZoom.nextStopFov(66.0, 66.0), 1e-9)
        assertEquals(120.0, SimpleZoom.nextStopFov(35.0, 66.0), 1e-9)
    }

    @Test fun labelsWithNoRoomAreDropped() {
        // Summit right under the top edge: no room for a card above it.
        assertTrue(SimplePins.layout(listOf(SimplePins.Box("x", 100f, 20f, 80f, 30f)), top = 10f, width = 400f, stick = 20f, rowStep = 36f, gap = 2f).isEmpty())
        // Three identical summits with two lift rows: the third does not fit.
        val same = (1..3).map { SimplePins.Box("s$it", 200f, 500f, 120f, 30f) }
        assertEquals(1, SimplePins.layout(same, 0f, 400f, 20f, 36f, 2f).size)  // stacked cards would cross the first card's stick
    }

    private fun contrast(fg: Color, bg: Color): Float {
        val a = fg.compositeOver(bg).luminance(); val b = bg.luminance()
        return (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
    }
    private fun readable(name: String, fg: Color, bg: Color) = assertTrue("$name contrast ${contrast(fg, bg)} < 4.5", contrast(fg, bg) >= 4.5f)

    @Test fun slateTextMeetsWcagAaInBothThemes() {
        listOf(SlateLightColors, SlateDarkColors).forEach { c ->
            readable("background", c.onBackground, c.background)
            readable("surface", c.onSurface, c.surface)
            readable("secondary text", c.onSurfaceVariant, c.surface)
            readable("secondary text on container", c.onSurfaceVariant, c.surfaceContainerHigh)
            readable("primary button", c.onPrimary, c.primary)
            readable("primary text", c.primary, c.surface)
            readable("tonal button", c.onSecondaryContainer, c.secondaryContainer)
            readable("primary container", c.onPrimaryContainer, c.primaryContainer)
            readable("warning", c.onTertiaryContainer, c.tertiaryContainer)
            readable("error", c.onErrorContainer, c.errorContainer)
        }
        listOf(SlateDayScene, SlateNightScene).forEach { s ->
            readable("label", s.labelText, s.labelSurface)
            listOf(s.skyTop, s.skyMiddle, s.skyBottom).forEach { readable("axis on sky", s.axis, it) }
        }
    }

    @Test fun simplePinsStayReadableOverSnowAndRock() {
        val pins = SimplePinColors()
        listOf(Color.White, Color.Black, Color(0xFF6B7B5A)).forEach { photo ->
            val card = pins.card.compositeOver(photo)
            readable("pin name", pins.name, card)
            readable("pin detail", pins.detail, card)
        }
    }

    @Test fun simpleModeShowsOneNoticeTheMostImportantFirst() {
        fun notice(state: PanoramaState, camera: Boolean = false, nothing: Boolean = false, online: Boolean = false, filtered: Boolean = false) =
            simpleNotice(state, camera, nothing, online, filtered)
        val all = PanoramaState(message = "Something went wrong", locationBlocked = true, scene = scene(100.0))
        assertEquals(SimpleNotice.MESSAGE, notice(all, nothing = true, filtered = true))
        assertEquals(SimpleNotice.LOCATION, notice(all.copy(message = null), nothing = true, filtered = true))
        assertEquals(SimpleNotice.EMPTY, notice(PanoramaState(), nothing = true))
        assertNull(notice(PanoramaState(), nothing = true, camera = true))  // the camera says so itself
        // A chosen spot on screen with location not followed needs no notice (#124).
        assertNull(notice(PanoramaState(scene = scene(100.0), spotName = "Deoria Tal")))
        assertEquals(SimpleNotice.FILTER, notice(PanoramaState(scene = scene(100.0)), filtered = true))
    }

    @Test fun lookingForYouIsShownOnlyWhileTheViewIsSomewhereElse() {
        val strings = com.harsh.peakbud.ui.text.TrailStrings.Default
        val away = PanoramaState(followingGps = true, point = GeoPoint(31.02, 78.17), gpsStatus = "Finding your location. Open sky helps.")
        assertEquals(Locating("Finding your location…", true), locating(away, strings))
        // An old fix elsewhere doesn't count; one at the view's own spot being refreshed does, quietly.
        assertNotNull(locating(away.copy(gpsFix = PositionFix(GeoPoint(28.6, 77.2), 10f, 0)), strings))
        assertNull(locating(away.copy(gpsFix = PositionFix(GeoPoint(31.021, 78.17), 10f, 0)), strings))
        assertNull(locating(away.copy(gpsFresh = true), strings))
        assertNull(locating(away.copy(followingGps = false), strings))
        // Location switched off for the phone: said, without a spinner that never ends.
        assertEquals(Locating("Location is off. Turn it on in Android settings.", false), locating(away.copy(gpsStatus = "Location is off. Turn it on in Android settings."), strings))
    }
}
