package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.TrailSpace
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal actual fun PlaceSearchField(query: String, onQuery: (String) -> Unit, label: String, modifier: Modifier, onSearch: () -> Unit) = SearchPill(query, onQuery, label, modifier, onSearch)

@Composable
internal actual fun ListSearchField(query: String, onQuery: (String) -> Unit, placeholder: String, modifier: Modifier, onSearch: (() -> Unit)?) {
    val keyboard = LocalSoftwareKeyboardController.current
    SearchPill(query, onQuery, placeholder, modifier) { if (onSearch != null) onSearch() else keyboard?.hide() }
}

/** Material's search bar look on a plain field: the bar itself opens a page of its own, and these already are one. */
@Composable
private fun SearchPill(query: String, onQuery: (String) -> Unit, hint: String, modifier: Modifier, onSearch: () -> Unit) {
    val strings = rememberTrailStrings()
    // The hint goes once something is typed, so the name is also given to TalkBack.
    TextField(query, onQuery, modifier.semantics { contentDescription = hint }, singleLine = true, shape = CircleShape,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(Res.drawable.ic_search), null) },
        trailingIcon = if (query.isEmpty()) null else ({ IconButton(onClick = { onQuery("") }, shapes = IconButtonDefaults.shapes()) { Icon(painterResource(Res.drawable.ic_close), strings(Str.clear_search)) } }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        colors = MaterialTheme.colorScheme.run { TextFieldDefaults.colors(focusedContainerColor = surfaceContainerHigh, unfocusedContainerColor = surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent) })
}

@Composable
internal actual fun ChoiceTabs(tabs: List<ChoiceTab>, selected: Int, onSelect: (Int) -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        tabs.forEachIndexed { i, tab ->
            ToggleButton(i == selected, { onSelect(i) }, Modifier.weight(1f).semantics { role = Role.RadioButton },
                icon = { Icon(painterResource(tab.icon), null, Modifier.size(ToggleButtonDefaults.IconSize)) },
                colors = ToggleButtonDefaults.colors(checkedContainerColor = MaterialTheme.colorScheme.primaryContainer, checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer),
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    tabs.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }) { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }

@Composable
internal actual fun OptionRow(index: Int, count: Int, icon: DrawableResource, title: String, detail: String?, trailing: (@Composable () -> Unit)?, chosen: Boolean, onClick: () -> Unit) =
    SegmentedListItem(selected = chosen, onClick = onClick, shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = Modifier.padding(horizontal = TrailSpace.lg).padding(bottom = ListItemDefaults.SegmentedGap), verticalAlignment = Alignment.CenterVertically,
        colors = MaterialTheme.colorScheme.run { rowColors().copy(selectedContainerColor = primaryContainer, selectedContentColor = onPrimaryContainer,
            selectedLeadingContentColor = onPrimaryContainer, selectedSupportingContentColor = onPrimaryContainer, selectedTrailingContentColor = onPrimaryContainer) },
        leadingContent = { Icon(painterResource(icon), null) },
        supportingContent = detail?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = if (trailing == null && !chosen) null else ({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                trailing?.invoke()
                if (chosen) Icon(painterResource(Res.drawable.ic_check), null)
            }
        })) { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
