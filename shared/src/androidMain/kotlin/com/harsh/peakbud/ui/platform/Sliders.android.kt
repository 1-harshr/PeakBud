package com.harsh.peakbud.ui.platform

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlin.math.roundToInt

@Composable
internal actual fun StopSlider(index: Int, count: Int, onIndex: (Int) -> Unit, onFinished: () -> Unit, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    val last = count - 1
    // Not snapping by itself: the handle follows [shown], which glides to each stop.
    val state = remember(count) { SliderState(index.toFloat(), last - 1, 0f..last.toFloat()).apply { shouldAutoSnap = false } }
    val shown = remember(count) { Animatable(index.toFloat()) }
    LaunchedEffect(shown, index) {
        shown.animateTo(index.toFloat(), spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) { state.value = value }
    }
    Slider(state = state, onValueChange = { value ->
        val next = value.roundToInt().coerceIn(0, last)
        if (next != index) { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); onIndex(next) }
    }, modifier = modifier, onValueChangeFinished = onFinished)
}

@Composable
internal actual fun ValueSlider(value: Float, onValueChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>, modifier: Modifier,
                                onValueChangeFinished: (() -> Unit)?) {
    val interaction = remember { MutableInteractionSource() }
    val held by interaction.collectIsDraggedAsState()
    val state = remember(valueRange) { SliderState(value, 0, valueRange) }
    // Follow the caller's value while the handle is not being dragged.
    SideEffect { if (!held && state.value != value) state.value = value }
    Slider(state = state, onValueChange = onValueChange, modifier = modifier, onValueChangeFinished = onValueChangeFinished, interactionSource = interaction)
}
