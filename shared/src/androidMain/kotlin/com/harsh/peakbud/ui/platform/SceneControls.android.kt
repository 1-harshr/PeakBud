package com.harsh.peakbud.ui.platform

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.harsh.peakbud.ui.theme.TrailCameraColors
import com.harsh.peakbud.ui.theme.TrailSize
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** One floating toolbar at every size. The ways back to the phone stand out in the accent's container, since they show only when needed. */
@Composable
internal actual fun SceneControls(actions: List<SceneAction>, follow: List<SceneAction>, fullScreen: Boolean, wide: Boolean, modifier: Modifier) {
    if (actions.isEmpty() && follow.isEmpty()) return
    Toolbar(modifier) {
        actions.forEach { ToolbarButton(it) }
        // Kept while it leaves, so it can shrink away.
        val seen = remember { mutableStateOf(emptyMap<DrawableResource, SceneAction>()) }
        val known = seen.value + follow.associateBy { it.icon }
        if (known.keys != seen.value.keys) seen.value = known
        known.values.forEach { action ->
            key(action.icon) {
                AnimatedVisibility(follow.any { it.icon == action.icon }, enter = expandVertically(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                    exit = shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut(MaterialTheme.motionScheme.fastEffectsSpec())) {
                    FilledIconButton(onClick = action.onClick, shapes = IconButtonDefaults.shapes(), colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
                        Icon(painterResource(action.icon), contentDescription = action.label)
                    }
                }
            }
        }
    }
}

@Composable
internal actual fun MapControls(actions: List<SceneAction>, modifier: Modifier) = Toolbar(modifier) { actions.forEach { ToolbarButton(it) } }

@Composable
private fun Toolbar(modifier: Modifier, content: @Composable () -> Unit) = VerticalFloatingToolbar(expanded = true, modifier = modifier,
    colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, toolbarContentColor = MaterialTheme.colorScheme.onSurface),
    expandedShadowElevation = FloatingToolbarDefaults.ContainerExpandedElevationWithFab) { content() }

@Composable
private fun ToolbarButton(action: SceneAction) = IconButton(onClick = action.onClick, shapes = IconButtonDefaults.shapes()) {
    Icon(painterResource(action.icon), contentDescription = action.label)
}

@Composable
internal actual fun CameraButton(icon: DrawableResource, description: String, modifier: Modifier, onClick: () -> Unit) {
    FilledIconButton(onClick = onClick, shapes = IconButtonDefaults.shapes(), modifier = modifier.size(TrailSize.touchTarget),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = TrailCameraColors.scrim, contentColor = Color.White)) {
        Icon(painterResource(icon), contentDescription = description)
    }
}
