package com.harsh.peakbud.feature.panorama

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.harsh.peakbud.platform.NativeSearch
import com.harsh.peakbud.ui.system.NativeCoordinates
import com.harsh.peakbud.ui.system.NativePicker
import com.harsh.peakbud.platform.NativeCover
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.data.peaks.SAME_SUMMIT_M
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.data.regions.DownloadArea
import com.harsh.peakbud.data.regions.Vicinity
import com.harsh.peakbud.device.AreaPlace
import com.harsh.peakbud.platform.LocalPlatformServices
import com.harsh.peakbud.platform.formatUs
import com.harsh.peakbud.platform.fullScreenDialogProperties
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.resources.Res
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.TrailSpace
import com.harsh.peakbud.ui.theme.TrailSystemBars
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** What a row, "My current location" or typed coordinates stand for. */
internal sealed interface Picked {
    val title: String
    /** A point: to stand on, or to download the area around. [summit] moves up to the nearby high point. */
    data class Spot(val point: GeoPoint, override val title: String, val groundM: Double? = null, val summit: Boolean = false,
                    /** Where the phone is: the view then follows it. */ val here: Boolean = false,
                    /** What to call the view from there; null for bare coordinates, which the view shows in its own short form. */
                    val name: String? = title) : Picked
    /** A ready-made area: open it if it is on the phone, otherwise download it. */
    data class Area(val hit: SpotSearch.AreaHit) : Picked { override val title get() = hit.name }
    /** A shortened map link: looked up online when the button is tapped, not before. */
    data class ShortLink(val link: MapLinks.Found.Short, override val title: String) : Picked
}

/** One search result row. [key] keeps the selection when the list refreshes as you type. */
internal class PickerOption(val key: String, val icon: DrawableResource, val title: String, val detail: String?, val picked: Picked,
                            val trailing: (@Composable () -> Unit)? = null, /** Shows it in the view as it is, where [trailing] offers that. */ val showInView: (() -> Unit)? = null)

/** Results for what is typed; [searching] while more are on the way, [problem] when the search couldn't run. */
internal data class PickerResults(val options: List<PickerOption> = emptyList(), val searching: Boolean = false, val problem: String? = null)

/** The button at the bottom for the current pick: [summary] under its name, then one clear action. */
internal class PickerAction(val summary: String?, val label: String, val enabled: Boolean, /** Nothing to confirm: no download. */ val atOnce: Boolean = false, val onClick: () -> Unit)

private enum class PickMode { PLACE, COORDINATES }

/** Less height than this (a phone held sideways with its keyboard up) only has room for the box being typed in and its results. */
private val TYPING_HEIGHT = 280.dp
/** Less than this (a phone held sideways) drops the subtitle and puts the pick beside its button, leaving the results room. */
private val LOW_HEIGHT = 480.dp

