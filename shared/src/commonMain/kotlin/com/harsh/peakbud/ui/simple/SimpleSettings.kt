package com.harsh.peakbud.ui.simple

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.data.regions.PackKind
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.data.regions.Vicinity
import com.harsh.peakbud.data.settings.ThemeMode
import com.harsh.peakbud.feature.map.downloadText
import com.harsh.peakbud.feature.panorama.OnlineChoice
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.PanoramaViewModel
import com.harsh.peakbud.feature.panorama.roundedDistance
import com.harsh.peakbud.feature.panorama.storageSize
import com.harsh.peakbud.feature.panorama.TrekDialog
import com.harsh.peakbud.feature.panorama.trekSubtitle
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.simple.theme.SimpleSize
import com.harsh.peakbud.ui.simple.theme.SimpleSpace
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import org.jetbrains.compose.resources.painterResource
import kotlinx.coroutines.launch

/**
 * Settings, reduced to what a casual hiker needs: hiking areas (download here, use, delete), appearance and units,
 * the way to Classic, and help/privacy. No credits, data-source notes or advanced controls (those stay in Classic).
 */
@Composable
internal fun SimpleSettings(state: PanoramaState, model: PanoramaViewModel, onBack: () -> Unit, onAreas: () -> Unit, onTreks: () -> Unit, onTutorial: () -> Unit) {
    val strings = rememberTrailStrings()
    val prefs = state.preferences
    var delete by remember { mutableStateOf<RegionPack?>(null) }
    var credits by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val cell = state.gpsFix?.point?.let { (it.latitude * 100).toInt() to (it.longitude * 100).toInt() }
    LaunchedEffect(cell, state.catalog.size) { model.planNearby() }
    PageScaffold(strings(Str.settings), onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = SimpleSpace.screen).padding(bottom = SimpleSpace.section),
            verticalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
            Spacer(Modifier.height(SimpleSpace.xs))
            val online = prefs.onlineMode && !prefs.demoMode
            Group { OnlineChoice(online, { if (it) model.goOnline() else model.goOffline() }, Modifier.padding(SimpleSpace.lg)) }
            // Areas are for offline use; online mode has nothing to download.
            if (!online) SectionTitle(strings(Str.simple_hiking_areas))
            if (!online) Group {
                if (state.importing != null) { ImportRow(state, model::cancelImport); Divider() }
                // What to download from here first (AreaRecommendation): the area you're in, the area around you, or the nearest.
                recommendationView(state, strings)?.let {
                    RecommendationContent(it, state, model, onAreas, Modifier.padding(start = SimpleSpace.lg, end = SimpleSpace.lg, top = SimpleSpace.md))
                    Divider()
                }
                state.packs.filter { it.kind == PackKind.AREA }.forEach { pack ->
                    val active = pack.key == state.activePack?.key
                    Row(Modifier.fillMaxWidth().clickable { model.selectRegion(pack); onBack() }.padding(start = SimpleSpace.lg, end = SimpleSpace.xs, top = SimpleSpace.sm, bottom = SimpleSpace.sm),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(pack.name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (active) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(strings(if (active) Str.in_use else Str.simple_tap_to_use), style = MaterialTheme.typography.bodyMedium,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(enabled = state.importing == null, onClick = { delete = pack }) {
                            Icon(painterResource(Res.drawable.ic_delete), contentDescription = strings(Str.delete, pack.name), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Divider()
                }
                LinkRow(strings(Str.trek_plan), strings(Str.trek_plan_detail), onClick = onTreks)
                Divider()
                LinkRow(strings(Str.simple_browse_areas), onClick = onAreas)
            }

            SectionTitle(strings(Str.simple_display))
            Group {
                Column(Modifier.padding(SimpleSpace.lg), verticalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
                    Text(strings(Str.appearance), style = MaterialTheme.typography.bodyLarge)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(selected = prefs.themeMode == mode, onClick = { model.updatePreferences(prefs.copy(themeMode = mode)) },
                                shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size), icon = {}) {
                                Text(strings(when (mode) { ThemeMode.SYSTEM -> Str.theme_system; ThemeMode.LIGHT -> Str.theme_light; ThemeMode.DARK -> Str.theme_dark }), maxLines = 1)
                            }
                        }
                    }
                }
                Divider()
                // Which peaks the view labels, by height relative to where you stand.
                Column(Modifier.padding(SimpleSpace.lg), verticalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
                    Text(strings(Str.simple_peaks_to_show), style = MaterialTheme.typography.bodyLarge)
                    val filters = com.harsh.peakbud.data.settings.HeightFilter.entries
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        filters.forEachIndexed { index, value ->
                            SegmentedButton(selected = prefs.heightFilter == value, onClick = { model.updatePreferences(prefs.copy(heightFilter = value)) },
                                shape = SegmentedButtonDefaults.itemShape(index, filters.size), icon = {}) {
                                Text(filterLabel(value, prefs.useFeet, strings), style = MaterialTheme.typography.labelMedium, maxLines = 2,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    }
                }
                Divider()
                SwitchRow(strings(Str.feet_and_miles), null, prefs.useFeet) { model.updatePreferences(prefs.copy(useFeet = it)) }
                SwitchRow(strings(Str.true_heights), strings(Str.true_heights_detail), prefs.trueScale) { model.updatePreferences(prefs.copy(trueScale = it)) }
            }

            Group {
                LinkRow(strings(Str.simple_switch_to_classic), strings(Str.simple_switch_to_classic_detail)) { model.updatePreferences(prefs.copy(simpleMode = false)) }
            }

            SectionTitle(strings(Str.simple_help_privacy))
            Group {
                LinkRow(strings(Str.tutorial), onClick = onTutorial)
                Divider()
                SwitchRow(strings(Str.send_crash_reports_and_usage), strings(Str.helps_fix_problems_your_location_is_never_sent), prefs.shareDiagnostics) {
                    model.updatePreferences(prefs.copy(shareDiagnostics = it))
                }
            }

            // Licences ask for credit; it lives here, never on the main view.
            SectionTitle(strings(Str.about))
            Group {
                LinkRow(strings(Str.map_credits)) {
                    scope.launch {
                        credits = runCatching {
                            // Each downloaded area's own credits; the general map credit when nothing is downloaded yet.
                            state.packs.map { pack -> pack.name + "\n" + model.attribution(pack).trim() }.ifEmpty { listOf(strings(Str.map_attribution)) }.joinToString("\n\n")
                        }.getOrDefault(strings(Str.credits_couldn_t_be_loaded))
                    }
                }
            }
        }
    }
    credits?.let { text ->
        AlertDialog(onDismissRequest = { credits = null }, containerColor = MaterialTheme.colorScheme.surface, title = { Text(strings(Str.map_and_peak_credits)) },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { credits = null }) { Text(strings(Str.done)) } })
    }
    delete?.let { pack ->
        AlertDialog(onDismissRequest = { delete = null }, containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(strings(Str.delete, pack.name)) },
            text = { Text(strings(Str.its_maps_and_peak_names_will_be_removed_from_this_phone_you_can_download_it)) },
            confirmButton = { TextButton(onClick = { model.deleteRegion(pack, withFarViews = true); delete = null }) { Text(strings(Str.delete_2)) } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text(strings(Str.keep)) } })
    }
}

