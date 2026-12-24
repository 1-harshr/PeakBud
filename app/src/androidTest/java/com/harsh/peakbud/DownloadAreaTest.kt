package com.harsh.peakbud

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Peak
import com.harsh.peakbud.data.regions.DownloadArea
import com.harsh.peakbud.device.AreaPlace
import com.harsh.peakbud.feature.panorama.AreaPicker
import com.harsh.peakbud.feature.panorama.SpotSearch
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.theme.PeakBudTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DownloadAreaTest {
    @get:Rule val compose = createComposeRule()

    private fun downloadButton() = compose.onNode(hasClickAction() and hasText(Str.picker_download_size.value.substringBefore(" ·"), substring = true))

    @Test fun searchSelectAndDownloadDoesNotNeedABundledArea() {
        var requested: DownloadArea? = null
        compose.setContent {
            PeakBudTheme {
                AreaPicker(null, onDismiss = {}, onDownload = { requested = it }) { query ->
                    assertEquals("Outback", query)
                    listOf(AreaPlace("Outback camp", "Australia", GeoPoint(-20.5, 140.5)))
                }
            }
        }
        compose.onNodeWithText(Str.picker_pick_prompt.value).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("Outback")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Outback camp").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Outback camp").performClick()
        downloadButton().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(GeoPoint(-20.5, 140.5), requested!!.point) }
    }

    @Test fun aMountainCanBeDownloadedWhenPlaceSearchFails() {
        var requested: DownloadArea? = null
        val summit = GeoPoint(30.3739, 79.9708)
        compose.setContent {
            PeakBudTheme {
                AreaPicker(null, onDismiss = {}, onDownload = { requested = it }, peaks = { query ->
                    if (query == "nanda") listOf(SpotSearch.PeakHit(Peak("wikidata-Q213262", "Nanda Devi", summit, 7816.0, "test"), 1, null, 100_000.0)) else emptyList()
                }) { error("no connection") }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("nanda")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Nanda Devi").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Nanda Devi").performClick()
        downloadButton().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(summit, requested!!.point) }
    }

    @Test fun unsupportedSearchResultCannotStartADownload() {
        compose.setContent {
            PeakBudTheme {
                AreaPicker(null, onDismiss = {}, onDownload = { fail("Unsupported area must not download") }) {
                    listOf(AreaPlace("Polar camp", "", GeoPoint(75.0, 10.0)))
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("Polar camp")
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Polar camp") and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Polar camp") and !hasSetTextAction()).performClick()
        compose.onNodeWithText(Str.picker_not_covered.value).assertIsNotEnabled()
    }

    @Test fun typedCoordinatesWithHemispheresDownloadThere() {
        var requested: DownloadArea? = null
        compose.setContent { PeakBudTheme { AreaPicker(null, onDismiss = {}, onDownload = { requested = it }) { emptyList() } } }
        compose.onNodeWithText(Str.picker_mode_coordinates.value).performClick()
        // Pasting both numbers into one box fills both; a minus sign becomes South / West.
        compose.onNodeWithText(Str.picker_latitude.value).performTextInput("-20.5, 140.5")
        compose.onNodeWithText(Str.picker_south.value).assertIsDisplayed()
        downloadButton().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(GeoPoint(-20.5, 140.5), requested!!.point) }
    }
}
