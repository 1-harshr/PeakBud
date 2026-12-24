package com.harsh.peakbud.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import org.jetbrains.compose.resources.DrawableResource

internal class NoticeAction(val label: String, val enabled: Boolean, val onClick: () -> Unit)

/** The one short message floating over the screen, with what can be done about it; the last action is the main one. */
@Composable
internal expect fun NoticeCard(title: String, detail: String?, icon: DrawableResource, error: Boolean, actions: List<NoticeAction>, onClose: (() -> Unit)?)

/** Beside the words that say what the view is waiting for; [size] fits the text on iOS. */
@Composable
internal expect fun SceneBusy(size: Dp, color: Color = Color.Unspecified)

/** Filled to [fraction], or moving while that can't be said. */
@Composable
internal expect fun ProgressLine(fraction: Float?, modifier: Modifier)

/** Shifts the camera's labels by one degree. */
@Composable
internal expect fun NudgeButton(left: Boolean, onClick: () -> Unit)
