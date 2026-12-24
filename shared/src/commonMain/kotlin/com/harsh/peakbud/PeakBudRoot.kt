package com.harsh.peakbud

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harsh.peakbud.data.settings.Preferences
import com.harsh.peakbud.device.DeviceReadings
import com.harsh.peakbud.feature.panorama.PeakBudApp
import com.harsh.peakbud.platform.AppGraph
import com.harsh.peakbud.ui.theme.PeakBudTheme
import com.harsh.peakbud.ui.simple.SimpleApp
import com.harsh.peakbud.ui.simple.theme.SimpleTheme
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** A single appearance owner keeps every screen and sheet in sync with the saved preference. */
@Composable
fun PeakBudRoot(readings: DeviceReadings? = null) {
    val settings = AppGraph.settings
    val appearance = remember(settings) {
        settings.preferences.map<Preferences, Preferences?> { it }.catch { emit(Preferences(simpleMode = true)) }
    }
    val preferences by appearance.collectAsStateWithLifecycle(initialValue = null)
    val saved = preferences ?: return
    // Simple mode is a whole second interface with its own theme (docs/redesign.md); Advanced is the Classic UI.
    if (saved.simpleMode) SimpleTheme(themeMode = saved.themeMode) { SimpleApp(readings = readings) }
    else PeakBudTheme(themeMode = saved.themeMode) { PeakBudApp(readings = readings) }
}
