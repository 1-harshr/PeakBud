package com.harsh.peakbud.ui.platform

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.harsh.peakbud.platform.PlatformBackHandler
import com.harsh.peakbud.platform.fullScreenDialogProperties
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.simple.PageScaffold
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.TrailSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource

/** The page shrinks away from the edge the back gesture comes from, showing what it goes back to. */
@Composable
internal actual fun FullScreenPage(onBack: () -> Unit, content: @Composable () -> Unit) =
    Dialog(onDismissRequest = onBack, properties = fullScreenDialogProperties()) { ShrinkOnBack(Modifier, onBack, content) }

@Composable
internal actual fun PagePane(onBack: () -> Unit, content: @Composable () -> Unit) =
    ShrinkOnBack(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), onBack, content)

@Composable
private fun ShrinkOnBack(modifier: Modifier, onBack: () -> Unit, content: @Composable () -> Unit) {
    val back by rememberUpdatedState(onBack)
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var fromLeft by remember { mutableStateOf(true) }
    PredictiveBackHandler { events ->
        try {
            events.collect { fromLeft = it.swipeEdge == BackEventCompat.EDGE_LEFT; progress.snapTo(it.progress) }
            back()
        } catch (stopped: CancellationException) {
            scope.launch { progress.animateTo(0f) }
            throw stopped
        }
    }
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            // Material's full-screen back preview: down to 90 %, 8 dp from the far edge.
            val p = progress.value
            if (p > 0f) {
                scaleX = 1f - .1f * p; scaleY = scaleX
                translationX = (size.width * .05f - 8.dp.toPx()) * p * if (fromLeft) 1 else -1
                shape = RoundedCornerShape(32.dp * p); clip = true
            }
        }) { content() }
    }
}

@Composable
internal actual fun SettingsPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) = FullScreenPage(onBack) {
    PageScaffold(title, onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = TrailSpace.lg).padding(top = TrailSpace.xs, bottom = TrailSpace.xl),
            verticalArrangement = Arrangement.spacedBy(TrailSpace.sm), content = content)
    }
}

/** Upright: a bottom sheet. Sideways: a card at the end edge, so the view stays visible beside it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal actual fun PeakPanel(title: String, actions: List<PanelAction>, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (LocalWindowInfo.current.containerSize.let { it.width <= it.height }) {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
            PeakPanelContent(title, actions, Modifier.padding(horizontal = TrailSpace.xl).padding(bottom = TrailSpace.xl), Modifier, sideBySide = false, content)
        }
        return
    }
    PlatformBackHandler(enabled = true, onBack = onDismiss)
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(TrailSpace.md), contentAlignment = Alignment.CenterEnd) {
        Surface(Modifier.width(360.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp) {
            Box {
                PeakPanelContent(title, actions, Modifier.padding(TrailSpace.lg), Modifier.padding(end = 40.dp), sideBySide = LocalDensity.current.fontScale <= 1.3f, content)
                IconButton(onClick = onDismiss, shapes = IconButtonDefaults.shapes(), modifier = Modifier.align(Alignment.TopEnd).padding(TrailSpace.xs)) {
                    Icon(painterResource(Res.drawable.ic_close), contentDescription = rememberTrailStrings()(Str.dismiss))
                }
            }
        }
    }
}

@Composable
private fun PeakPanelContent(title: String, actions: List<PanelAction>, modifier: Modifier, titleModifier: Modifier, sideBySide: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    // Details that unfold below what fits are scrolled into view.
    var fits by remember { mutableIntStateOf(Int.MAX_VALUE) }
    LaunchedEffect(scroll.maxValue) {
        if (scroll.maxValue > fits) scroll.animateScrollTo(scroll.maxValue)
        else if (scroll.maxValue < Int.MAX_VALUE) fits = scroll.maxValue
    }
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(TrailSpace.sm)) {
        Text(title, titleModifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), Arrangement.spacedBy(TrailSpace.sm), content = content)
        Spacer(Modifier.height(TrailSpace.xs))
        if (sideBySide) Row(horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) { actions.forEach { ActionButton(it, main = it === actions.last(), Modifier.weight(1f)) } }
        else actions.asReversed().forEach { ActionButton(it, main = it === actions.last(), Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun ActionButton(action: PanelAction, main: Boolean, modifier: Modifier) =
    if (main) Button(onClick = action.onClick, shapes = ButtonDefaults.shapes(), modifier = modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = TrailSpace.md)) { Text(action.label) }
    else FilledTonalButton(onClick = action.onClick, shapes = ButtonDefaults.shapes(), modifier = modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = TrailSpace.md)) { Text(action.label) }
