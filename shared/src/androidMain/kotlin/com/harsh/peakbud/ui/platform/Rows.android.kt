package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.feature.panorama.StatusPill
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.TrailSpace
import org.jetbrains.compose.resources.painterResource

/** Material's segmented list: rows on their own tiles with a thin gap, rounded together as one group. */
@Composable
internal actual fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large), Arrangement.spacedBy(ListItemDefaults.SegmentedGap), content = content)

/** The gap between the tiles parts them. */
@Composable
internal actual fun RowDivider(modifier: Modifier) = Unit

@Composable
internal actual fun GroupCell(content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraSmall, color = tileColor()) { content() }

@Composable
internal actual fun SectionLabel(text: String, modifier: Modifier) =
    Text(text, modifier.padding(start = TrailSpace.lg, end = TrailSpace.lg, top = TrailSpace.md, bottom = TrailSpace.xs).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal actual fun SectionTitle(text: String) = SectionLabel(text, Modifier)

@Composable
internal actual fun SettingSwitch(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
    SegmentedListItem(checked = checked, onCheckedChange = onChange, shapes = middle(), modifier = Modifier.semantics { role = Role.Switch }, colors = rowColors(),
        verticalAlignment = Alignment.CenterVertically, supportingContent = detail?.let { { Text(it) } }, trailingContent = { Switch(checked, null) }) { Text(title) }

@Composable
internal actual fun SwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) = SettingSwitch(title, detail, checked, onChange)

@Composable
internal actual fun LinkRow(title: String, onClick: () -> Unit) =
    SegmentedListItem(onClick = onClick, shapes = middle(), colors = rowColors(), verticalAlignment = Alignment.CenterVertically,
        trailingContent = { Icon(painterResource(Res.drawable.ic_chevron_right), null) }) { Text(title) }

@Composable
internal actual fun ValueRow(title: String, value: String, onClick: () -> Unit) = ValueItem(title, value, Modifier, onClick)

/** The value stands at the end, or below the title when large text leaves no room beside it. */
@Composable
private fun ValueItem(title: String, value: String, modifier: Modifier, onClick: () -> Unit, after: (@Composable () -> Unit)? = null) {
    val below = LocalDensity.current.fontScale > 1.3f
    SegmentedListItem(onClick = onClick, shapes = middle(), modifier = modifier, colors = rowColors(), verticalAlignment = Alignment.CenterVertically,
        supportingContent = if (below) ({ Text(value) }) else null,
        trailingContent = if (below) after else ({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
                Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                after?.invoke()
            }
        })) { Text(title) }
}

/** Settings: one choice of several. The row shows the current one; tapping it drops the list down below. */
@Composable
internal actual fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ValueItem(title, options.firstOrNull { it.first == selected }?.second.orEmpty(), Modifier.semantics { role = Role.DropdownList }, { open = true }) {
        Box {
            Icon(painterResource(if (open) Res.drawable.ic_expand_less else Res.drawable.ic_expand_more), null, Modifier.size(20.dp))
            DropdownMenuPopup(open, { open = false }) {
                DropdownMenuGroup(MenuDefaults.groupShapes(), containerColor = menuColor()) {
                    options.forEachIndexed { i, (value, label) ->
                        SelectableDropdownMenuItem(value == selected, { open = false; if (value != selected) onSelect(value) }, { Text(label) }, MenuDefaults.itemShape(i, options.size),
                            colors = MenuDefaults.selectableItemColors(containerColor = menuColor(), selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer, selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer),
                            selectedLeadingIcon = { Icon(painterResource(Res.drawable.ic_check), null) })
                    }
                }
            }
        }
    }
}

