package com.harsh.peakbud.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.PanoramaViewModel
import com.harsh.peakbud.feature.panorama.Toast
import com.harsh.peakbud.resources.Res
import com.harsh.peakbud.resources.ic_check_circle
import com.harsh.peakbud.resources.ic_download
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource

/** What the pill shows: a passing toast, or (once the toast has gone) a small sign that a download is running. */
private sealed interface Pill {
    data class Passing(val toast: Toast) : Pill
    data object Downloading : Pill
}

/**
 * The one place for passing news, at the top centre of the screen (or just above the bottom notice, [fromTop] false): a toast ([PanoramaState.toast]) that clears itself
 * after [Toast.SHOWN_MS], and between toasts a small "downloading" pill while a download runs. Tapping that pill
 * opens [onDownloads], where the progress and Cancel are. Long-lived conditions with actions stay notices elsewhere.
 */
@Composable
fun StatusPill(state: PanoramaState, model: PanoramaViewModel, onDownloads: (() -> Unit)?, modifier: Modifier = Modifier, fromTop: Boolean = true) {
    val toast = state.toast
    LaunchedEffect(toast?.id) {
        val shown = toast ?: return@LaunchedEffect
        delay(Toast.SHOWN_MS)
        model.clearToast(shown.id)
    }
    val pill: Pill? = when {
        toast != null -> Pill.Passing(toast)
        // Where the progress isn't already on screen ([onDownloads] null on the downloads page itself).
        state.importing != null && onDownloads != null -> Pill.Downloading
        else -> null
    }
    AnimatedContent(pill, modifier, contentKey = { (it as? Pill.Passing)?.toast?.id ?: it?.let { "downloading" } },
        contentAlignment = if (fromTop) Alignment.TopCenter else Alignment.BottomCenter,
        transitionSpec = {
            val edge = if (fromTop) -1 else 1
            (fadeIn() + slideInVertically { edge * it / 2 }) togetherWith (fadeOut() + slideOutVertically { edge * it / 2 })
        },
        label = "status pill") { current ->
        when (current) {
            is Pill.Passing -> ToastPill(current.toast)
            Pill.Downloading -> DownloadingPill(onDownloads)
            null -> {}
        }
    }
}

/** Dark-on-light (or light-on-dark) like a system toast, so it reads over the sky, the camera and lists alike. */
@Composable
private fun ToastPill(toast: Toast) {
    Surface(Modifier.widthIn(max = 420.dp).semantics { liveRegion = LiveRegionMode.Polite }, shape = CircleShape,
        color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface, shadowElevation = 4.dp) {
        Row(Modifier.heightIn(min = 40.dp).padding(start = 12.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(if (toast.done) Res.drawable.ic_check_circle else Res.drawable.ic_download), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.inversePrimary)
            Text(toast.text, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A spinner and one word; the detail (stage, Cancel) is on the areas page. */
@Composable
private fun DownloadingPill(onDownloads: (() -> Unit)?) {
    val strings = rememberTrailStrings()
    val description = strings(Str.download_progress_open)
    Surface(Modifier.semantics { contentDescription = description }.then(if (onDownloads != null) Modifier.clickable(onClick = onDownloads) else Modifier),
        shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 2.dp) {
        Row(Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Text(strings(Str.downloading_short), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}
