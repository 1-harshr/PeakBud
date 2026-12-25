package com.harsh.peakbud.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** One line of a row's menu. [symbol] is an SF Symbol name. */
data class NativeMenuItem(val title: String, val symbol: String, val enabled: Boolean = true, val destructive: Boolean = false, val onClick: () -> Unit)

/** The platform's own "more" button with a menu of [items], drawn in place so it scrolls with its row. Returns false where there is none (Android). */
@Composable
expect fun NativeMenuButton(label: String, items: List<NativeMenuItem>, modifier: Modifier = Modifier): Boolean