/** Browse the catalogue: search, closest first, one action per row. With [treks], only treks ("Plan a trek"); otherwise only areas. */
@Composable
internal fun SimpleAreas(state: PanoramaState, model: PanoramaViewModel, onBack: () -> Unit, onUsed: () -> Unit, treks: Boolean = false) {
    val strings = rememberTrailStrings()
    var query by rememberSaveable { mutableStateOf("") }
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val here = state.gpsFix?.point
    val regions = remember(state.catalog, state.packs, query, here) {
        val listed = state.catalog.filter { r -> (r.trek != null) == treks && (r.offered || installed(state, r) != null) &&
            words.all { w -> listOfNotNull(r.name, r.country, r.description, r.trek?.area).any { it.lowercase().contains(w) } } }
        val distances = here?.let { p -> Vicinity.suggestions(p, listed, listed.size).associate { it.region.id to it.distanceM } }.orEmpty()
        if (distances.isEmpty()) listed else listed.sortedBy { distances[it.id] ?: Double.MAX_VALUE }
    }
    var trekDialog by remember { mutableStateOf<CatalogRegion?>(null) }
    trekDialog?.let { TrekDialog(it, state, model, onDismiss = { trekDialog = null }) }
    PageScaffold(strings(if (treks) Str.trek_plan else Str.simple_browse_areas), onBack) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = SimpleSpace.screen), singleLine = true, shape = CircleShape,
            placeholder = { Text(strings(Str.search_keywords)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_search), null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(painterResource(Res.drawable.ic_close), contentDescription = strings(Str.clear_search)) } },
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
        if (state.importing != null) Box(Modifier.padding(SimpleSpace.screen)) { Group { ImportRow(state, model::cancelImport) } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(SimpleSpace.screen)) {
            if (regions.isEmpty()) item { Text(strings(if (treks) Str.no_treks_match else Str.no_hiking_areas_match, query), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(regions, key = { it.id }) { region ->
                val pack = installed(state, region)
                val downloading = state.downloadingRegionId == region.id
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = SimpleSpace.sm), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(region.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (region.trek != null) trekSubtitle(region, strings) else listOf(region.country, storageSize(region.downloadBytes, strings)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(SimpleSpace.md))
                    when {
                        downloading -> CircularProgressIndicator(Modifier.size(SimpleSize.icon), strokeWidth = 2.dp)
                        pack != null -> FilledTonalButton(onClick = { model.selectRegion(pack); onUsed() }) { Text(strings(if (pack.key == state.activePack?.key) Str.in_use else Str.use)) }
                        else -> OutlinedButton(enabled = state.importing == null, onClick = { if (region.trek != null && !state.isPaused(region)) trekDialog = region else model.downloadRegion(region) }) { Text(strings(if (state.isPaused(region)) Str.resume else Str.download_action)) }
                    }
                }
            }
        }
    }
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

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = SimpleSpace.xs, top = SimpleSpace.lg, bottom = SimpleSpace.xs), style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) { Column(content = content) }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = SimpleSpace.lg), thickness = SimpleSize.divider, color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun LinkRow(title: String, detail: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = SimpleSpace.lg, vertical = SimpleSpace.md),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Icon(painterResource(Res.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.heightIn(min = 56.dp).padding(horizontal = SimpleSpace.lg, vertical = SimpleSpace.md),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.width(SimpleSpace.md))
        Switch(checked, onChange)
    }
}