/**
 * Choosing a location, as one full-screen page: a Place / Coordinates switch, the search box or the two coordinate
 * boxes, and one button at the bottom that says exactly what will happen ([action]). [search] fills the list for what
 * is typed (it is restarted on every keystroke); [myLocation] adds "My current location" at the top.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocationPicker(title: String, subtitle: String, searchLabel: String, myLocation: GeoPoint?,
                           search: suspend (query: String, show: (PickerResults) -> Unit) -> Unit,
                           action: @Composable (Picked) -> PickerAction, onBack: () -> Unit, filled: String? = null) {
    val strings = rememberTrailStrings()
    var mode by rememberSaveable { mutableStateOf(PickMode.PLACE) }
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf(PickerResults()) }
    var chosenKey by rememberSaveable { mutableStateOf<String?>(null) }
    var latitude by rememberSaveable { mutableStateOf("") }
    var longitude by rememberSaveable { mutableStateOf("") }
    var south by rememberSaveable { mutableStateOf(false) }
    var west by rememberSaveable { mutableStateOf(false) }

    // Text put in for the person (a place another app sent, or what a short link stood for): picked when only one thing matches.
    var pickOnly by rememberSaveable { mutableStateOf(false) }
    // Put in once: rotating, which starts these effects again, keeps what was typed and picked since.
    var putIn by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(filled) { if (filled != null && filled != putIn) { putIn = filled; mode = PickMode.PLACE; query = filled; results = PickerResults(); chosenKey = null; pickOnly = true } }
    LaunchedEffect(results, pickOnly) {
        if (pickOnly && query == filled && !results.searching) results.options.singleOrNull()?.let { chosenKey = it.key; pickOnly = false }
    }
    LaunchedEffect(query) {
        if (query.isBlank()) { results = PickerResults(); return@LaunchedEffect }
        search(query.trim()) { results = it }
    }
    val myLocationOption = myLocation?.let {
        PickerOption("my-location", Res.drawable.ic_my_location, strings(Str.picker_my_location), coordinatesText(it, strings),
            Picked.Spot(it, strings(Str.picker_my_location), here = true))
    }
    val options = if (query.isBlank()) listOfNotNull(myLocationOption) else results.options
    val coordinates = typedPoint(latitude, south, longitude, west)
    val picked: Picked? = when (mode) {
        PickMode.PLACE -> (options + listOfNotNull(myLocationOption)).firstOrNull { it.key == chosenKey }?.picked
        PickMode.COORDINATES -> coordinates?.let { Picked.Spot(it, coordinatesText(it, strings), name = null) }
    }

    val onLatitude: (String) -> Unit = { text -> fillCoordinates(text)?.let { (lat, lon) -> latitude = lat.first; south = lat.second; longitude = lon.first; west = lon.second }
        ?: run { latitude = digitsOnly(text); if (text.trimStart().startsWith("-")) south = true } }
    val onLongitude: (String) -> Unit = { text -> fillCoordinates(text)?.let { (lat, lon) -> latitude = lat.first; south = lat.second; longitude = lon.first; west = lon.second }
        ?: run { longitude = digitsOnly(text); if (text.trimStart().startsWith("-")) west = true } }
    if (NativePicker(title, NativeSearch(searchLabel, query, focus = filled == null).also { it.onQuery = { text -> query = text.take(MapLinks.MAX_LENGTH); pickOnly = false } }, options, results, picked, action,
            onPick = { chosenKey = it }, onBack = onBack, coordinates = NativeCoordinates(latitude, longitude, south, west, latitudeBad(latitude), longitudeBad(longitude),
                onLatitude, onLongitude, { south = it }, { west = it }).takeIf { mode == PickMode.COORDINATES }, onCoordinates = { mode = if (it) PickMode.COORDINATES else PickMode.PLACE })) return
    NativeCover(whole = true)
    Dialog(onDismissRequest = onBack, properties = fullScreenDialogProperties()) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            TrailSystemBars(MaterialTheme.colorScheme.background.luminance() > .5f)
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val typing = maxHeight < TYPING_HEIGHT
                val low = maxHeight < LOW_HEIGHT
                Column(Modifier.fillMaxSize()) {
                    if (!typing) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = TrailSpace.xs, vertical = TrailSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), contentDescription = strings(Str.back)) }
                            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(Modifier.padding(horizontal = TrailSpace.lg), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
                            if (!low) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                                PickMode.entries.forEachIndexed { index, value ->
                                    SegmentedButton(selected = mode == value, onClick = { mode = value },
                                        shape = SegmentedButtonDefaults.itemShape(index, PickMode.entries.size),
                                        icon = { SegmentedButtonDefaults.Icon(mode == value) {
                                            Icon(painterResource(if (value == PickMode.PLACE) Res.drawable.ic_search else Res.drawable.ic_pin_drop), null,
                                                Modifier.size(SegmentedButtonDefaults.IconSize))
                                        } }) {
                                        Text(strings(if (value == PickMode.PLACE) Str.picker_mode_place else Str.picker_mode_coordinates))
                                    }
                                }
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (mode) {
                            PickMode.PLACE -> PlacePane(query, { query = it.take(MapLinks.MAX_LENGTH); pickOnly = false }, searchLabel, options, results, chosenKey,
                                focusFirst = filled == null, onPick = { chosenKey = it.key }, onBack = onBack.takeIf { typing })
                            PickMode.COORDINATES -> CoordinatesPane(latitude, longitude, south, west,
                                onLatitude = onLatitude, onLongitude = onLongitude,
                                onSouth = { south = it }, onWest = { west = it }) { if (typing) ActionBar(picked, action, low) }
                        }
                    }
                    if (!typing) ActionBar(picked, action, low)
                }
            }
        }
    }
}

@Composable
private fun PlacePane(query: String, onQuery: (String) -> Unit, label: String, options: List<PickerOption>, results: PickerResults,
                      chosenKey: String?, focusFirst: Boolean, onPick: (PickerOption) -> Unit, onBack: (() -> Unit)?) {
    val strings = rememberTrailStrings()
    // Read inside the dialog's window: picking a row puts the keyboard away so the button shows.
    val focus = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val onChoose: (PickerOption) -> Unit = { focus.clearFocus(); keyboard?.hide(); onPick(it) }
    val focusRequester = remember { FocusRequester() }
    // With a place already filled in there is nothing to type, and in landscape the keyboard would cover it.
    LaunchedEffect(Unit) { if (focusFirst) runCatching { focusRequester.requestFocus() } }
    Column(Modifier.fillMaxSize()) {
        // [onBack] is set when the page's own header had to make way for the keyboard.
        Row(Modifier.fillMaxWidth().padding(start = if (onBack == null) TrailSpace.lg else TrailSpace.xs, end = TrailSpace.lg)
            .padding(vertical = if (onBack == null) TrailSpace.md else TrailSpace.xs), verticalAlignment = Alignment.CenterVertically) {
            onBack?.let { IconButton(onClick = it) { Icon(painterResource(Res.drawable.ic_arrow_back), contentDescription = strings(Str.back)) } }
            OutlinedTextField(query, onQuery, singleLine = true, label = { Text(label) },
                leadingIcon = { Icon(painterResource(Res.drawable.ic_search), null) },
                trailingIcon = if (query.isEmpty()) null else { { IconButton(onClick = { onQuery("") }) { Icon(painterResource(Res.drawable.ic_close), strings(Str.dismiss)) } } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { options.firstOrNull()?.let(onChoose) }),
                modifier = Modifier.weight(1f).focusRequester(focusRequester))
        }
        if (results.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = TrailSpace.lg))
        val quiet = results.problem ?: if (query.isNotBlank() && !results.searching && options.isEmpty()) strings(Str.picker_nothing_found) else null
        quiet?.let { Text(it, Modifier.padding(horizontal = TrailSpace.lg, vertical = TrailSpace.md), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant) }
        // The bar that names the pick takes room from the list: keep the picked row in sight.
        val list = rememberLazyListState()
        LaunchedEffect(chosenKey, list.layoutInfo.viewportSize) {
            val at = options.indexOfFirst { it.key == chosenKey }
            val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == at }
            if (at >= 0 && (row == null || row.offset + row.size > list.layoutInfo.viewportEndOffset)) list.animateScrollToItem(at)
        }
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = TrailSpace.md)) {
            items(options, key = { it.key }) { option -> OptionRow(option, option.key == chosenKey) { onChoose(option) } }
        }
    }
}

@Composable
private fun OptionRow(option: PickerOption, chosen: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().semantics { selected = chosen }.clickable(onClick = onClick),
        color = if (chosen) colors.secondaryContainer else colors.background, contentColor = if (chosen) colors.onSecondaryContainer else colors.onBackground) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = TrailSpace.lg, vertical = TrailSpace.sm),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.lg)) {
            Icon(painterResource(option.icon), null, Modifier.size(22.dp), tint = if (chosen) colors.onSecondaryContainer else colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(option.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                option.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (chosen) colors.onSecondaryContainer else colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            option.trailing?.invoke()
            if (chosen) Icon(painterResource(Res.drawable.ic_check_circle), rememberTrailStrings()(Str.picker_selected), Modifier.size(22.dp), tint = colors.primary)
        }
    }
}

@Composable
private fun CoordinatesPane(latitude: String, longitude: String, south: Boolean, west: Boolean, onLatitude: (String) -> Unit, onLongitude: (String) -> Unit,
                            onSouth: (Boolean) -> Unit, onWest: (Boolean) -> Unit, footer: @Composable () -> Unit) {
    val strings = rememberTrailStrings()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    val latBad = latitudeBad(latitude)
    val lonBad = longitudeBad(longitude)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = TrailSpace.lg, vertical = TrailSpace.md),
        verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
        CoordinateField(latitude, onLatitude, strings(Str.picker_latitude), strings(Str.picker_latitude_example),
            if (latBad) strings(Str.picker_latitude_range) else null, Modifier.focusRequester(focusRequester),
            Hemisphere(strings(Str.picker_north), strings(Str.picker_north_long), strings(Str.picker_south), strings(Str.picker_south_long), south, onSouth))
        CoordinateField(longitude, onLongitude, strings(Str.picker_longitude), strings(Str.picker_longitude_example),
            if (lonBad) strings(Str.picker_longitude_range) else null, Modifier,
            Hemisphere(strings(Str.picker_east), strings(Str.picker_east_long), strings(Str.picker_west), strings(Str.picker_west_long), west, onWest))
        Text(strings(Str.picker_coordinates_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        footer()
    }
}

/** A coordinate's hemisphere: [positive] (N or E) or [negative] (S or W), switched by tapping. */
private class Hemisphere(val positive: String, val positiveLong: String, val negative: String, val negativeLong: String, val isNegative: Boolean,
                         val onChange: (Boolean) -> Unit)

