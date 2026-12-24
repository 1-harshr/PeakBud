package com.harsh.peakbud.ui.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable

/** Material 3 Expressive: its motion for every control, over the app's own colours, type and shapes. */
@Composable
internal actual fun PlatformTheme(colorScheme: ColorScheme, typography: Typography, shapes: Shapes, content: @Composable () -> Unit) =
    MaterialExpressiveTheme(colorScheme = colorScheme, motionScheme = MotionScheme.expressive(), shapes = shapes, typography = typography, content = content)
