package com.harsh.peakbud.feature.panorama

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.regions.DownloadArea
import com.harsh.peakbud.data.regions.FarViewPlan
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.device.AreaPlace
import com.harsh.peakbud.platform.LocalPlatformServices
import com.harsh.peakbud.platform.formatUs
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.TrailSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun DownloadAreaDialog(onDismiss: () -> Unit, onDownload: (DownloadArea) -> Unit, currentPoint: GeoPoint?,
                                search: (suspend (String) -> List<AreaPlace>)? = null) {
    val platform = LocalPlatformServices.current
    val focus = LocalFocusManager.current
    val strings = rememberTrailStrings()
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(emptyList<AreaPlace>()) }
    var selected by remember { mutableStateOf<DownloadArea?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    fun choose(place: AreaPlace) {
        selected = runCatching { DownloadArea.plan(place.point, place.name) }.getOrNull()
        message = if (selected == null) strings(Str.area_outside_support) else null
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(strings(Str.download_an_area)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
            Text(strings(Str.area_search_intro), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(query, { query = it; selected = null; results = emptyList(); message = null }, singleLine = true,
                enabled = !loading, label = { Text(strings(Str.area_place_query)) }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                Button(enabled = query.isNotBlank() && !loading, onClick = {
                    focus.clearFocus()
                    scope.launch {
                        loading = true; message = null; selected = null
                        try {
                            results = search?.invoke(query.trim()) ?: platform.searchPlaces(query.trim())
                            if (results.isEmpty()) message = strings(Str.area_search_empty)
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { message = strings(Str.area_search_failed) }
                        finally { loading = false }
                    }
                }) { Text(strings(Str.area_search_action)) }
                if (currentPoint != null) TextButton(enabled = !loading, onClick = {
                    focus.clearFocus()
                    results = emptyList(); choose(AreaPlace(strings(Str.area_at_my_location), "", currentPoint))
                }) { Text(strings(Str.area_use_location)) }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            results.forEach { place ->
                OutlinedButton(onClick = { choose(place) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(place.name)
                        if (place.detail.isNotBlank()) Text(place.detail, style = MaterialTheme.typography.bodySmall)
                        Text(formatUs("%.4f, %.4f", place.point.latitude, place.point.longitude), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            selected?.let { area ->
                HorizontalDivider()
                Text(area.name, style = MaterialTheme.typography.titleSmall)
                Text(strings(Str.area_preview, area.tiles.size, (area.installedBytes + 1_048_575) / 1_048_576), style = MaterialTheme.typography.bodyMedium)
                Text(strings(Str.area_sources_notice), style = MaterialTheme.typography.bodySmall)
            }
        }
    }, confirmButton = {
        TextButton(enabled = selected != null && !loading, onClick = { selected?.let(onDownload) }) { Text(strings(Str.area_download_use)) }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text(strings(Str.cancel)) } })
}

/** Confirms an "Extend view distance" download for [area], with its size, or says nothing is missing ([plan] null). */
/**
 * "Extend view distance": what may be seen from [area] that isn't on this phone. [working] while sight lines are traced;
 * then [plan] is null when nothing is missing. [reach] is the plan's reach, formatted in the user's units.
 */
@Composable
fun ExtendViewDialog(area: RegionPack, plan: FarViewPlan?, working: Boolean, reach: String?, onDismiss: () -> Unit, onDownload: (FarViewPlan) -> Unit) {
    val strings = rememberTrailStrings()
    AlertDialog(onDismissRequest = onDismiss, title = { Text(strings(Str.extend_view)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
            if (working) Row(horizontalArrangement = Arrangement.spacedBy(TrailSpace.md), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(TrailSpace.xl), strokeWidth = TrailSpace.xxs)
                Text(strings(Str.extend_view_working, area.name), style = MaterialTheme.typography.bodyMedium)
            }
            else if (plan == null) Text(strings(Str.extend_view_nothing_missing, area.name), style = MaterialTheme.typography.bodyMedium)
            else {
                Text(strings(Str.extend_view_intro, area.name, reach.orEmpty()), style = MaterialTheme.typography.bodyMedium)
                Text(strings(if (plan.exactSize) Str.extend_view_size else Str.extend_view_size_estimate, plan.tiles.size,
                    storageSize(plan.downloadBytes, strings), storageSize(plan.installedBytes, strings)), style = MaterialTheme.typography.titleSmall)
                Text(strings(Str.extend_view_clear_days), style = MaterialTheme.typography.bodySmall)
                Text(strings(Str.area_sources_notice), style = MaterialTheme.typography.bodySmall)
            }
        }
    }, confirmButton = {
        if (working) TextButton(onClick = onDismiss) { Text(strings(Str.cancel)) }
        else if (plan == null) TextButton(onClick = onDismiss) { Text(strings(Str.done)) }
        else TextButton(onClick = { onDownload(plan) }) { Text(strings(Str.extend_view_action)) }
    }, dismissButton = { if (!working && plan != null) TextButton(onClick = onDismiss) { Text(strings(Str.cancel)) } })
}
