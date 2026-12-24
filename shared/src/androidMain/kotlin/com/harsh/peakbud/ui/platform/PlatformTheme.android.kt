package com.harsh.peakbud.ui.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable

@Composable
internal actual fun PlatformTheme(colorScheme: ColorScheme, typography: Typography, shapes: Shapes, content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = colorScheme, typography = typography, shapes = shapes, content = content)
