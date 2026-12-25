package com.harsh.peakbud.ui.simple

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.ui.system.NativeAreas
import com.harsh.peakbud.ui.system.NativeCredits
import com.harsh.peakbud.ui.system.NativeSettings
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.data.regions.PackKind
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.data.regions.Vicinity
import com.harsh.peakbud.data.settings.HeightFilter
import com.harsh.peakbud.data.settings.ThemeMode
import com.harsh.peakbud.feature.map.downloadText
import com.harsh.peakbud.feature.panorama.ModeChoice
import com.harsh.peakbud.feature.panorama.OnlineChoice
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.PanoramaViewModel
import com.harsh.peakbud.feature.panorama.storageSize
import com.harsh.peakbud.feature.panorama.TrekDialog
import com.harsh.peakbud.feature.panorama.trekSubtitle
import com.harsh.peakbud.platform.LocalPlatformServices
import com.harsh.peakbud.platform.NativeConfirm
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.platform.*
import com.harsh.peakbud.ui.simple.theme.SimpleSize
import com.harsh.peakbud.ui.simple.theme.SimpleSpace
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import kotlinx.coroutines.launch

/**
 * Settings, reduced to what a casual hiker needs: hiking areas (download here, use, delete), appearance and units,
 * and help/privacy, with the choice of mode first. Advanced controls stay in Classic.
 */
@Composable
internal fun SimpleSettings(state: PanoramaState, model: PanoramaViewModel, onBack: () -> Unit, onAreas: () -> Unit, onTutorial: () -> Unit) {
    val strings = rememberTrailStrings()
    val prefs = state.preferences
    var delete by remember { mutableStateOf<RegionPack?>(null) }
    var credits by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val platform = LocalPlatformServices.current
    val cell = state.gpsFix?.point?.let { (it.latitude * 100).toInt() to (it.longitude * 100).toInt() }
    LaunchedEffect(cell, state.catalog.size) { model.planNearby() }
    val showCredits: () -> Unit = {
        scope.launch {
            credits = runCatching {
                // Each downloaded area's own credits; the general map credit when nothing is downloaded yet.
                state.packs.map { pack -> pack.name + "\n" + model.attribution(pack).trim() }.ifEmpty { listOf(strings(Str.map_attribution)) }.joinToString("\n\n")
            }.getOrDefault(strings(Str.credits_couldn_t_be_loaded))
        }
    }
    if (!NativeSettings(state, model, recommendationView(state, strings), onClose = onBack, onTutorial = onTutorial, onCredits = showCredits, onAreas = onAreas,
            onUse = { model.selectRegion(it); onBack() }, onDelete = { delete = it })) PageScaffold(strings(Str.settings), onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = SimpleSpace.screen).padding(bottom = SimpleSpace.section),
            verticalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
            Spacer(Modifier.height(SimpleSpace.xs))
            SettingsGroup { ModeChoice(simple = true) { model.updatePreferences(prefs.copy(simpleMode = it)) } }
            // Then what changes the view.
            SettingsGroup {
                // Which peaks the view labels, by height relative to where you stand.
                ChoiceRow(strings(Str.simple_peaks_to_show), HeightFilter.entries.map { it to filterLabel(it, prefs.useFeet, strings) }, prefs.heightFilter) {
                    model.updatePreferences(prefs.copy(heightFilter = it)) }
                RowDivider(Modifier.padding(start = SimpleSpace.lg))
                OnlineChoice(state, { if (it) model.goOnline() else model.goOffline() }) { model.updatePreferences(prefs.copy(onlineRangeKm = it)) }
            }

            // Also while online: areas are what to take where there is no signal.
            SectionTitle(strings(Str.simple_hiking_areas))
            SettingsGroup {
                if (state.importing != null) { GroupCell { ImportRow(state, model::cancelImport) }; RowDivider(Modifier.padding(start = SimpleSpace.lg)) }
                recommendationView(state, strings)?.takeUnless { it.flat }?.let {
                    GroupCell { RecommendedAreaRow(it, state, model, Modifier.padding(horizontal = SimpleSpace.lg, vertical = SimpleSpace.md)) }
                    RowDivider(Modifier.padding(start = SimpleSpace.lg))
                }
                state.packs.filter { it.kind == PackKind.AREA }.forEach { pack ->
                    val active = pack.key == state.activePack?.key
                    PackRow(pack.name, active, strings(Str.delete, pack.name), deletable = state.importing == null, onDelete = { delete = pack }) { model.selectRegion(pack); onBack() }
                    RowDivider(Modifier.padding(start = SimpleSpace.lg))
                }
                LinkRow(strings(Str.simple_browse_areas), onClick = onAreas)
            }

            SectionTitle(strings(Str.simple_display))
            SettingsGroup {
                ChoiceRow(strings(Str.appearance), ThemeMode.entries.map { it to strings(when (it) { ThemeMode.SYSTEM -> Str.theme_system; ThemeMode.LIGHT -> Str.theme_light; ThemeMode.DARK -> Str.theme_dark }) },
                    prefs.themeMode) { model.updatePreferences(prefs.copy(themeMode = it)) }
                RowDivider(Modifier.padding(start = SimpleSpace.lg))
                SwitchRow(strings(Str.feet_and_miles), null, prefs.useFeet) { model.updatePreferences(prefs.copy(useFeet = it)) }
                RowDivider(Modifier.padding(start = SimpleSpace.lg))
                SwitchRow(strings(Str.true_heights), null, prefs.trueScale) { model.updatePreferences(prefs.copy(trueScale = it)) }
            }

            SectionTitle(strings(Str.simple_help_privacy))
            SettingsGroup {
                LinkRow(strings(Str.tutorial), onClick = onTutorial)
                RowDivider(Modifier.padding(start = SimpleSpace.lg))
                LinkRow(strings(Str.privacy_policy)) { platform.openWebPage(strings(Str.privacy_policy_url)) }
                RowDivider(Modifier.padding(start = SimpleSpace.lg))
                SwitchRow(strings(Str.send_crash_reports_and_usage), strings(Str.helps_fix_problems_your_location_is_never_sent), prefs.shareDiagnostics) {
                    model.updatePreferences(prefs.copy(shareDiagnostics = it))
                }
            }

            Spacer(Modifier.height(SimpleSpace.sm))
            SettingsGroup {
                // Licences ask for credit; it lives here, never on the main view.
                LinkRow(strings(Str.map_credits), onClick = showCredits)
            }
        }
    }
    credits?.let { text ->
        if (!NativeCredits(text, record = false) { credits = null }) AlertDialog(onDismissRequest = { credits = null }, containerColor = MaterialTheme.colorScheme.surface, title = { Text(strings(Str.map_and_peak_credits)) },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { credits = null }) { Text(strings(Str.done)) } })
    }
    delete?.let { pack ->
        if (!NativeConfirm(strings(Str.delete, pack.name), strings(Str.its_maps_and_peak_names_will_be_removed_from_this_phone_you_can_download_it), strings(Str.delete_2), strings(Str.cancel),
                destructive = true, onConfirm = { model.deleteRegion(pack, withFarViews = true); delete = null }, onDismiss = { delete = null })) AlertDialog(onDismissRequest = { delete = null }, containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(strings(Str.delete, pack.name)) },
            text = { Text(strings(Str.its_maps_and_peak_names_will_be_removed_from_this_phone_you_can_download_it)) },
            confirmButton = { TextButton(onClick = { model.deleteRegion(pack, withFarViews = true); delete = null }) { Text(strings(Str.delete_2)) } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text(strings(Str.keep)) } })
    }
}