@Composable
internal actual fun PackRow(name: String, active: Boolean, deleteLabel: String, deletable: Boolean, onDelete: () -> Unit, onUse: () -> Unit) {
    val strings = rememberTrailStrings()
    SegmentedListItem(onClick = onUse, shapes = middle(), colors = rowColors(), verticalAlignment = Alignment.CenterVertically,
        supportingContent = { Text(strings(if (active) Str.in_use else Str.simple_tap_to_use), color = if (active) MaterialTheme.colorScheme.primary else Color.Unspecified) },
        trailingContent = { IconButton(onClick = onDelete, shapes = IconButtonDefaults.shapes(), enabled = deletable) { Icon(painterResource(Res.drawable.ic_delete), contentDescription = deleteLabel) } }) {
        Text(name, fontWeight = if (active) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal actual fun PeakRow(index: Int, count: Int, name: String, detail: String, bearing: String, status: String?, tone: Color, onClick: () -> Unit) =
    SegmentedListItem(onClick = onClick, shapes = ListItemDefaults.segmentedShapes(index, count), colors = rowColors(), verticalAlignment = Alignment.CenterVertically,
        supportingContent = { Text(detail) }, trailingContent = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
                Text(bearing, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                status?.let { StatusPill(it, tone) }
            }
        }) { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }

internal actual val RegionCardGap: Dp = ListItemDefaults.SegmentedGap

/** What the group holds is marked by the pill beside its name, not by an outline. */
@Composable
internal actual fun RegionCard(index: Int, count: Int, name: String, subtitle: String?, status: String?, statusTone: Color, highlighted: Boolean,
                               menu: List<RowAction>, action: @Composable () -> Unit) =
    SegmentedListItem(shapes = ListItemDefaults.segmentedShapes(index, count), modifier = Modifier.fillMaxWidth(), colors = rowColors(), verticalAlignment = Alignment.CenterVertically,
        supportingContent = subtitle?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                action()
                if (menu.isNotEmpty()) RowMenu(name, menu)
            }
        }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Text(name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            status?.let { StatusPill(it, statusTone) }
        }
    }

/** What takes something away stands in a group of its own, below the rest. */
@Composable
private fun RowMenu(name: String, menu: List<RowAction>) {
    val strings = rememberTrailStrings()
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, shapes = IconButtonDefaults.shapes()) { Icon(painterResource(Res.drawable.ic_more_vert), contentDescription = strings(Str.more_options_for, name)) }
        DropdownMenuPopup(open, { open = false }) {
            val groups = menu.partition { !it.danger }.toList().filter { it.isNotEmpty() }
            groups.forEachIndexed { g, items ->
                if (g > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
                DropdownMenuGroup(MenuDefaults.groupShape(g, groups.size), containerColor = menuColor()) {
                    items.forEachIndexed { i, item ->
                        DropdownMenuItem(onClick = { open = false; item.onClick() }, text = { Text(item.label) }, shape = MenuDefaults.itemShape(i, items.size).shape,
                            leadingIcon = { Icon(painterResource(item.icon), null) }, enabled = item.enabled)
                    }
                }
            }
        }
    }
}

@Composable
internal actual fun AreaRow(index: Int, count: Int, title: String, subtitle: String, action: @Composable () -> Unit) =
    SegmentedListItem(shapes = ListItemDefaults.segmentedShapes(index, count), modifier = Modifier.fillMaxWidth().padding(bottom = ListItemDefaults.SegmentedGap), colors = rowColors(),
        verticalAlignment = Alignment.CenterVertically, supportingContent = { Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis) }, trailingContent = action) {
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

/** A tile inside [SettingsGroup], which rounds the first and last ones. */
@Composable
private fun middle() = ListItemDefaults.segmentedShapes(1, 3)

/** A switch already says that it is on, so a checked row is not tinted. */
@Composable
internal fun rowColors() = MaterialTheme.colorScheme.run {
    ListItemDefaults.segmentedColors(containerColor = tileColor(), disabledContainerColor = tileColor(), selectedContainerColor = tileColor(), selectedContentColor = onSurface,
        selectedSupportingContentColor = onSurfaceVariant, selectedTrailingContentColor = onSurfaceVariant)
}

/** In the dark, tiles are lighter than the page and a menu is lighter again: shadows don't show there. */
@Composable
internal fun tileColor() = MaterialTheme.colorScheme.run { if (surface.luminance() > .5f) surface else surfaceContainer }

@Composable
private fun menuColor() = MaterialTheme.colorScheme.run { if (surface.luminance() > .5f) surface else surfaceContainerHigh }
