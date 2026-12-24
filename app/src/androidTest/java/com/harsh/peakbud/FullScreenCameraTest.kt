package com.harsh.peakbud

import com.harsh.peakbud.ui.text.*
import com.harsh.peakbud.platform.AppGraph

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.device.*
import com.harsh.peakbud.feature.panorama.LocationDetails
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.ui.theme.PeakBudTheme
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

class FullScreenCameraTest {
    @get:Rule(order = 0) val region = TestRegionRule()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()
    private fun text(id: StringRes) = id.value

    @Before fun stableReadings() {
        val readings = object : DeviceReadings {
            override fun poses(displayRotation: Int) = emptyFlow<DevicePose>()
            override fun fixes() = emptyFlow<LocationStatus>()
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            compose.activity.setContent { PeakBudRoot(readings) }
        }
    }

    @Test fun fullScreenExitsWithButtonAndBack() {
        compose.onNodeWithContentDescription(text(Str.camera)).performClick()
        compose.onNodeWithContentDescription(text(Str.camera_take_photo_mode)).performClick()
        compose.onNodeWithContentDescription(text(Str.exit_full_screen)).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(Str.home)).assertDoesNotExist()
        compose.onNodeWithContentDescription(text(Str.exit_full_screen)).performClick()
        compose.onNodeWithContentDescription(text(Str.camera_take_photo_mode)).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(Str.home)).assertIsDisplayed()
        compose.onNodeWithContentDescription(text(Str.camera_take_photo_mode)).performClick()
        Espresso.pressBack()
        compose.onNodeWithContentDescription(text(Str.camera_take_photo_mode)).assertIsDisplayed()
    }

    /** The camera's coordinates moved from an overlay into Location details (the compass sheet and Home's header). */
    @Test fun locationDetailsUseDeviceFixAndMarkLastKnownPosition() {
        val state = PanoramaState(followingGps = true, gpsFresh = false,
            gpsFix = PositionFix(GeoPoint(30.53, 79.57), 5f, 60, seaLevelAltitudeM = 3000.0))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            compose.activity.setContent { PeakBudTheme { LocationDetails(state, cameraMode = true) } }
        }
        compose.onNodeWithText("Your location · 30.53000, 79.57000").assertIsDisplayed()
        compose.onNodeWithText(text(Str.camera_last_known_location), substring = true).assertIsDisplayed()
    }
}