/** Browse the catalogue: search, closest first, one action per row. Areas and treks together; a trek opens its own dialog. */
@Composable
internal fun SimpleAreas(state: PanoramaState, model: PanoramaViewModel, onBack: () -> Unit, onUsed: () -> Unit) {
    val strings = rememberTrailStrings()
    var query by rememberSaveable { mutableStateOf("") }
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val here = state.gpsFix?.point
    val regions = remember(state.catalog, state.packs, query, here) {
        val listed = state.catalog.filter { r -> (r.offered || installed(state, r) != null) &&
            words.all { w -> listOfNotNull(r.name, r.country, r.description, r.trek?.area).any { it.lowercase().contains(w) } } }
        val distances = here?.let { p -> Vicinity.suggestions(p, listed, listed.size).associate { it.region.id to it.distanceM } }.orEmpty()
        if (distances.isEmpty()) listed else listed.sortedWith(compareBy({ distances[it.id] ?: Double.MAX_VALUE }, { it.trek != null }))
    }
    var trekDialog by remember { mutableStateOf<CatalogRegion?>(null) }
    if (!NativeAreas(state, regions, { installed(state, it) }, query, { query = it }, onBack, onUse = { model.selectRegion(it); onUsed() },
            onDownload = { if (it.trek != null && !state.isPaused(it)) trekDialog = it else model.downloadRegion(it) }, onCancel = model::cancelImport)) PageScaffold(strings(Str.simple_browse_areas), onBack) {
        ListSearchField(query, { query = it }, strings(Str.search_keywords), Modifier.fillMaxWidth().padding(horizontal = SimpleSpace.screen))
        if (state.importing != null) Box(Modifier.padding(SimpleSpace.screen)) { SettingsGroup { GroupCell { ImportRow(state, model::cancelImport) } } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(SimpleSpace.screen)) {
            if (regions.isEmpty()) item { Text(strings(Str.no_hiking_areas_match, query), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            itemsIndexed(regions, key = { _, it -> it.id }) { index, region ->
                val pack = installed(state, region)
                val downloading = state.downloadingRegionId == region.id
                AreaRow(index, regions.size, region.name, if (region.trek != null) trekSubtitle(region, strings) else listOf(region.country, storageSize(region.downloadBytes, strings)).joinToString(" · ")) {
                    when {
                        downloading -> CircularProgressIndicator(Modifier.size(SimpleSize.icon), strokeWidth = 2.dp)
                        pack != null -> FilledTonalButton(onClick = { model.selectRegion(pack); onUsed() }) { Text(strings(if (pack.key == state.activePack?.key) Str.in_use else Str.use)) }
                        else -> OutlinedButton(enabled = state.importing == null, onClick = { if (region.trek != null && !state.isPaused(region)) trekDialog = region else model.downloadRegion(region) }) { Text(strings(if (state.isPaused(region)) Str.resume else Str.download_action)) }
                    }
                }
            }
        }
    }
    trekDialog?.let { TrekDialog(it, state, model, onDismiss = { trekDialog = null }) }
}

private fun installed(state: PanoramaState, region: CatalogRegion) = state.packs.lastOrNull { it.id == region.id && it.version == region.version }

@Composable
private fun ImportRow(state: PanoramaState, onCancel: () -> Unit) {
    val strings = rememberTrailStrings()
    Column(Modifier.fillMaxWidth().padding(start = SimpleSpace.lg, end = SimpleSpace.xs, top = SimpleSpace.md, bottom = SimpleSpace.md), verticalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(downloadText(state, strings), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            TextButton(enabled = !state.cancelling, onClick = onCancel) { Text(strings(Str.cancel)) }
        }
        com.harsh.peakbud.ui.DownloadLine(state, Modifier.padding(end = SimpleSpace.md))
    }
}
