package com.harsh.peakbud.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * A slider over [count] fixed stops. The value moves stop by stop, with a tick for each, while the thumb and the line
 * glide between them, so it neither jumps under the finger nor when it is let go. [onFinished] is called on release.
 */
@Composable
internal expect fun StopSlider(index: Int, count: Int, onIndex: (Int) -> Unit, onFinished: () -> Unit, modifier: Modifier = Modifier)

/** A slider over any value in [valueRange]. */
@Composable
internal expect fun ValueSlider(value: Float, onValueChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier,
                                onValueChangeFinished: (() -> Unit)? = null)
