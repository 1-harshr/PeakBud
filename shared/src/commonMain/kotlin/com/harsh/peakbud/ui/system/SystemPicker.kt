package com.harsh.peakbud.ui.system

import androidx.compose.runtime.*
import com.harsh.peakbud.feature.panorama.Picked
import com.harsh.peakbud.feature.panorama.PickerAction
import com.harsh.peakbud.feature.panorama.PickerOption
import com.harsh.peakbud.feature.panorama.PickerResults
import com.harsh.peakbud.platform.LocalNativeUi
import com.harsh.peakbud.platform.NativePageSheet
import com.harsh.peakbud.platform.NativeSearch
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings

/** What the coordinates page holds. */
internal class NativeCoordinates(val latitude: String, val longitude: String, val south: Boolean, val west: Boolean, val latitudeBad: Boolean, val longitudeBad: Boolean,
                                 val onLatitude: (String) -> Unit, val onLongitude: (String) -> Unit, val onSouth: (Boolean) -> Unit, val onWest: (Boolean) -> Unit)

/**
 * Choosing a location with the system search field: a tapped result is used at once, or, when that means a download or a
 * lookup, shows on a page of its own what will happen first. Latitude and longitude have a page too ([coordinates]).
 */
@Composable
internal fun NativePicker(title: String, search: NativeSearch, options: List<PickerOption>, results: PickerResults, picked: Picked?, action: @Composable (Picked) -> PickerAction,
                          onPick: (String?) -> Unit, onBack: () -> Unit, coordinates: NativeCoordinates?, onCoordinates: (Boolean) -> Unit): Boolean {
    if (LocalNativeUi.current == null) return false
    val strings = rememberTrailStrings()
    val current = picked?.let { action(it) }
    // Set by a tap; a place put in for the person waits to be confirmed.
    var tapped by remember { mutableStateOf(false) }
    val now = current?.takeIf { tapped && it.atOnce && it.enabled && coordinates == null }
    NativePageSheet(title, onBack, search = search) {
        section {
            options.forEach { option ->
                item(option.key, option.title, option.detail, button = option.showInView?.let { strings(Str.spot_show_in_view) },
                    buttonLabel = strings(Str.spot_show_in_view_description, option.title), onButton = { option.showInView?.invoke() },
                    onTap = { tapped = true; onPick(option.key) })
            }
            if (results.searching) progress("searching", "", null)
            else (results.problem ?: strings(Str.picker_nothing_found).takeIf { search.query.isNotBlank() && options.isEmpty() })?.let { body("problem", it) }
        }
        section { link("coordinates", strings(Str.picker_mode_coordinates)) { onPick(null); onCoordinates(true) } }
    }
    if (now != null) LaunchedEffect(picked) { tapped = false; onPick(null); now.onClick() }
    else if (coordinates != null) NativePageSheet(strings(Str.picker_mode_coordinates), onClose = { onCoordinates(false) }) {
        section {
            field("latitude", strings(Str.picker_latitude) + ", " + strings(Str.picker_latitude_example), coordinates.latitude, strings(Str.picker_latitude_range).takeIf { coordinates.latitudeBad }, numeric = true, onText = coordinates.onLatitude)
            choice("north", strings(Str.picker_latitude), listOf(false to strings(Str.picker_north_long), true to strings(Str.picker_south_long)), coordinates.south, coordinates.onSouth)
        }
        section(footer = strings(Str.picker_coordinates_hint)) {
            field("longitude", strings(Str.picker_longitude) + ", " + strings(Str.picker_longitude_example), coordinates.longitude, strings(Str.picker_longitude_range).takeIf { coordinates.longitudeBad }, numeric = true, onText = coordinates.onLongitude)
            choice("east", strings(Str.picker_longitude), listOf(false to strings(Str.picker_east_long), true to strings(Str.picker_west_long)), coordinates.west, coordinates.onWest)
        }
        if (current != null) section(footer = current.summary) { action("use", current.label, enabled = current.enabled, strong = true, onTap = current.onClick) }
    }
    else if (picked != null && current != null) NativePageSheet(picked.title, onClose = { tapped = false; onPick(null) }) {
        section(footer = current.summary) { action("use", current.label, enabled = current.enabled, strong = true, onTap = current.onClick) }
    }
    return true
}
