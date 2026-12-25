package com.harsh.peakbud.ui.platform

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Material's snackbar, which has no icon; the actions go below the text when they would squeeze it. */
@Composable
internal actual fun NoticeCard(title: String, detail: String?, icon: DrawableResource, error: Boolean, actions: List<NoticeAction>, onClose: (() -> Unit)?) {
    val strings = rememberTrailStrings()
    Snackbar(Modifier.widthIn(max = 560.dp).semantics { liveRegion = LiveRegionMode.Polite },
        action = if (actions.isEmpty()) null else ({
            Row {
                actions.forEach {
                    TextButton(onClick = it.onClick, enabled = it.enabled, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionContentColor)) { Text(it.label) }
                }
            }
        }),
        dismissAction = onClose?.let { close -> { IconButton(onClick = close, shapes = IconButtonDefaults.shapes()) { Icon(painterResource(Res.drawable.ic_close), strings(Str.dismiss)) } } },
        actionOnNewLine = actions.size > 1 || actions.isNotEmpty() && LocalDensity.current.fontScale > 1.3f) {
        Column {
            Text(title, maxLines = 3, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** The only use of an API Material still calls experimental. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal actual fun SceneBusy(size: Dp, color: Color) =
    LoadingIndicator(Modifier.size(maxOf(size, 32.dp)), color = color.takeOrElse { MaterialTheme.colorScheme.primary })

@Composable
internal actual fun ProgressLine(fraction: Float?, modifier: Modifier) {
    val line = modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 8.dp)
    if (fraction == null) LinearWavyProgressIndicator(line)
    else {
        val shown by animateFloatAsState(fraction, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "download")
        LinearWavyProgressIndicator({ shown }, line)
    }
}

@Composable
internal actual fun NudgeButton(left: Boolean, onClick: () -> Unit) {
    val strings = rememberTrailStrings()
    FilledTonalIconButton(onClick = onClick, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(48.dp)) {
        Icon(painterResource(Res.drawable.ic_chevron_right), strings(if (left) Str.nudge_left_label else Str.nudge_right_label), Modifier.graphicsLayer { if (left) scaleX = -1f })
    }
}
