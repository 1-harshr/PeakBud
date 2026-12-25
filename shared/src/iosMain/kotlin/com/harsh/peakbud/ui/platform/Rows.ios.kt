package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.feature.panorama.StatusPill
import com.harsh.peakbud.platform.NativeMenuButton
import com.harsh.peakbud.platform.NativeMenuItem
import com.harsh.peakbud.platform.sfSymbol
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.simple.theme.SimpleSpace
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.*
import org.jetbrains.compose.resources.painterResource

@Composable
internal actual fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) { Column(content = content) }
}

@Composable
internal actual fun GroupCell(content: @Composable () -> Unit) = content()

@Composable
internal actual fun RowDivider(modifier: Modifier) = HorizontalDivider(modifier, color = MaterialTheme.colorScheme.outlineVariant)

@Composable
internal actual fun SectionLabel(text: String, modifier: Modifier) {
    Text(text.uppercase(), modifier.padding(start = TrailSpace.xs, top = TrailSpace.sm, bottom = TrailSpace.xxs).semantics { heading() }, style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal actual fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = SimpleSpace.xs, top = SimpleSpace.lg, bottom = SimpleSpace.xs).semantics { heading() }, style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal actual fun SettingSwitch(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).padding(horizontal = TrailSpace.lg, vertical = TrailSpace.lg), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.width(TrailSpace.md))
        Switch(checked, null)
    }
}

@Composable
internal actual fun SwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp).padding(horizontal = SimpleSpace.lg, vertical = SimpleSpace.md),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.width(SimpleSpace.md))
        Switch(checked, null)
    }
}

@Composable
internal actual fun LinkRow(title: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = SimpleSpace.lg, vertical = SimpleSpace.md),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Icon(painterResource(Res.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal actual fun ValueRow(title: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Settings: one choice of several. The row shows the current one; tapping it drops the list down below. */
@Composable
internal actual fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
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

@Composable
internal actual fun PackRow(name: String, active: Boolean, deleteLabel: String, deletable: Boolean, onDelete: () -> Unit, onUse: () -> Unit) {
    val strings = rememberTrailStrings()
    Row(Modifier.fillMaxWidth().clickable { onUse() }.padding(start = SimpleSpace.lg, end = SimpleSpace.xs, top = SimpleSpace.sm, bottom = SimpleSpace.sm),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (active) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(strings(if (active) Str.in_use else Str.simple_tap_to_use), style = MaterialTheme.typography.bodyMedium,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(enabled = deletable, onClick = onDelete) {
            Icon(painterResource(Res.drawable.ic_delete), contentDescription = deleteLabel, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal actual fun PeakRow(index: Int, count: Int, name: String, detail: String, bearing: String, status: String?, tone: Color, onClick: () -> Unit) {
    // Rows read as one grouped card: only the first and last get outer corners.
    val shape = RoundedCornerShape(topStart = if (index == 0) TrailRadius.large else TrailRadius.small, topEnd = if (index == 0) TrailRadius.large else TrailRadius.small,
        bottomStart = if (index == count - 1) TrailRadius.large else TrailRadius.small, bottomEnd = if (index == count - 1) TrailRadius.large else TrailRadius.small)
    Surface(onClick = onClick, shape = shape, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = TrailSpace.lg, vertical = TrailSpace.md), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(TrailSpace.md))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
                Text(bearing, style = MaterialTheme.typography.labelLarge)
                status?.let { StatusPill(it, tone) }
            }
        }
    }
}

internal actual val RegionCardGap = TrailSpace.sm

/** Two lines: the name (with a status pill such as In use beside it) and one short [subtitle]. */
@Composable
internal actual fun RegionCard(index: Int, count: Int, name: String, subtitle: String?, status: String?, statusTone: Color, highlighted: Boolean,
                       menu: List<RowAction>, action: @Composable () -> Unit) {
    val strings = rememberTrailStrings()
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(if (highlighted) TrailStroke.selected else TrailStroke.thin, if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(start = TrailSpace.lg, end = if (menu.isNotEmpty()) TrailSpace.xs else TrailSpace.md, top = TrailSpace.md, bottom = TrailSpace.md), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                    Text(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    status?.let { StatusPill(it, statusTone) }
                }
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            Spacer(Modifier.width(TrailSpace.md))
            action()
            if (menu.isNotEmpty() && !NativeMenuButton(strings(Str.more_options_for, name), menu.map { NativeMenuItem(it.label, sfSymbol(it.icon), it.enabled, it.danger, it.onClick) })) {
                var open by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { open = true }) { Icon(painterResource(Res.drawable.ic_more_vert), contentDescription = strings(Str.more_options_for , name), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surface) {
                        menu.forEach { item ->
                            DropdownMenuItem(text = { Text(item.label) }, leadingIcon = { Icon(painterResource(item.icon), null) }, enabled = item.enabled, onClick = { open = false; item.onClick() })
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal actual fun AreaRow(index: Int, count: Int, title: String, subtitle: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = SimpleSpace.sm), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(SimpleSpace.md))
        action()
    }
}
