package com.harsh.peakbud.feature.panorama

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.data.regions.TrekPlanner
import com.harsh.peakbud.ui.simple.groupedHeight
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.text.rememberTrailStrings

/** "Uttarakhand · 4 stops · 72 MB": the second line of a trek in a list. */
internal fun trekSubtitle(region: CatalogRegion, strings: TrailStrings): String {
    val trek = region.trek ?: return storageSize(region.downloadBytes, strings)
    return strings(Str.trek_subtitle, trek.area, trek.stops.size, storageSize(region.downloadBytes, strings))
}

/**
 * Before downloading a trek: its route stop by stop, what the download covers, and the distant mountains in view from
 * the route as an option (on by default), with their size once worked out. Shared by Classic and Simple.
 */
@Composable
internal fun TrekDialog(region: CatalogRegion, state: PanoramaState, model: PanoramaViewModel, onDismiss: () -> Unit, onDownload: () -> Unit = {}) {
    val strings = rememberTrailStrings()
    val trek = region.trek ?: return
    val feet = state.preferences.useFeet
    var withFar by remember(region.id) { mutableStateOf(true) }
    // null while working out; Result wraps "nothing distant to add" (null) apart from "not worked out yet".
    var estimate by remember(region.id) { mutableStateOf<Result<TrekPlanner.FarEstimate?>?>(null) }
    LaunchedEffect(region.id) { estimate = runCatching { model.trekFarEstimate(region) } }
    val far = estimate?.getOrNull()
    val total = region.downloadBytes + if (withFar) far?.downloadBytes ?: 0 else 0
    val download = { model.downloadTrek(region, withFar && far != null); onDownload(); onDismiss() }
    if (!com.harsh.peakbud.ui.system.NativeTrek(region, state, working = estimate == null, far = far?.let { strings(Str.trek_far_detail, wholeDistance(it.reachM, state, strings), storageSize(it.downloadBytes, strings)) },
            withFar, { withFar = it }, strings(Str.trek_download, storageSize(total, strings)), download, onDismiss)) AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(region.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings(Str.trek_dialog_body, trek.area), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    trek.stops.forEach { stop ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stop.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (stop == trek.highest) FontWeight.SemiBold else null)
                            Text(groupedHeight(stop.elevationM, feet, strings), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                when {
                    estimate == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(strings(Str.trek_far_working), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    far != null -> Row(Modifier.fillMaxWidth().toggleable(withFar, role = Role.Checkbox) { withFar = it }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(withFar, null, Modifier.padding(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(strings(Str.trek_far_title), style = MaterialTheme.typography.bodyLarge)
                            Text(strings(Str.trek_far_detail, wholeDistance(far.reachM, state, strings), storageSize(far.downloadBytes, strings)),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = state.importing == null && estimate != null, onClick = {
                model.downloadTrek(region, withFar && far != null); onDownload(); onDismiss()
            }) { Text(strings(Str.trek_download, storageSize(total, strings))) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(strings(Str.cancel)) } })
}
