package com.harsh.peakbud.feature.panorama

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.data.online.OnlineView
import com.harsh.peakbud.data.settings.ONLINE_RANGES_KM
import com.harsh.peakbud.data.terrain.DemoTerrain
import com.harsh.peakbud.platform.formatUs
import com.harsh.peakbud.platform.NativeGlassButton
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.text.rememberTrailStrings
import org.jetbrains.compose.resources.painterResource

/** What the spot chosen online is called: its name, or short coordinates (to about a kilometre) that fit on one line; null when there is none. */
internal fun chosenPlace(state: PanoramaState, strings: TrailStrings): String? {
    if (!state.isOnline || state.followingGps || state.point == DemoTerrain.VIEWPOINT) return null
    state.spotName?.let { return it }
    fun degrees(value: Double) = formatUs("%.2f", kotlin.math.abs(value))
    val (latitude, longitude) = state.point
    return strings(Str.picker_coordinates_value, degrees(latitude), strings(if (latitude < 0) Str.s else Str.n), degrees(longitude), strings(if (longitude < 0) Str.w else Str.e))
}

/** Online with nowhere to look from: no location, and no spot chosen yet. */
internal fun needsSpot(state: PanoramaState): Boolean =
    state.isOnline && state.scene == null && !state.calculating && !state.followingGps && state.point == DemoTerrain.VIEWPOINT

