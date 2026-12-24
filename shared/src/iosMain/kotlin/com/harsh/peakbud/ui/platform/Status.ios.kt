package com.harsh.peakbud.ui.platform

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.platform.NativeNotice
import com.harsh.peakbud.platform.NativeNoticeCard
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * A quiet floating card: small icon, the message (with an optional second line), one text action and close. Errors are
 * told apart by a red icon only, not a red slab.
 */
@Composable
internal actual fun NoticeCard(title: String, detail: String?, icon: DrawableResource, error: Boolean, actions: List<NoticeAction>, onClose: (() -> Unit)?) {
    val strings = rememberTrailStrings()
    // The last action is the main one.
    val main = actions.lastOrNull()
    val second = actions.dropLast(1).lastOrNull()
    if (NativeNoticeCard(NativeNotice(title, detail, main?.label, second?.label, onClose?.let { strings(Str.dismiss) }), Modifier.widthIn(max = 480.dp),
            onAction = { main?.takeIf { it.enabled }?.onClick?.invoke() }, onSecond = { second?.onClick?.invoke() }, onClose = { onClose?.invoke() })) return
    val colors = MaterialTheme.colorScheme
    // Light: a white card over the sky. Dark: a step lighter than the night sky, so it reads as a card.
    val dark = colors.background.luminance() < .5f
    Surface(Modifier.widthIn(max = TrailSize.noticeWidth * 1.4f).fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = if (dark) colors.surfaceContainerHighest else colors.surface, contentColor = colors.onSurface, shadowElevation = TrailSpace.xs) {
        Row(Modifier.padding(start = TrailSpace.lg, top = TrailSpace.xs, bottom = TrailSpace.xs, end = TrailSpace.xxs),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Icon(painterResource(icon), null, Modifier.size(TrailSize.iconMedium), tint = if (error) colors.error else colors.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(start = TrailSpace.xs, top = TrailSpace.sm, bottom = TrailSpace.sm)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
            }
            actions.forEach { TextButton(onClick = it.onClick, enabled = it.enabled) { Text(it.label) } }
            onClose?.let { close ->
                IconButton(onClick = close) { Icon(painterResource(Res.drawable.ic_close), strings(Str.dismiss), Modifier.size(TrailSize.iconMedium), tint = colors.onSurfaceVariant) }
            }
        }
    }
}

@Composable
internal actual fun SceneBusy(size: Dp, color: Color) =
    CircularProgressIndicator(Modifier.size(size), color = color.takeOrElse { ProgressIndicatorDefaults.circularColor }, strokeWidth = if (size < 40.dp) 2.dp else ProgressIndicatorDefaults.CircularStrokeWidth)

@Composable
internal actual fun ProgressLine(fraction: Float?, modifier: Modifier) {
    val line = modifier.fillMaxWidth().height(3.dp)
    val track = MaterialTheme.colorScheme.outlineVariant
    if (fraction == null) LinearProgressIndicator(line, trackColor = track, strokeCap = StrokeCap.Butt, gapSize = 0.dp)
    else {
        val shown by animateFloatAsState(fraction, label = "download")
        LinearProgressIndicator({ shown }, line, trackColor = track, strokeCap = StrokeCap.Butt, gapSize = 0.dp, drawStopIndicator = {})
    }
}

@Composable
internal actual fun NudgeButton(left: Boolean, onClick: () -> Unit) {
    val strings = rememberTrailStrings()
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(TrailSize.touchTarget)) {
        Text(strings(if (left) Str.nudge_left else Str.nudge_right), style = MaterialTheme.typography.labelLarge)
    }
}
