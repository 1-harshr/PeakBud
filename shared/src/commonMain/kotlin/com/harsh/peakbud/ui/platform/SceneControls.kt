package com.harsh.peakbud.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.DrawableResource

/** A button over the view. */
internal class SceneAction(val icon: DrawableResource, val label: String, val onClick: () -> Unit)

/** Classic's buttons over the drawn view, in its bottom corner: [actions], then [follow], the ways back to following the phone. */
@Composable
internal expect fun SceneControls(actions: List<SceneAction>, follow: List<SceneAction>, fullScreen: Boolean, wide: Boolean, modifier: Modifier)

/** The coverage map's zoom and recentre buttons. */
@Composable
internal expect fun MapControls(actions: List<SceneAction>, modifier: Modifier)

/** One button over the camera picture. */
@Composable
internal expect fun CameraButton(icon: DrawableResource, description: String, modifier: Modifier = Modifier, onClick: () -> Unit)
