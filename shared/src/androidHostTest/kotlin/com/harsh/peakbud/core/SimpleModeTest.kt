package com.harsh.peakbud.core

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.projection.simplePeakList
import com.harsh.peakbud.core.projection.simplePeaks
import com.harsh.peakbud.core.projection.toLabel
import com.harsh.peakbud.data.settings.AppSettings
import com.harsh.peakbud.data.settings.CLASSIC_OFFER_MINUTES
import com.harsh.peakbud.data.settings.Hint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import org.junit.Assert.*
import org.junit.Test

class SimpleModeTest {
    private fun peak(id: String, visibility: Visibility, distanceM: Double = 10_000.0, heightM: Double = 3000.0, elevationDeg: Double? = 2.0) =
        PeakView(Peak(id, id, GeoPoint(0.0, 0.0), heightM, "test"), distanceM, 90.0, elevationDeg, heightM, visibility, reason = PeakReason.VISIBLE)

    private val peaks = listOf(
        peak("visible-far", Visibility.TERRAIN_VISIBLE, 20_000.0),
        peak("visible-mid", Visibility.TERRAIN_VISIBLE, 12_000.0),
        peak("maybe", Visibility.UNCERTAIN, 5_000.0),
        peak("hidden", Visibility.OCCLUDED, 3_000.0, heightM = 6000.0),
        peak("unknown", Visibility.UNKNOWN, 2_000.0),
        peak("below-eye", Visibility.TERRAIN_VISIBLE, 4_000.0, elevationDeg = -1.5),
        peak("visible-near", Visibility.TERRAIN_VISIBLE, 8_000.0, elevationDeg = 0.0),
    )

    private fun ids(list: List<PeakView>) = list.map { it.peak.id }

    @Test fun simpleModeKeepsVisiblePeaksAtOrAboveEyeLevel() {
        assertEquals(setOf("visible-far", "visible-mid", "visible-near"), ids(simplePeaks(peaks)).toSet())
    }

    @Test fun belowEyeLevelPeaksAreDropped() {
        assertFalse("below-eye" in ids(simplePeaks(peaks)))
        // A summit far away that sinks below the horizon is left out, however high it is.
        val farGiant = peak("far-giant", Visibility.TERRAIN_VISIBLE, 150_000.0, heightM = 8000.0, elevationDeg = -0.1)
        assertFalse("far-giant" in ids(simplePeaks(peaks + farGiant)))
    }

    @Test fun hiddenMaybeAndUnknownPeaksAreDropped() {
        val shown = ids(simplePeaks(peaks))
        listOf("hidden", "maybe", "unknown").forEach { assertFalse(it, it in shown) }
    }

    @Test fun onATopFewerThanThreeAboveEyeLevelFallsBackToTheFiveHighestVisible() {
        val summit = listOf(
            peak("above", Visibility.TERRAIN_VISIBLE, heightM = 2000.0, elevationDeg = .5),
            peak("h1", Visibility.TERRAIN_VISIBLE, heightM = 1900.0, elevationDeg = -1.0),
            peak("h2", Visibility.TERRAIN_VISIBLE, heightM = 1800.0, elevationDeg = -1.0),
            peak("h3", Visibility.TERRAIN_VISIBLE, heightM = 2500.0, elevationDeg = -0.5),
            peak("h4", Visibility.TERRAIN_VISIBLE, heightM = 1000.0, elevationDeg = -3.0),
            peak("h5", Visibility.TERRAIN_VISIBLE, heightM = 1500.0, elevationDeg = -2.0),
            peak("h6", Visibility.TERRAIN_VISIBLE, heightM = 900.0, elevationDeg = -3.0),
            peak("hidden-giant", Visibility.OCCLUDED, heightM = 7000.0, elevationDeg = 1.0),
        )
        assertEquals(listOf("h3", "above", "h1", "h2", "h5"), ids(simplePeaks(summit)))
        // Fewer visible peaks than the fallback: all of them, never hidden ones.
        assertEquals(listOf("h3", "h1"), ids(simplePeaks(summit.filter { it.peak.id in setOf("h1", "h3", "hidden-giant") })))
        assertTrue(simplePeaks(emptyList()).isEmpty())
    }

