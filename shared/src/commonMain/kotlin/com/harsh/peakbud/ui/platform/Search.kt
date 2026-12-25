package com.harsh.peakbud.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.DrawableResource

/** The search box of the page that picks a place. */
@Composable
internal expect fun PlaceSearchField(query: String, onQuery: (String) -> Unit, label: String, modifier: Modifier, onSearch: () -> Unit)

/** The search box over a list of areas; [onSearch] is what the keyboard's search key does, if anything special. */
@Composable
internal expect fun ListSearchField(query: String, onQuery: (String) -> Unit, placeholder: String, modifier: Modifier, onSearch: (() -> Unit)? = null)

internal class ChoiceTab(val icon: DrawableResource, val label: String)

/** Two ways to do one thing, side by side. */
@Composable
internal expect fun ChoiceTabs(tabs: List<ChoiceTab>, selected: Int, onSelect: (Int) -> Unit)

/** One of [count] places found. */
@Composable
internal expect fun OptionRow(index: Int, count: Int, icon: DrawableResource, title: String, detail: String?, trailing: (@Composable () -> Unit)?, chosen: Boolean, onClick: () -> Unit)
