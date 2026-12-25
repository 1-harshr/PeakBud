package com.harsh.peakbud.ui.platform

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.harsh.peakbud.platform.NativeGlassButton
import com.harsh.peakbud.ui.theme.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

@Composable
internal actual fun SceneControls(actions: List<SceneAction>, follow: List<SceneAction>, fullScreen: Boolean, wide: Boolean, modifier: Modifier) {
    val follows = @Composable { follow.forEach { MapButton(it.icon, it.label, active = false, onClick = it.onClick) } }
    if (fullScreen) Column(modifier, verticalArrangement = Arrangement.spacedBy(TrailSpace.sm), horizontalAlignment = Alignment.CenterHorizontally) {
        actions.forEach { MapButton(it.icon, it.label, active = false, small = true, onClick = it.onClick) }
        follows()
    }
    else Column(modifier, verticalArrangement = Arrangement.spacedBy(TrailSpace.sm), horizontalAlignment = Alignment.End) {
        val view = @Composable { actions.forEach { MapButton(it.icon, it.label, active = false, onClick = it.onClick) } }
        // Landscape has no height for four in a column: two rows instead.
        if (wide) {
            if (actions.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) { view() }
            Row(horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) { follows() }
        } else {
            view()
            follows()
        }
    }
}

@Composable
internal actual fun MapControls(actions: List<SceneAction>, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
        actions.forEach { action ->
            FilledTonalIconButton(onClick = action.onClick, modifier = Modifier.size(TrailSize.touchTarget)) { Icon(painterResource(action.icon), contentDescription = action.label) }
        }
    }
}

@Composable
internal actual fun CameraButton(icon: DrawableResource, description: String, modifier: Modifier, onClick: () -> Unit) {
    if (NativeGlassButton(icon, description, modifier, onClick)) return
    Surface(onClick = onClick, shape = CircleShape, color = TrailCameraColors.scrim, contentColor = Color.White, modifier = modifier.size(TrailSize.touchTarget)) {
        Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), contentDescription = description, Modifier.size(TrailSize.iconMedium)) }
    }
}

/** Round floating button in the style of map apps; its icon takes the accent colour when its mode is on. */
@Composable
private fun MapButton(icon: DrawableResource, description: String, active: Boolean, small: Boolean = false, onClick: () -> Unit) {
    if (NativeGlassButton(icon, description, onClick = onClick)) return
    // A small button draws a smaller disc but keeps the full 48 dp touch target around it.
    Box(Modifier.size(TrailSize.touchTarget), contentAlignment = Alignment.Center) {
        Surface(onClick = onClick, shape = CircleShape, shadowElevation = TrailSpace.xs,
            // On: the icon turns the accent colour on the same white disc, as map apps show "following".
            color = MaterialTheme.colorScheme.surface,
            contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(if (small) TrailSize.chip else TrailSize.touchTarget).semantics { contentDescription = description; if (!small) selected = active }) {
            Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(if (small) TrailSize.iconSmall else TrailSize.iconMedium)) }
        }
    }
}
