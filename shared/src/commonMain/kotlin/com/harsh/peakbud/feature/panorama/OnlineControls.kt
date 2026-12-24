package com.harsh.peakbud.feature.panorama

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.data.online.OnlineView
import com.harsh.peakbud.data.settings.ONLINE_RANGES_KM
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.text.rememberTrailStrings
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt

/** What the online pill says: the mode, and the chosen spot or that names are still on their way. */
internal fun onlineTitle(state: PanoramaState, strings: TrailStrings): String = when {
    state.scene != null && state.onlineNames == OnlineView.Names.LOADING -> strings(Str.online_with_names_loading)
    state.spotName != null -> strings(Str.online_with_place, state.spotName)
    else -> strings(Str.online)
}

/**
 * Online mode's own controls, shared by Simple and Classic: a pill that says the view is online and leaves the mode when
 * tapped, how far the view looks ([onRange]
 * changes it), then (with [onSearch]) search for another place, and (with [onLocate]) back to where you are.
 */
@Composable
internal fun OnlineControls(state: PanoramaState, onLeave: () -> Unit, onRange: (Int) -> Unit, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surface,
                            onSearch: (() -> Unit)? = null, onLocate: (() -> Unit)? = null) {
    val strings = rememberTrailStrings()
    val title = onlineTitle(state, strings)
    val leave = strings(Str.online_leave)
    var choosingRange by remember { mutableStateOf(false) }
    if (choosingRange) RangeDialog(state, onRange) { choosingRange = false }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(onClick = onLeave, shape = CircleShape, color = color, contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = "$title. $leave" }) {
            Row(Modifier.heightIn(min = 40.dp).padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, Modifier.weight(1f, fill = false).widthIn(max = 220.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(Res.drawable.ic_close), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val km = state.preferences.onlineRangeKm
        val range = if (km == 0) strings(Str.online_range_max) else wholeDistance(km * 1_000.0, state, strings)
        val rangeDescription = strings(Str.online_range_description, if (km == 0) strings(Str.online_range_max_long) else range)
        Surface(onClick = { choosingRange = true }, shape = CircleShape, color = color, contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { contentDescription = rangeDescription }) {
            Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painterResource(Res.drawable.ic_straighten), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(range, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        onSearch?.let { RoundButton(Res.drawable.ic_search, strings(Str.choose_a_spot), color, it) }
        onLocate?.let { RoundButton(Res.drawable.ic_my_location, strings(Str.use_my_location), color, it) }
    }
}

/** How far the online view looks: a slider over [ONLINE_RANGES_KM], applied when let go. */
@Composable
private fun RangeDialog(state: PanoramaState, onRange: (Int) -> Unit, onDismiss: () -> Unit) {
    val strings = rememberTrailStrings()
    val saved = ONLINE_RANGES_KM.indexOf(state.preferences.onlineRangeKm).coerceAtLeast(0)
    var position by remember(saved) { mutableFloatStateOf(saved.toFloat()) }
    val km = ONLINE_RANGES_KM[position.roundToInt()]
    val value = if (km == 0) strings(Str.online_range_max_long) else wholeDistance(km * 1_000.0, state, strings)
    AlertDialog(onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(strings(Str.done)) } },
        title = { Text(strings(Str.online_range_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(value, style = MaterialTheme.typography.headlineSmall)
                TrailSlider(position, { position = it }, 0f..ONLINE_RANGES_KM.lastIndex.toFloat(),
                    Modifier.semantics { contentDescription = strings(Str.online_range_title); stateDescription = value },
                    onValueChangeFinished = {
                        position = position.roundToInt().toFloat()
                        onRange(ONLINE_RANGES_KM[position.roundToInt()])
                    })
            }
        })
}

@Composable
private fun RoundButton(icon: DrawableResource, description: String, color: Color, onClick: () -> Unit) {
    FilledTonalIconButton(onClick, colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = color, contentColor = MaterialTheme.colorScheme.onSurface)) {
        Icon(painterResource(icon), description)
    }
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

/** Settings: offline (downloaded areas) or online, with a line on what the chosen one means. */
@Composable
internal fun OnlineChoice(online: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val strings = rememberTrailStrings()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings(Str.online_title), style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(false to Str.offline, true to Str.online).forEachIndexed { index, (value, label) ->
                SegmentedButton(selected = online == value, onClick = { if (online != value) onChange(value) }, shape = SegmentedButtonDefaults.itemShape(index, 2), icon = {}) {
                    Text(strings(label), maxLines = 1)
                }
            }
        }
        Text(strings(if (online) Str.online_mode_detail else Str.offline_detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
