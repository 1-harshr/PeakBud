package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import com.harsh.peakbud.ui.theme.*
import kotlin.math.roundToInt

/**
 * A slider over [count] fixed stops. The value moves stop by stop, with a tick for each, while the thumb and the line
 * glide between them, so it neither jumps under the finger nor when it is let go. [onFinished] is called on release.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal actual fun StopSlider(index: Int, count: Int, onIndex: (Int) -> Unit, onFinished: () -> Unit, modifier: Modifier) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val last = count - 1
    val shown by androidx.compose.animation.core.animateFloatAsState(index.toFloat(),
        androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMedium), label = "stop")
    var travel by remember { mutableIntStateOf(0) }
    val active = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.outlineVariant
    val sliderState = remember(count) { SliderState(index.toFloat(), last - 1, 0f..last.toFloat()) }
    SideEffect { if (sliderState.value != index.toFloat()) sliderState.value = index.toFloat() }
    Slider(state = sliderState, onValueChange = { value: Float ->
        val next = value.roundToInt().coerceIn(0, last)
        sliderState.value = next.toFloat()
        if (next != index) { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick); onIndex(next) }
    }, modifier = modifier, onValueChangeFinished = onFinished,
        thumb = {
            // The slider puts the thumb on the stop; this draws it where the glide has got to.
            Box(Modifier.graphicsLayer { translationX = (shown - index) * travel / last }.size(TrailSize.sliderThumb)
                .shadow(TrailElevation.thumb, CircleShape).background(active, CircleShape).border(TrailStroke.hairline, inactive, CircleShape))
        },
        track = { _: SliderState ->
            Canvas(Modifier.fillMaxWidth().height(TrailSpace.xs).onSizeChanged { travel = it.width }) {
                val radius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                drawRoundRect(inactive, cornerRadius = radius)
                drawRoundRect(active, size = androidx.compose.ui.geometry.Size(size.width * (shown / last).coerceIn(0f, 1f), size.height), cornerRadius = radius)
                for (stop in 0..last) drawCircle(if (stop <= shown) active else inactive, size.height, androidx.compose.ui.geometry.Offset(size.width * stop / last, size.height / 2))
            }
        })
}

/** Slider with a round thumb on a thin track, closer to iOS than Material's tall bar thumb. The thumb grows slightly while held. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal actual fun ValueSlider(value: Float, onValueChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>, modifier: Modifier,
                                onValueChangeFinished: (() -> Unit)?) {
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val held by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val grow by androidx.compose.animation.core.animateFloatAsState(if (held || pressed) 1.15f else 1f, label = "thumb")
    val active = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.outlineVariant
    val sliderState = remember(valueRange) { SliderState(value, 0, valueRange) }
    // Follow the caller's value (for example after Reset) while the thumb is not being dragged.
    SideEffect { if (!held && sliderState.value != value) sliderState.value = value }
    Slider(state = sliderState, onValueChange = onValueChange, modifier = modifier, onValueChangeFinished = onValueChangeFinished, interactionSource = interaction,
        thumb = {
            Box(Modifier.size(TrailSize.sliderThumb).graphicsLayer { scaleX = grow; scaleY = grow }
                .shadow(TrailElevation.thumb, CircleShape).background(active, CircleShape).border(TrailStroke.hairline, inactive, CircleShape))
        },
        track = { sliderState: SliderState ->
            Canvas(Modifier.fillMaxWidth().height(TrailSpace.xs)) {
                val span = sliderState.trackRange.endInclusive - sliderState.trackRange.start
                val fraction = if (span > 0f) ((sliderState.value - sliderState.trackRange.start) / span).coerceIn(0f, 1f) else 0f
                val radius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                drawRoundRect(inactive, cornerRadius = radius)
                drawRoundRect(active, size = androidx.compose.ui.geometry.Size(size.width * fraction, size.height), cornerRadius = radius)
            }
        })
}
