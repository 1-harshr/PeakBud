package com.harsh.peakbud.feature.panorama

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.harsh.peakbud.core.model.MountainScene
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.projection.fromHeight
import com.harsh.peakbud.data.settings.LOWEST_PEAKS_M
import com.harsh.peakbud.data.settings.Preferences
import com.harsh.peakbud.ui.platform.StopSlider
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.TrailSpace
import kotlin.math.roundToInt

/** The peaks of [scene] that Classic's "Hide peaks below" leaves. Basic has its own height filter. */
internal fun PanoramaState.peaksOf(scene: MountainScene?): List<PeakView> =
    scene?.peaks.orEmpty().let { if (preferences.simpleMode) it else it.fromHeight(preferences.lowestPeakM, focusedPeakId) }

/** "Off", "5,000 m", or in feet to the nearest hundred. */
internal fun lowestPeakText(metres: Int, prefs: Preferences, strings: TrailStrings): String = when {
    metres == 0 -> strings(Str.lowest_peak_off)
    prefs.useFeet -> strings(Str.height_feet, (metres * 3.28084 / 100).roundToInt() * 100)
    else -> strings(Str.height_metres, metres)
}

/** The setting's row on Material's page, applied when let go. */
@Composable
internal fun LowestPeakSlider(prefs: Preferences, onChange: (Int) -> Unit) {
    val strings = rememberTrailStrings()
    val saved = LOWEST_PEAKS_M.indexOf(prefs.lowestPeakM).coerceAtLeast(0)
    var index by remember(saved) { mutableIntStateOf(saved) }
    val value = lowestPeakText(LOWEST_PEAKS_M[index], prefs, strings)
    Column(Modifier.fillMaxWidth().padding(horizontal = TrailSpace.lg).padding(top = TrailSpace.md, bottom = TrailSpace.xs)) {
        Row {
            Text(strings(Str.lowest_peak), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StopSlider(index, LOWEST_PEAKS_M.size, { index = it }, onFinished = { onChange(LOWEST_PEAKS_M[index]) },
            Modifier.semantics { contentDescription = strings(Str.lowest_peak); stateDescription = value })
    }
}
