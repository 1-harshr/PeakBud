package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal actual fun PlaceSearchField(query: String, onQuery: (String) -> Unit, label: String, modifier: Modifier, onSearch: () -> Unit) {
    val strings = rememberTrailStrings()
    OutlinedTextField(query, onQuery, singleLine = true, label = { Text(label) },
        leadingIcon = { Icon(painterResource(Res.drawable.ic_search), null) },
        trailingIcon = if (query.isEmpty()) null else { { IconButton(onClick = { onQuery("") }) { Icon(painterResource(Res.drawable.ic_close), strings(Str.dismiss)) } } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = modifier)
}

@Composable
internal actual fun ListSearchField(query: String, onQuery: (String) -> Unit, placeholder: String, modifier: Modifier, onSearch: (() -> Unit)?) {
    val strings = rememberTrailStrings()
    OutlinedTextField(query, onQuery, modifier, singleLine = true, shape = CircleShape,
        keyboardOptions = if (onSearch == null) KeyboardOptions.Default else KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = if (onSearch == null) KeyboardActions.Default else KeyboardActions(onSearch = { onSearch() }),
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(Res.drawable.ic_search), null) },
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) { Icon(painterResource(Res.drawable.ic_close), contentDescription = strings(Str.clear_search)) } },
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal actual fun ChoiceTabs(tabs: List<ChoiceTab>, selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        tabs.forEachIndexed { index, tab ->
            SegmentedButton(selected = index == selected, onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index, tabs.size),
                icon = { SegmentedButtonDefaults.Icon(index == selected) { Icon(painterResource(tab.icon), null, Modifier.size(SegmentedButtonDefaults.IconSize)) } }) {
                Text(tab.label)
            }
        }
    }
}

@Composable
internal actual fun OptionRow(index: Int, count: Int, icon: DrawableResource, title: String, detail: String?, trailing: (@Composable () -> Unit)?, chosen: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().semantics { selected = chosen }.clickable(onClick = onClick),
        color = if (chosen) colors.secondaryContainer else colors.background, contentColor = if (chosen) colors.onSecondaryContainer else colors.onBackground) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = TrailSpace.lg, vertical = TrailSpace.sm),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.lg)) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (chosen) colors.onSecondaryContainer else colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (chosen) colors.onSecondaryContainer else colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            trailing?.invoke()
            if (chosen) Icon(painterResource(Res.drawable.ic_check_circle), rememberTrailStrings()(Str.picker_selected), Modifier.size(22.dp), tint = colors.primary)
        }
    }
}
