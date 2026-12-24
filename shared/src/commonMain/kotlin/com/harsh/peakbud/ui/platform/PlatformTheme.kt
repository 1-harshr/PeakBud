package com.harsh.peakbud.ui.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable

/** The Material theme each platform's controls are drawn with, over the app's own [colorScheme], [typography] and [shapes]. */
@Composable
internal expect fun PlatformTheme(colorScheme: ColorScheme, typography: Typography, shapes: Shapes, content: @Composable () -> Unit)