/** The way on from [needsSpot]: search for a place, in the middle of the empty sky. */
@Composable
internal fun ChooseSpotHint(onSearch: () -> Unit, modifier: Modifier = Modifier) {
    val strings = rememberTrailStrings()
    Column(modifier.padding(24.dp).widthIn(max = 360.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(strings(Str.online_search_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onSearch) {
            Icon(painterResource(Res.drawable.ic_search), null, Modifier.padding(end = 8.dp).size(18.dp))
            Text(strings(Str.online_search_label))
        }
    }
}

/**
 * Online mode over the view, shared by Simple and Classic: nothing while it shows where you are. Looking from another
 * place shows that place, with ✕ to come back ([onLocate]); names still on their way say so. Searching for
 * somewhere else is at the top of the view ([SearchButton]). Going offline and the view distance are in Settings ([OnlineChoice]).
 */
@Composable
internal fun OnlineControls(state: PanoramaState, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surface,
                            onLocate: (() -> Unit)? = null) {
    val strings = rememberTrailStrings()
    val away = chosenPlace(state, strings)?.takeIf { onLocate != null }
    val loading = state.scene != null && state.onlineNames == OnlineView.Names.LOADING
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (away != null) Surface(onClick = onLocate!!, shape = CircleShape, color = color, contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = "$away. ${strings(Str.online_back_to_me)}" }) {
            Row(Modifier.heightIn(min = 40.dp).padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(away, Modifier.weight(1f, fill = false).widthIn(max = 220.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(Res.drawable.ic_close), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // Not a button: it goes away by itself.
        if (loading) Surface(shape = CircleShape, color = color, contentColor = MaterialTheme.colorScheme.onSurface) {
            Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Text(strings(Str.online_names_loading), style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

/** How far the online view looks: a slider over [ONLINE_RANGES_KM], applied when let go. */
@Composable
private fun RangeDialog(state: PanoramaState, onRange: (Int) -> Unit, onDismiss: () -> Unit) {
    val strings = rememberTrailStrings()
    val saved = ONLINE_RANGES_KM.indexOf(state.preferences.onlineRangeKm).coerceAtLeast(0)
    var index by remember(saved) { mutableIntStateOf(saved) }
    val km = ONLINE_RANGES_KM[index]
    val value = if (km == 0) strings(Str.online_range_max_long) else wholeDistance(km * 1_000.0, state, strings)
    AlertDialog(onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(strings(Str.done)) } },
        title = { Text(strings(Str.online_range_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(value, style = MaterialTheme.typography.headlineSmall)
                StopSlider(index, ONLINE_RANGES_KM.size, { index = it }, onFinished = { onRange(ONLINE_RANGES_KM[index]) },
                    Modifier.semantics { contentDescription = strings(Str.online_range_title); stateDescription = value })
            }
        })
}

/** Search for a mountain or a place to look from, at the top of the main view in both modes, online or not. */
@Composable
internal fun SearchButton(tint: Color = LocalContentColor.current, onClick: () -> Unit) {
    val label = rememberTrailStrings()(Str.online_search_label)
    if (!NativeGlassButton(Res.drawable.ic_search, label, onClick = onClick)) IconButton(onClick) { Icon(painterResource(Res.drawable.ic_search), label, tint = tint) }
}

/** What is still to come before there is any view online: the position, or the mountains; null when a view shows or loading failed. */
internal fun onlineWaiting(state: PanoramaState, strings: TrailStrings): String? = when {
    !state.isOnline || state.scene != null || state.onlineUnreachable -> null
    state.calculating -> strings(Str.online_loading)
    state.followingGps && !state.locationBlocked && state.message == null -> strings(Str.online_finding_you)
    else -> null
}

/** What went wrong online, if anything, in one line; Retry is always the answer, and [canLeave] says to offer going offline too. */
internal data class OnlineProblem(val text: String, val canLeave: Boolean)

internal fun onlineProblem(state: PanoramaState, strings: TrailStrings): OnlineProblem? = when {
    !state.isOnline -> null
    state.onlineUnreachable -> OnlineProblem(strings(Str.online_unavailable), canLeave = true)
    state.scene == null -> null
    state.onlineNames == OnlineView.Names.MISSING -> OnlineProblem(strings(Str.online_names_missing), canLeave = false)
    state.onlineNames == OnlineView.Names.SOME_MISSING -> OnlineProblem(strings(Str.online_some_names_missing), canLeave = false)
    else -> null
}

/** The first thing in Settings, the same in both modes: which one the app is in, and the way to the other. */
@Composable
internal fun ModeChoice(simple: Boolean, onChange: (Boolean) -> Unit) {
    val strings = rememberTrailStrings()
    ChoiceRow(strings(Str.mode), listOf(true to strings(Str.mode_basic), false to strings(Str.mode_classic)), simple, onChange)
}

/** Settings: one choice of several. The row shows the current one; tapping it drops the list down below. */
@Composable
internal fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(role = Role.DropdownList) { open = true }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(12.dp))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(options.firstOrNull { it.first == selected }?.second.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Icon(painterResource(Res.drawable.ic_expand_more), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surface) {
                options.forEach { (value, label) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { open = false; if (value != selected) onSelect(value) },
                        modifier = Modifier.semantics { this.selected = value == selected },
                        trailingIcon = if (value == selected) ({ Icon(painterResource(Res.drawable.ic_check_circle), null, tint = MaterialTheme.colorScheme.primary) }) else null)
                }
            }
        }
    }
}

/** Settings: look online or use downloaded areas, and, online, how far the view looks. */
@Composable
internal fun OnlineChoice(state: PanoramaState, onOnline: (Boolean) -> Unit, onRange: (Int) -> Unit) {
    val strings = rememberTrailStrings()
    val online = state.preferences.onlineMode && !state.preferences.demoMode
    var choosingRange by remember { mutableStateOf(false) }
    if (choosingRange) RangeDialog(state, onRange) { choosingRange = false }
    Row(Modifier.fillMaxWidth().toggleable(online, role = Role.Switch, onValueChange = onOnline).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(strings(Str.online_view), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.width(12.dp))
        Switch(online, null)
    }
    if (online) Row(Modifier.fillMaxWidth().clickable { choosingRange = true }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        val km = state.preferences.onlineRangeKm
        Text(strings(Str.online_range_title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(if (km == 0) strings(Str.online_range_max_long) else wholeDistance(km * 1_000.0, state, strings), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