    @Test fun simpleModeLabelsUseTheRuleAndFullModeDoesNot() {
        assertEquals(ids(simplePeaks(peaks)).toSet(), ids(peaks.toLabel(showUncertain = true, focusedId = null, simple = true)).toSet())
        assertEquals(peaks.toLabel(true, "hidden"), peaks.toLabel(true, "hidden", simple = false))
        assertEquals(peaks.toLabel(false, null), peaks.toLabel(false, null, simple = false))
        val full = ids(peaks.toLabel(true, null, simple = false))
        assertTrue("maybe" in full && "below-eye" in full)
        assertEquals("hidden", peaks.toLabel(true, "hidden", simple = false).first().peak.id)
    }

    @Test fun simpleModeDoesNotLabelAFocusedPeakOutsideTheRule() {
        assertFalse("hidden" in ids(peaks.toLabel(true, "hidden", simple = true)))
        assertFalse("below-eye" in ids(peaks.toLabel(true, "below-eye", simple = true)))
        assertEquals("visible-near", peaks.toLabel(true, "visible-near", simple = true).first().peak.id)
    }

    @Test fun simplePeakListIsTheRuleNearestFirst() {
        assertEquals(listOf("visible-near", "visible-mid", "visible-far"), ids(peaks.simplePeakList()))
        assertTrue(emptyList<PeakView>().simplePeakList().isEmpty())
    }

    private fun <T> withSettings(block: suspend (AppSettings, androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>) -> T): T {
        val dir = kotlin.io.path.createTempDirectory("settings").toFile()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val store = PreferenceDataStoreFactory.createWithPath(scope = scope) { dir.resolve(AppSettings.FILE_NAME).toOkioPath() }
            return runBlocking { block(AppSettings(store), store) }
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    @Test fun aNewInstallStaysSimpleAfterTheTutorial() = withSettings { settings, _ ->
        assertTrue(settings.preferences.first().simpleMode)
        settings.markTutorialSeen()
        assertTrue(settings.preferences.first().simpleMode)
    }

    /** Earlier versions saved the old mode as off along with any other setting, so it doesn't count as a choice. */
    @Test fun someoneUpdatingStartsInSimpleAndCanLeaveIt() = withSettings { settings, store ->
        store.edit { it[booleanPreferencesKey("tutorial-seen")] = true; it[booleanPreferencesKey("simple-mode")] = false }
        assertTrue(settings.preferences.first().simpleMode)
        settings.update(settings.preferences.first().copy(simpleMode = false))
        assertFalse(settings.preferences.first().simpleMode)
    }

    @Test fun aChosenModeIsKept() = withSettings { settings, _ ->
        settings.update(settings.preferences.first().copy(simpleMode = false))
        settings.markTutorialSeen()
        assertFalse(settings.preferences.first().simpleMode)
        settings.update(settings.preferences.first().copy(simpleMode = true))
        assertTrue(settings.preferences.first().simpleMode)
    }

    @Test fun classicIsOfferedOnceAfterAWhileInBasic() = withSettings { settings, _ ->
        repeat(CLASSIC_OFFER_MINUTES - 1) { settings.addBasicMinute() }
        assertFalse(settings.classicOfferDue.first())
        settings.addBasicMinute()
        assertTrue(settings.classicOfferDue.first())
        settings.markHintSeen(Hint.TRY_CLASSIC)
        repeat(CLASSIC_OFFER_MINUTES * 2) { settings.addBasicMinute() }
        assertFalse(settings.classicOfferDue.first())
    }

    @Test fun someoneWhoHasBeenInClassicIsNotOfferedIt() = withSettings { settings, _ ->
        settings.update(settings.preferences.first().copy(simpleMode = false))
        settings.update(settings.preferences.first().copy(simpleMode = true))
        repeat(CLASSIC_OFFER_MINUTES) { settings.addBasicMinute() }
        assertFalse(settings.classicOfferDue.first())
    }
}