@Composable
private fun CoordinateField(value: String, onValue: (String) -> Unit, label: String, example: String, error: String?, modifier: Modifier, hemisphere: Hemisphere) {
    val strings = rememberTrailStrings()
    OutlinedTextField(value, onValue, modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, placeholder = { Text(example) },
        isError = error != null, supportingText = error?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        trailingIcon = {
            val now = if (hemisphere.isNegative) hemisphere.negativeLong else hemisphere.positiveLong
            val other = if (hemisphere.isNegative) hemisphere.positiveLong else hemisphere.negativeLong
            FilledTonalButton(onClick = { hemisphere.onChange(!hemisphere.isNegative) }, contentPadding = PaddingValues(horizontal = TrailSpace.md),
                modifier = Modifier.padding(end = TrailSpace.xs).semantics { contentDescription = strings(Str.picker_hemisphere_switch, now, other) }) {
                Text(if (hemisphere.isNegative) hemisphere.negative else hemisphere.positive, style = MaterialTheme.typography.titleSmall)
            }
        })
}

/** The pick's name and what will happen, then the one button, side by side when [low]. With nothing picked yet the button says what to do. */
@Composable
private fun ActionBar(picked: Picked?, action: @Composable (Picked) -> PickerAction, low: Boolean) {
    val strings = rememberTrailStrings()
    val current = picked?.let { action(it) }
    val name = @Composable {
        if (picked != null && current != null) Column {
            Text(picked.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            current.summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
    val button = @Composable { modifier: Modifier ->
        Button(onClick = { current?.onClick?.invoke() }, enabled = current?.enabled == true, modifier = modifier.heightIn(min = if (low) 48.dp else 56.dp)) {
            Text(current?.label ?: strings(Str.picker_pick_prompt), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 8.dp) {
        val padding = Modifier.padding(horizontal = TrailSpace.lg, vertical = if (low) TrailSpace.sm else TrailSpace.md)
        if (low && current != null) Row(padding, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.lg)) {
            Box(Modifier.weight(1f)) { name() }
            button(Modifier.widthIn(min = 200.dp))
        }
        else Column(padding, verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) { name(); button(Modifier.fillMaxWidth()) }
    }
}

// --- Coordinates ---

private fun String.toCoordinate(): Double? = trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

private fun latitudeBad(text: String) = text.isNotEmpty() && text.toCoordinate()?.let { it > 90 } != false
private fun longitudeBad(text: String) = text.isNotEmpty() && text.toCoordinate()?.let { it > 180 } != false

/** What may be typed in a coordinate box: digits and one decimal point (a minus sign switches the hemisphere instead). */
private fun digitsOnly(text: String): String {
    val cleaned = text.replace(',', '.').filter { it.isDigit() || it == '.' }
    val dot = cleaned.indexOf('.')
    return (if (dot < 0) cleaned else cleaned.substring(0, dot + 1) + cleaned.substring(dot + 1).replace(".", "")).take(12)
}

/** Pasted "27.98, 86.92" (or any form [SpotSearch.parseCoordinates] reads) fills both boxes: (value, south) to (value, west). */
private fun fillCoordinates(text: String): Pair<Pair<String, Boolean>, Pair<String, Boolean>>? {
    val parsed = SpotSearch.parseCoordinates(text) ?: return null
    val lat = parsed.point.latitude
    val lon = parsed.point.longitude
    return (trimmed(kotlin.math.abs(lat)) to (lat < 0)) to (trimmed(kotlin.math.abs(lon)) to (lon < 0))
}

private fun trimmed(value: Double) = formatUs("%.6f", value).trimEnd('0').trimEnd('.')

private fun typedPoint(latitude: String, south: Boolean, longitude: String, west: Boolean): GeoPoint? {
    val lat = latitude.toCoordinate()?.takeIf { it <= 90 } ?: return null
    val lon = longitude.toCoordinate()?.takeIf { it <= 180 } ?: return null
    return runCatching { GeoPoint(if (south) -lat else lat, if (west) -lon else lon) }.getOrNull()
}

private fun coordinatesText(point: GeoPoint, strings: TrailStrings) = strings(Str.picker_coordinates_value,
    formatUs("%.4f", kotlin.math.abs(point.latitude)), strings(if (point.latitude < 0) Str.picker_south else Str.picker_north),
    formatUs("%.4f", kotlin.math.abs(point.longitude)), strings(if (point.longitude < 0) Str.picker_west else Str.picker_east))

// --- "Choose a spot": stand somewhere else to see the peaks from there ---

/**
 * "Choose a spot": peaks, areas and places as you type (places once you pause), or coordinates. The button says what
 * happens: look from there when a downloaded area covers it, otherwise download the area that does.
 */
@Composable
internal fun SpotPicker(state: PanoramaState, model: PanoramaViewModel, onDismiss: () -> Unit, onShowPeak: ((PeakView) -> Unit)?,
                        /** A place or link sent from another app, filled into the search box. */ sent: String? = null,
                        /** Only asks where: the answer goes here instead of moving Home's viewpoint. */ onPick: ((GeoPoint) -> Unit)? = null) {
    val strings = rememberTrailStrings()
    val scope = rememberCoroutineScope()
    var filled by rememberSaveable(sent) { mutableStateOf(sent) }
    var resolving by remember { mutableStateOf(false) }
    var linkProblem by remember { mutableStateOf<String?>(null) }
    /** What a short link stood for goes into the search box, like a full link pasted there. */
    fun open(link: MapLinks.Found.Short) {
        if (resolving) return
        resolving = true; linkProblem = null
        scope.launch {
            when (val found = model.resolveLink(link)) {
                is MapLinks.Found.Spot -> filled = MapLinks.asText(found)
                is MapLinks.Found.Name -> filled = found.name
                else -> linkProblem = strings(Str.picker_link_failed)
            }
            resolving = false
        }
    }
    val online = state.looksOnline
    // Going somewhere from here (a map link's, with a photo still open) leaves the photo, or it would hide the new view.
    val leave = { model.photos.close(); onDismiss() }
    val showPeak: ((PeakView) -> Unit)? = onShowPeak?.let { go -> { peak -> model.photos.close(); go(peak) } }
    // Where a photo was taken is asked with the photo's words; the search itself follows the mode the app is in.
    LocationPicker(strings(if (onPick == null) Str.choose_a_spot else Str.photo_where),
        strings(if (onPick != null) Str.photo_where_detail else if (online) Str.online_search_subtitle else Str.picker_spot_subtitle),
        strings(if (online) Str.online_search_label else Str.picker_spot_search), state.gpsFix?.point,
        search = { typed, show ->
            linkProblem = null
            // A link from a map app: its point, or the name to look for.
            val q = when (val link = MapLinks.parse(typed)) {
                is MapLinks.Found.Spot -> {
                    val at = coordinatesText(link.point, strings)
                    show(PickerResults(listOf(PickerOption("link:${link.point}", Res.drawable.ic_pin_drop, link.name ?: at, at.takeIf { link.name != null },
                        Picked.Spot(link.point, link.name ?: at, name = link.name)))))
                    return@LocationPicker
                }
                is MapLinks.Found.Short -> {
                    show(PickerResults(listOf(PickerOption("link:short", Res.drawable.ic_pin_drop, strings(Str.picker_short_link),
                        strings(Str.picker_short_link_detail), Picked.ShortLink(link, strings(Str.picker_short_link))))))
                    return@LocationPicker
                }
                MapLinks.Found.Unsupported -> { show(PickerResults(problem = strings(Str.picker_link_unsupported))); return@LocationPicker }
                is MapLinks.Found.Name -> link.name
                null -> typed.take(100)
            }
            if (online) { searchOnline(q, state, model, strings, show) { spotOption(it, state, strings, showPeak, leave) }; return@LocationPicker }
            // Peaks and areas are on the phone: shown at once. Places are looked up once typing pauses.
            val found = model.searchSpots(q)
            fun options(places: List<AreaPlace>) = SpotSearch.suggestions(found.coordinates, found.peaks, found.areas, places)
                .map { spotOption(it, state, strings, showPeak, leave, downloads = onPick == null) }
            val online = found.coordinates == null && q.length >= SpotSearch.PLACE_MIN_LENGTH
            show(PickerResults(options(emptyList()), searching = online))
            if (!online) return@LocationPicker
            delay(SpotSearch.PLACE_DEBOUNCE_MS)
            val places = model.searchPlaces(q)
            show(searched(options(SpotSearch.places(places.orEmpty(), found.peaks)), failed = places == null, strings))
        },
        action = { picked ->
            when {
                picked is Picked.ShortLink -> PickerAction(linkProblem ?: if (resolving) strings(Str.picker_finding_link) else strings(Str.picker_short_link_detail),
                    strings(Str.picker_find_link), !resolving) { open(picked.link) }
                onPick == null -> spotAction(picked, state, model, leave)
                else -> {
                    val point = when (picked) { is Picked.Spot -> picked.point; is Picked.Area -> picked.hit.pack?.viewpoint ?: picked.hit.region?.viewpoint; is Picked.ShortLink -> null }
                    PickerAction(null, strings(Str.photo_use_place), point != null) { point?.let(onPick) }
                }
            }
        }, onBack = onDismiss, filled = filled)
}

/** Online mode is what the picker should use: also under Demo mode, which looking from a real spot leaves. */
private val PanoramaState.looksOnline: Boolean get() = activePack == null && preferences.onlineMode

/** A finished search: with nothing to list after a part of it [failed], the reason is the connection, not the name. */
internal fun searched(options: List<PickerOption>, failed: Boolean, strings: TrailStrings): PickerResults =
    PickerResults(options, problem = strings(Str.picker_search_failed).takeIf { failed && options.isEmpty() })

/** Online mode: peaks and places anywhere, looked up live once typing pauses, and the catalogue's treks, which map services rarely know. */
private suspend fun searchOnline(q: String, state: PanoramaState, model: PanoramaViewModel, strings: TrailStrings, show: (PickerResults) -> Unit,
                                 option: (SpotSearch.Suggestion) -> PickerOption) {
    val coordinates = SpotSearch.parseCoordinates(q)
    if (coordinates != null || q.length < SpotSearch.PEAK_MIN_LENGTH) {
        show(PickerResults(listOfNotNull(coordinates?.let { option(SpotSearch.Suggestion.Spot(it)) })))
        return
    }
    val treks = SpotSearch.trekPlaces(q, state.catalog)
    show(PickerResults(SpotSearch.onlineSuggestions(q, null, emptyList(), emptyList(), treks = treks).map(option), searching = true))
    delay(SpotSearch.PLACE_DEBOUNCE_MS)
    coroutineScope {
        val peaks = async { model.searchOnlinePeaks(q) }
        // Two letters can be a whole peak name ("K2") but not a place worth asking for.
        val places = if (q.length < SpotSearch.PLACE_MIN_LENGTH) emptyList() else model.searchPlaces(q)
        val summits = peaks.await()
        show(searched(SpotSearch.onlineSuggestions(q, null, summits.orEmpty(), SpotSearch.places(places.orEmpty(), emptyList()), treks = treks).map(option),
            failed = summits == null || places == null, strings))
    }
}

private fun spotOption(suggestion: SpotSearch.Suggestion, state: PanoramaState, strings: TrailStrings, onShowPeak: ((PeakView) -> Unit)?, onDismiss: () -> Unit,
                       /** Areas say whether they are on the phone, or how big they are. */ downloads: Boolean = true): PickerOption =
    when (suggestion) {
        is SpotSearch.Suggestion.Spot -> {
            val c = suggestion.coordinates
            PickerOption("spot:${c.point}", Res.drawable.ic_pin_drop, coordinatesText(c.point, strings),
                c.groundM?.let { strings(Str.spot_coordinates_ground, height(it, state, strings)) }, Picked.Spot(c.point, coordinatesText(c.point, strings), c.groundM, name = null))
        }
        is SpotSearch.Suggestion.Summit -> {
            val hit = suggestion.hit
            val heightText = hit.peak.publishedHeightM?.let { height(it, state, strings) } ?: strings(Str.height_unknown)
            val detail = hit.area?.let { strings(Str.spot_peak_in_area, heightText, it.name) }
                ?: strings(Str.spot_peak_away, heightText, if (hit.distanceM < 10_000) distance(hit.distanceM, state, strings) else wholeDistance(hit.distanceM, state, strings))
            // The same summit in the current view can be shown there instead of standing on it.
            val inView = state.scene?.peaks?.firstOrNull { it.peak.id == hit.peak.id }
                ?: state.scene?.peaks?.firstOrNull { Geography.distance(it.peak.point, hit.peak.point) <= SAME_SUMMIT_M }
            val show = inView?.takeIf { onShowPeak != null }?.let { view -> { Telemetry.event("spot_search", "kind" to "peak"); onShowPeak?.invoke(view); onDismiss() } }
            PickerOption("peak:${hit.peak.id}", Res.drawable.ic_landscape, hit.peak.name, detail, Picked.Spot(hit.peak.point, hit.peak.name, summit = true),
                showInView = show, trailing = show?.let { {
                    TextButton(onClick = show,
                        modifier = Modifier.semantics { contentDescription = strings(Str.spot_show_in_view_description, hit.peak.name) }) {
                        Text(strings(Str.spot_show_in_view))
                    }
                } })
        }
        is SpotSearch.Suggestion.Area -> {
            val hit = suggestion.hit
            val region = hit.region
            PickerOption("area:${hit.pack?.key ?: region?.id ?: hit.name}", Res.drawable.ic_map, hit.name, when {
                !downloads -> region?.country
                hit.pack != null -> strings(Str.downloaded)
                region != null -> strings(Str.spot_area_size, region.country, storageSize(region.downloadBytes, strings))
                else -> null
            }, Picked.Area(hit))
        }
        is SpotSearch.Suggestion.Place -> {
            val place = suggestion.place
            PickerOption("place:${place.name}:${place.point}", if (suggestion.summit) Res.drawable.ic_landscape else Res.drawable.ic_pin_drop, place.name,
                place.detail.ifBlank { coordinatesText(place.point, strings) }, Picked.Spot(place.point, place.name, summit = suggestion.summit))
        }
    }

/** The catalogue areas that cover [point] and aren't on the phone yet; the area you stand in counts as covering. */
internal fun coveringAreas(point: GeoPoint, state: PanoramaState): List<CatalogRegion> =
    runCatching { Vicinity.suggestions(point, state.catalog, limit = state.catalog.size) }.getOrDefault(emptyList())
        .filter { it.distanceM == 0.0 }.map { it.region }.filter { region -> state.packs.none { it.id == region.id } }

@Composable
private fun spotAction(picked: Picked, state: PanoramaState, model: PanoramaViewModel, onDismiss: () -> Unit): PickerAction {
    val strings = rememberTrailStrings()
    val busy = state.importing != null
    return when (picked) {
        is Picked.Area -> {
            val pack = picked.hit.pack
            val region = picked.hit.region
            when {
                pack != null -> PickerAction(strings(Str.downloaded), strings(Str.picker_open_area, pack.name), true, atOnce = true) {
                    Telemetry.event("spot_search", "kind" to "area"); model.selectRegion(pack); onDismiss()
                }
                region != null -> PickerAction(strings(Str.picker_needs_area),
                    strings(Str.picker_download_size, storageSize(region.downloadBytes, strings)), !busy) {
                    Telemetry.event("spot_search", "kind" to "area"); model.downloadRegion(region); onDismiss()
                }
                else -> PickerAction(null, strings(Str.picker_not_covered), false) {}
            }
        }
        is Picked.ShortLink -> PickerAction(null, strings(Str.picker_find_link), false) {}  // handled by SpotPicker
        is Picked.Spot -> if (state.looksOnline) PickerAction(null, strings(Str.picker_look_here), true, atOnce = true) {
            Telemetry.event("spot_search", "kind" to if (picked.summit) "peak" else "place")
            // "My current location" goes back to following it.
            if (picked.here && state.isOnline) model.standAtMyLocation()
            else model.lookOnline(picked.point, picked.groundM, picked.summit, picked.name)
            onDismiss()
        } else {
            val standing = remember(picked, state.packs, state.activePack) { SpotSearch.standingArea(picked.point, state.packs, state.activePack) }
            val covering = remember(picked, state.catalog, state.packs) { coveringAreas(picked.point, state).firstOrNull() }
            val around = remember(picked) { runCatching { DownloadArea.plan(picked.point, picked.title.take(100)) }.getOrNull() }
            when {
                standing != null -> PickerAction(strings(Str.picker_in_area, standing.name), strings(Str.picker_look_here), true, atOnce = true) {
                    Telemetry.event("spot_search", "kind" to if (picked.summit) "peak" else "place")
                    if (if (picked.here) model.standAtMyLocation() else model.standAt(picked.point, picked.groundM, picked.summit, picked.name)) onDismiss()
                }
                covering != null -> PickerAction(strings(Str.picker_in_area, covering.name),
                    strings(Str.picker_download_named, covering.name, storageSize(covering.downloadBytes, strings)), !busy) {
                    // Where the phone is: the new area opens following it.
                    if (picked.here) { model.startGps(); model.downloadRegion(covering) } else model.downloadAndStand(covering, picked.point)
                    onDismiss()
                }
                around != null -> PickerAction(strings(Str.picker_needs_area), strings(Str.picker_download_size, storageSize(around.installedBytes, strings)), !busy) {
                    model.downloadArea(around); onDismiss()
                }
                else -> PickerAction(strings(Str.picker_online_only), strings(Str.online_open), true) {
                    model.lookOnline(picked.point, picked.groundM, picked.summit, picked.name); onDismiss()
                }
            }
        }
    }
}

// --- "Download an area": terrain and peaks around a place that no ready-made area covers ---

/** "Download an area": a mountain ([peaks], shown at once), a place (searched once typing pauses), your location, or coordinates; then one Download button with the size. */
@Composable
fun AreaPicker(currentPoint: GeoPoint?, onDismiss: () -> Unit, onDownload: (DownloadArea) -> Unit, state: PanoramaState = PanoramaState(),
               peaks: suspend (String) -> List<SpotSearch.PeakHit> = { emptyList() }, search: (suspend (String) -> List<AreaPlace>)? = null) {
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    LocationPicker(strings(Str.download_an_area), strings(Str.picker_area_subtitle), strings(Str.picker_area_search), currentPoint,
        search = { q, show ->
            SpotSearch.parseCoordinates(q)?.let { c ->
                show(PickerResults(listOf(PickerOption("spot:${c.point}", Res.drawable.ic_pin_drop, coordinatesText(c.point, strings), null,
                    Picked.Spot(c.point, coordinatesText(c.point, strings))))))
                return@LocationPicker
            }
            show(PickerResults(searching = true))
            val mountains = peaks(q)
            fun options(places: List<AreaPlace>) = SpotSearch.downloadSuggestions(q, mountains, places).map { spotOption(it, state, strings, null, onDismiss) }
            show(PickerResults(options(emptyList()), searching = true))
            delay(SpotSearch.PLACE_DEBOUNCE_MS)
            show(try { PickerResults(options(search?.invoke(q) ?: platform.searchPlaces(q))) }
            catch (cancelled: CancellationException) { throw cancelled }
            // The mountains found on the phone stay; only with nothing to offer is it a problem.
            catch (_: Exception) { if (mountains.isEmpty()) PickerResults(problem = strings(Str.area_search_failed)) else PickerResults(options(emptyList())) })
        },
        action = { picked ->
            val spot = picked as? Picked.Spot
            val plan = remember(picked) { spot?.let { runCatching { DownloadArea.plan(it.point, it.title.take(100)) }.getOrNull() } }
            if (plan == null) PickerAction(null, strings(Str.picker_not_covered), false) {}
            else PickerAction(strings(Str.picker_area_reach), strings(Str.picker_download_size, storageSize(plan.installedBytes, strings)), true) { onDownload(plan) }
        }, onBack = onDismiss)
}
