package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable

/** A page over the whole screen in a window of its own; back closes it. */
@Composable
internal expect fun FullScreenPage(onBack: () -> Unit, content: @Composable () -> Unit)

/** A page inside the app's own window, as Basic has them. */
@Composable
internal expect fun PagePane(onBack: () -> Unit, content: @Composable () -> Unit)

/** Classic's Settings: a scrolling column under [title]. */
@Composable
internal expect fun SettingsPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit)

internal class PanelAction(val label: String, val onClick: () -> Unit)

/** Classic's peak: its [title], what is known about it and where else to look for it. The last action is the main one. */
@Composable
internal expect fun PeakPanel(title: String, actions: List<PanelAction>, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit)
