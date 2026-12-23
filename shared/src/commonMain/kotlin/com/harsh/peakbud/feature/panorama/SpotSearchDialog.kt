package com.harsh.peakbud.feature.panorama

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.data.peaks.SAME_SUMMIT_M
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.data.regions.DownloadArea
import com.harsh.peakbud.data.regions.Vicinity
import com.harsh.peakbud.device.AreaPlace
import com.harsh.peakbud.resources.Res
import com.harsh.peakbud.resources.*
import org.jetbrains.compose.resources.DrawableResource
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.TrailSpace
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource

/** Something picked in "Choose spot" that this phone can't show yet: a spot outside every downloaded area, or a catalogue area. */
private data class NotHere(val name: String, val point: GeoPoint? = null, val region: CatalogRegion? = null)

/**
 * "Choose spot": search peaks and areas on the phone as you type, places online after a pause, or enter coordinates.
 * Picking a peak stands on its summit; a place or coordinates stand there; an area opens it. Anything outside the
 * downloaded areas says so and offers the download that covers it.
 */
@Composable
internal fun SpotSearchDialog(state: PanoramaState, model: PanoramaViewModel, onDismiss: () -> Unit, onShowPeak: (PeakView) -> Unit) {
    val strings = rememberTrailStrings()
    var query by rememberSaveable { mutableStateOf("") }
    var matches by remember { mutableStateOf(PanoramaViewModel.SpotMatches()) }
    var places by remember { mutableStateOf(emptyList<AreaPlace>()) }
    /** The query the shown results are for, and the one places were looked up for (null while waiting). */
    var searched by remember { mutableStateOf("") }
    var placesFor by remember { mutableStateOf<String?>(null) }
    var placesLoading by remember { mutableStateOf(false) }
    var notHere by remember { mutableStateOf<NotHere?>(null) }

    LaunchedEffect(query) {
        val q = query.trim()
        placesLoading = false
        if (q.isEmpty()) { matches = PanoramaViewModel.SpotMatches(); places = emptyList(); searched = ""; placesFor = null; return@LaunchedEffect }
        // Peaks and areas are on the phone: updated on every keystroke (a newer keystroke cancels this one).
        val found = model.searchSpots(q)
        matches = found; searched = q
        if (placesFor != q) places = emptyList()
        if (found.coordinates != null || q.length < SpotSearch.PLACE_MIN_LENGTH) { placesFor = q; return@LaunchedEffect }
        // Places are online: only once the user pauses typing.
        delay(SpotSearch.PLACE_DEBOUNCE_MS)
        placesLoading = true
        places = SpotSearch.places(model.searchPlaces(q), found.peaks)
        placesFor = q
        placesLoading = false
    }

    fun stand(point: GeoPoint, ground: Double?, name: String, summit: Boolean = false) {
        if (model.standAt(point, ground, summit)) onDismiss() else notHere = NotHere(name, point)
    }
    val q = query.trim()
    // The last local matches stay up until the next keystroke's arrive, so the dropdown doesn't blink while typing.
    val suggestions = if (q.isEmpty()) emptyList()
        else SpotSearch.suggestions(matches.coordinates, matches.peaks, matches.areas, if (placesFor == q) places else emptyList())
    fun pick(suggestion: SpotSearch.Suggestion) {
        when (suggestion) {
            is SpotSearch.Suggestion.Spot -> {
                Telemetry.event("spot_search", "kind" to "coordinates")
                val c = suggestion.coordinates
                stand(c.point, c.groundM, coordinate(c.point.latitude) + ", " + coordinate(c.point.longitude))
            }
            is SpotSearch.Suggestion.Summit -> {
                Telemetry.event("spot_search", "kind" to "peak")
                stand(suggestion.hit.peak.point, null, suggestion.hit.peak.name, summit = true)
            }
            is SpotSearch.Suggestion.Area -> {
                Telemetry.event("spot_search", "kind" to "area")
                val pack = suggestion.hit.pack
                val region = suggestion.hit.region
                if (pack != null) { model.selectRegion(pack); onDismiss() }
                else if (region != null) notHere = NotHere(region.name, region = region)
            }
            is SpotSearch.Suggestion.Place -> {
                Telemetry.event("spot_search", "kind" to "place")
                stand(suggestion.place.point, null, suggestion.place.name)
            }
        }
    }

    val pending = notHere
    // A short screen (landscape) with the keyboard up has room for little more than the field: the title gives way
    // so the suggestions show.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val shortScreen = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() } < 500.dp
    val keyboardUp = WindowInsets.ime.getBottom(density) > 0
    val showTitle = pending != null || !(shortScreen && keyboardUp)
    AlertDialog(onDismissRequest = onDismiss, title = if (!showTitle) null else { { Text(pending?.name ?: strings(Str.choose_a_spot), maxLines = 2, overflow = TextOverflow.Ellipsis) } }, text = {
        if (pending != null) NotHerePane(state, pending)
        // The field stays put; only what is under it scrolls, so a long list (or a short landscape screen with the
        // keyboard up) never pushes the field out of view.
        else Column {
                OutlinedTextField(query, { query = it.take(100) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings(Str.spot_search_label)) },
                    leadingIcon = { Icon(painterResource(Res.drawable.ic_search), null) },
                    // The keyboard's action key takes the top suggestion.
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    // Only once the shown suggestions are for what is typed, so Go never picks a row for an earlier keystroke.
                    keyboardActions = KeyboardActions(onGo = { if (searched == query.trim()) suggestions.firstOrNull()?.let(::pick) }))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                // Suggestions drop down right under the field, best first, and act as soon as they are tapped.
                if (suggestions.isNotEmpty()) Surface(Modifier.fillMaxWidth().padding(top = TrailSpace.xxs), shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = TrailSpace.xxs) {
                    Column(Modifier.padding(vertical = TrailSpace.xxs)) {
                        suggestions.forEach { suggestion -> SuggestionRow(suggestion, state, onShowPeak, onDismiss) { pick(suggestion) } }
                    }
                }
                if (q.isEmpty()) Text(strings(Str.spot_search_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (placesLoading) Text(strings(Str.spot_searching_places), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else if (q.isNotEmpty() && searched == q && placesFor == q && suggestions.isEmpty())
                    Text(strings(Str.spot_nothing_found), style = MaterialTheme.typography.bodyMedium)
                Text(strings(Str.spot_place_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }, confirmButton = {
        if (pending != null) NotHereAction(state, pending, model, onDismiss)
    }, dismissButton = {
        if (pending != null) TextButton(onClick = { notHere = null }) { Text(strings(Str.back)) }
        else TextButton(onClick = onDismiss) { Text(strings(Str.cancel)) }
    })
}

/** One dropdown row: a small icon for its kind, the name, and a line of detail (height and area, region, or size). */
@Composable
private fun SuggestionRow(suggestion: SpotSearch.Suggestion, state: PanoramaState, onShowPeak: (PeakView) -> Unit, onDismiss: () -> Unit, onClick: () -> Unit) {
    val strings = rememberTrailStrings()
    when (suggestion) {
        is SpotSearch.Suggestion.Spot -> {
            val c = suggestion.coordinates
            ResultRow(Res.drawable.ic_explore, strings(Str.spot_kind_coordinates), coordinate(c.point.latitude) + ", " + coordinate(c.point.longitude),
                c.groundM?.let { strings(Str.spot_coordinates_ground, height(it, state, strings)) } ?: strings(Str.spot_kind_coordinates), onClick = onClick)
        }
        is SpotSearch.Suggestion.Summit -> {
            val hit = suggestion.hit
            val heightText = hit.peak.publishedHeightM?.let { height(it, state, strings) } ?: strings(Str.height_unknown)
            val detail = hit.area?.let { strings(Str.spot_peak_in_area, heightText, it.name) }
                ?: strings(Str.spot_peak_away, heightText, distanceText(hit.distanceM, state, strings))
            // The same summit in the current view (by id, or as the world list's record of it) can be shown there instead.
            val inView = state.scene?.peaks?.firstOrNull { it.peak.id == hit.peak.id }
                ?: state.scene?.peaks?.firstOrNull { Geography.distance(it.peak.point, hit.peak.point) <= SAME_SUMMIT_M }
            ResultRow(Res.drawable.ic_landscape, strings(Str.spot_kind_peak), hit.peak.name, detail, trailing = inView?.let { view -> {
                TextButton(onClick = { Telemetry.event("spot_search", "kind" to "peak"); onShowPeak(view); onDismiss() },
                    modifier = Modifier.semantics { contentDescription = strings(Str.spot_show_in_view_description, hit.peak.name) }) {
                    Text(strings(Str.spot_show_in_view))
                }
            } }, onClick = onClick)
        }
        is SpotSearch.Suggestion.Area -> {
            val hit = suggestion.hit
            val region = hit.region
            ResultRow(Res.drawable.ic_map, strings(Str.spot_kind_area), hit.name, when {
                hit.pack != null -> strings(Str.downloaded)
                region != null -> strings(Str.spot_area_size, region.country, storageSize(region.downloadBytes, strings))
                else -> null
            }, onClick = onClick)
        }
        is SpotSearch.Suggestion.Place -> {
            val place = suggestion.place
            ResultRow(Res.drawable.ic_pin_drop, strings(Str.spot_kind_place), place.name,
                place.detail.ifBlank { coordinate(place.point.latitude) + ", " + coordinate(place.point.longitude) }, onClick = onClick)
        }
    }
}

/** Distance like the Peaks list: decimals nearby, whole kilometres (or miles) further away. */
private fun distanceText(metres: Double, state: PanoramaState, strings: com.harsh.peakbud.ui.text.TrailStrings) =
    if (metres < 10_000) distance(metres, state, strings) else wholeDistance(metres, state, strings)

/** The catalogue areas that cover [point] and aren't on the phone yet; the area you stand in counts as covering. */
private fun coveringAreas(point: GeoPoint, state: PanoramaState): List<CatalogRegion> =
    runCatching { Vicinity.suggestions(point, state.catalog, limit = state.catalog.size) }.getOrDefault(emptyList())
        .filter { it.distanceM == 0.0 }.map { it.region }.filter { region -> state.packs.none { it.id == region.id } }

@Composable
private fun NotHerePane(state: PanoramaState, pending: NotHere) {
    val strings = rememberTrailStrings()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
        val region = pending.region
        val point = pending.point
        if (region != null) Text(strings(Str.spot_area_not_downloaded, region.name, storageSize(region.downloadBytes, strings)), style = MaterialTheme.typography.bodyMedium)
        else if (point != null) {
            Text(strings(Str.spot_outside_areas, pending.name), style = MaterialTheme.typography.bodyMedium)
            val covering = remember(pending, state.catalog, state.packs) { coveringAreas(point, state) }.firstOrNull()
            val around = remember(pending) { runCatching { DownloadArea.plan(point, pending.name.take(100)) }.getOrNull() }
            when {
                covering != null -> Text(strings(Str.spot_catalog_covers, covering.name, storageSize(covering.downloadBytes, strings)), style = MaterialTheme.typography.bodyMedium)
                around != null -> {
                    Text(strings(Str.spot_download_around, storageSize(around.installedBytes, strings)), style = MaterialTheme.typography.bodyMedium)
                    Text(strings(Str.area_sources_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> Text(strings(Str.area_outside_support), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun NotHereAction(state: PanoramaState, pending: NotHere, model: PanoramaViewModel, onDismiss: () -> Unit) {
    val strings = rememberTrailStrings()
    val busy = state.importing != null
    val region = pending.region
    val point = pending.point
    if (region != null) {
        TextButton(enabled = !busy, onClick = { model.downloadRegion(region); onDismiss() }) { Text(strings(Str.download, region.name)) }
        return
    }
    if (point == null) return
    val covering = remember(pending, state.catalog, state.packs) { coveringAreas(point, state) }.firstOrNull()
    val around = remember(pending) { runCatching { DownloadArea.plan(point, pending.name.take(100)) }.getOrNull() }
    when {
        covering != null -> TextButton(enabled = !busy, onClick = { model.downloadAndStand(covering, point); onDismiss() }) { Text(strings(Str.download, covering.name)) }
        around != null -> TextButton(enabled = !busy, onClick = { model.downloadArea(around); onDismiss() }) { Text(strings(Str.spot_download_around_action)) }
    }
}

@Composable
private fun ResultRow(icon: DrawableResource, kind: String, title: String, detail: String?, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = TrailSpace.md, vertical = TrailSpace.sm),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
        Icon(painterResource(icon), contentDescription = kind, Modifier.size(TrailSpace.lg), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        trailing?.invoke()
    }
}
