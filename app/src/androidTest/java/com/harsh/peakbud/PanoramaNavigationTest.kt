package com.harsh.peakbud

import com.harsh.peakbud.ui.text.*
import com.harsh.peakbud.platform.AppGraph

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.espresso.Espresso
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Before
import androidx.activity.compose.setContent
import com.harsh.peakbud.device.*
import com.harsh.peakbud.feature.panorama.PeakBudApp
import com.harsh.peakbud.ui.theme.PeakBudTheme
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.emptyFlow
import org.junit.rules.ExternalResource
import org.junit.Rule
import org.junit.Test

/** Run on a clean emulator; this deliberately does not require network or sensors. */
class PanoramaNavigationTest {
    @get:Rule(order = 0) val region = TestRegionRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @Before fun stableSensorReadings() {
        val readings = object : DeviceReadings {
            override fun poses(displayRotation: Int) = flowOf(DevicePose(90.0, 0.0, true, source = "Test magnetometer"))
            override fun fixes() = emptyFlow<LocationStatus>()
        }
        // TestRegionRule marked the tutorial seen; skip it anyway if it already opened.
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            compose.activity.setContent { PeakBudTheme { PeakBudApp(readings = readings) } }
        }
        compose.waitForIdle()
        val skip = Str.tutorial_skip.value
        if (compose.onAllNodes(androidx.compose.ui.test.hasText(skip)).fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithText(skip).performClick()
    }
    private fun tab(id: StringRes) { compose.tab(id.value).performClick() }

    /** Search is in Home's header. */
    private fun chooseSpot() { compose.onNodeWithContentDescription(Str.online_search_label.value).performClick() }

    @Test fun homeIsDefaultAndCameraRemainsAvailable() {
        compose.tab(Str.home.value).assertIsDisplayed()
        // Already following your location: the way back to it shows only after choosing another spot.
        compose.onNodeWithContentDescription(Str.use_my_location_chip.value).assertDoesNotExist()
        // Offered once there is a view to fill the screen with.
        compose.waitUntil(15_000) { compose.onAllNodes(hasContentDescription(Str.enter_full_screen.value)).fetchSemanticsNodes().isNotEmpty() }
        tab(Str.camera)
        compose.onNodeWithContentDescription(Str.camera_take_photo_mode.value).assertIsDisplayed()
        tab(Str.home)
        compose.onNodeWithContentDescription(Str.enter_full_screen.value).assertIsDisplayed()
    }

    @Test fun regionsOfferAnAreaDownloadBeyondTheCuratedList() {
        tab(Str.regions)
        compose.onNodeWithContentDescription(Str.coverage_map.value).assertIsDisplayed()
        compose.onNodeWithContentDescription(Str.download_an_area.value).performClick()
        compose.onNodeWithText(Str.picker_area_search.value).assertIsDisplayed()
        compose.onNodeWithText(Str.picker_pick_prompt.value).assertIsNotEnabled()
        compose.onNodeWithContentDescription(Str.back.value).performClick()
        compose.onNodeWithContentDescription(Str.download_an_area.value).assertIsDisplayed()
    }

    @Test fun manualViewpointAndCuratedRegionEntryPointsRemainAvailable() {
        chooseSpot()
        compose.onNodeWithText("Choose a spot").assertIsDisplayed()
        compose.onNodeWithContentDescription(Str.back.value).performClick()
        tab(Str.regions)
        compose.onNodeWithText(Str.search_keywords.value).assertIsDisplayed()
        // Search the current small-area catalogue; broad legacy packs are shown only when installed.
        for (name in listOf("Mussoorie · Lal Tibba", "Parasnath · Shikharji", "Poon Hill · Annapurna")) {
            compose.onNode(hasSetTextAction()).performTextReplacement(name)
            Espresso.closeSoftKeyboard()
            compose.onNode(hasText(name) and !hasSetTextAction()).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("Import region ZIP").assertDoesNotExist()
        compose.onNodeWithText("Download from URL").assertDoesNotExist()
        Espresso.pressBack()
        compose.onNodeWithContentDescription(Str.enter_full_screen.value).assertIsDisplayed()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Appearance").assertIsDisplayed()
    }
}
