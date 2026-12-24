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

/**
 * "Extend view distance": what may be seen from [area] that isn't on this phone. [working] while sight lines are traced;
 * then [plan] is null when nothing is missing. [reach] is the plan's reach, formatted in the user's units.
 */
@Composable
fun ExtendViewDialog(area: RegionPack, plan: FarViewPlan?, working: Boolean, reach: String?, onDismiss: () -> Unit, onDownload: (FarViewPlan) -> Unit) {
    val strings = rememberTrailStrings()
    if (!com.harsh.peakbud.ui.system.NativeExtendView(area, plan, working, reach, onDismiss, onDownload)) AlertDialog(onDismissRequest = onDismiss, title = { Text(strings(Str.extend_view)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
            if (working) Row(horizontalArrangement = Arrangement.spacedBy(TrailSpace.md), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(TrailSpace.xl), strokeWidth = TrailSpace.xxs)
                Text(strings(Str.extend_view_working, area.name), style = MaterialTheme.typography.bodyMedium)
            }
            else if (plan == null) Text(strings(Str.extend_view_nothing_missing, area.name), style = MaterialTheme.typography.bodyMedium)
            else {
                Text(strings(Str.extend_view_intro, area.name, reach.orEmpty()), style = MaterialTheme.typography.bodyMedium)
                Text(strings(if (plan.exactSize) Str.extend_view_size else Str.extend_view_size_estimate,
                    storageSize(plan.downloadBytes, strings), storageSize(plan.installedBytes, strings)), style = MaterialTheme.typography.titleSmall)
                Text(strings(Str.extend_view_clear_days), style = MaterialTheme.typography.bodySmall)
            }
        }
    }, confirmButton = {
        if (working) TextButton(onClick = onDismiss) { Text(strings(Str.cancel)) }
        else if (plan == null) TextButton(onClick = onDismiss) { Text(strings(Str.done)) }
        else TextButton(onClick = { onDownload(plan) }) { Text(strings(Str.extend_view_action)) }
    }, dismissButton = { if (!working && plan != null) TextButton(onClick = onDismiss) { Text(strings(Str.cancel)) } })
}
