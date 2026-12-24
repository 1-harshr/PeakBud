package com.harsh.peakbud.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.PanoramaViewModel
import com.harsh.peakbud.feature.panorama.StopReason
import com.harsh.peakbud.feature.panorama.Toast
import com.harsh.peakbud.resources.Res
import com.harsh.peakbud.resources.ic_check_circle
import com.harsh.peakbud.resources.ic_close
import com.harsh.peakbud.resources.ic_download
import com.harsh.peakbud.resources.ic_info
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private enum class DownloadStage { RUNNING, STOPPED, NEWS }

/**
 * A download from start to end, in one place at the top of the screen: its name, how far it is and a way to cancel;
 * if it stops, why and Resume; and when it is done, a short "ready" before the bar folds away. Tapping it opens
 * [onOpen], the downloads list. Nothing about downloads appears at the bottom.
 */
@Composable
fun DownloadBar(state: PanoramaState, model: PanoramaViewModel, onOpen: (() -> Unit)?, modifier: Modifier = Modifier) {
    val toast = state.toast
    LaunchedEffect(toast?.id) {
        val shown = toast ?: return@LaunchedEffect
        delay(Toast.SHOWN_MS)
        model.clearToast(shown.id)
    }
    val stage = when {
        toast != null -> DownloadStage.NEWS
        state.importing != null -> DownloadStage.RUNNING
        state.interrupted != null -> DownloadStage.STOPPED
        else -> null
    }
    AnimatedContent(stage, modifier, contentAlignment = Alignment.TopCenter, transitionSpec = {
        (fadeIn() + expandVertically()) togetherWith (fadeOut() + shrinkVertically()) using SizeTransform(clip = false)
    }, label = "download bar") { current ->
        when (current) {
            DownloadStage.RUNNING -> Running(state, model, onOpen)
            DownloadStage.STOPPED -> Stopped(state, model)
            DownloadStage.NEWS -> News(state)
            null -> Box(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Running(state: PanoramaState, model: PanoramaViewModel, onOpen: (() -> Unit)?) {
    val strings = rememberTrailStrings()
    // Empty while the bar fades out after the download has ended.
    val text = state.importing.orEmpty()
    Bar(Res.drawable.ic_download, text, onOpen = onOpen, openLabel = strings(Str.download_open), line = { DownloadLine(state) }) {
        state.importPercent?.let { Text(strings(Str.percent, it), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        CloseButton(strings(Str.download_cancel), enabled = !state.cancelling, onClick = model::cancelImport)
    }
}

@Composable
private fun Stopped(state: PanoramaState, model: PanoramaViewModel) {
    val strings = rememberTrailStrings()
    val stopped = state.interrupted
    Bar(Res.drawable.ic_info, stopped?.let { strings(Str.download_stopped, it.download.name) }.orEmpty(), stopped?.let {
        strings(when (it.reason) {
            StopReason.CLOSED -> Str.download_stopped_closed
            StopReason.BACKGROUND -> Str.download_stopped_background
            StopReason.CONNECTION -> Str.download_stopped_connection
            StopReason.OTHER -> Str.download_stopped_other
        })
    }, announce = true) {
        TextButton(onClick = model::retryInterrupted, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(strings(Str.resume)) }
        CloseButton(strings(Str.dismiss), onClick = model::dismissInterrupted)
    }
}

@Composable
private fun News(state: PanoramaState) {
    Bar(if (state.toast?.done != false) Res.drawable.ic_check_circle else Res.drawable.ic_info, state.toast?.text.orEmpty(), announce = true, tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun CloseButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { Icon(painterResource(Res.drawable.ic_close), label, Modifier.size(18.dp)) }
}

/** One quiet card the width of the content: an icon, a line of text (and a second), what can be done, and the progress along its foot. */
@Composable
private fun Bar(icon: DrawableResource, text: String, detail: String? = null, onOpen: (() -> Unit)? = null, openLabel: String? = null, announce: Boolean = false,
                tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, line: (@Composable () -> Unit)? = null, end: @Composable () -> Unit = {}) {
    Surface(Modifier.fillMaxWidth().then(if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.then(if (onOpen != null) Modifier.clickable(onClickLabel = openLabel, onClick = onOpen) else Modifier)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(text, style = MaterialTheme.typography.labelLarge, maxLines = if (detail == null) 2 else 1, overflow = TextOverflow.Ellipsis)
                    detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
                end()
            }
            line?.invoke()
        }
    }
}

/** The progress itself: filled as far as the download is, or moving while that can't be said. */
@Composable
internal fun DownloadLine(state: PanoramaState, modifier: Modifier = Modifier) {
    val percent = state.importPercent
    val line = modifier.fillMaxWidth().height(3.dp)
    val track = MaterialTheme.colorScheme.outlineVariant
    if (percent == null) LinearProgressIndicator(line, trackColor = track, strokeCap = StrokeCap.Butt, gapSize = 0.dp)
    else {
        val shown by animateFloatAsState(percent / 100f, label = "download")
        LinearProgressIndicator({ shown }, line, trackColor = track, strokeCap = StrokeCap.Butt, gapSize = 0.dp, drawStopIndicator = {})
    }
}
