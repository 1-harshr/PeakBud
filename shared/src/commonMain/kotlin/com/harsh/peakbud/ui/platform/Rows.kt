package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import org.jetbrains.compose.resources.DrawableResource

/** Settings rows that belong together; [RowDivider] goes between them. */
@Composable
internal expect fun SettingsGroup(content: @Composable ColumnScope.() -> Unit)

/** Anything in a group that is not one of the rows below. */
@Composable
internal expect fun GroupCell(content: @Composable () -> Unit)

@Composable
internal expect fun RowDivider(modifier: Modifier)

/** The title over a group: Classic's, then Basic's. */
@Composable
internal expect fun SectionLabel(text: String, modifier: Modifier = Modifier)

@Composable
internal expect fun SectionTitle(text: String)

/** A setting that is on or off: Classic's, then Basic's. */
@Composable
internal expect fun SettingSwitch(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit)

@Composable
internal expect fun SwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit)

/** Opens something else. */
@Composable
internal expect fun LinkRow(title: String, onClick: () -> Unit)

/** Shows [value]; tapping changes it. */
@Composable
internal expect fun ValueRow(title: String, value: String, onClick: () -> Unit)

/** Settings: one choice of several. The row shows the current one; tapping it drops the list down below. */
@Composable
internal expect fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit)

/** A downloaded area in Basic's Settings: tap to look from it, or delete it. */
@Composable
internal expect fun PackRow(name: String, active: Boolean, deleteLabel: String, deletable: Boolean, onDelete: () -> Unit, onUse: () -> Unit)

/** One of [count] peaks; [status] says what is unusual about it, in [tone]. */
@Composable
internal expect fun PeakRow(index: Int, count: Int, name: String, detail: String, bearing: String, status: String?, tone: Color, onClick: () -> Unit)

/** An item of a row's overflow menu; [danger] for one that takes something away. */
internal class RowAction(val label: String, val icon: DrawableResource, val enabled: Boolean, val danger: Boolean = false, val onClick: () -> Unit)

/** Space between [RegionCard]s of a group. */
internal expect val RegionCardGap: Dp

/** One of [count] areas in a group. Two lines: the name (with a status pill such as In use beside it) and one short [subtitle]. */
@Composable
internal expect fun RegionCard(index: Int, count: Int, name: String, subtitle: String?, status: String?, statusTone: Color, highlighted: Boolean = false,
                               menu: List<RowAction> = emptyList(), action: @Composable () -> Unit)

/** One of [count] areas in Basic's list. */
@Composable
internal expect fun AreaRow(index: Int, count: Int, title: String, subtitle: String, action: @Composable () -> Unit)
