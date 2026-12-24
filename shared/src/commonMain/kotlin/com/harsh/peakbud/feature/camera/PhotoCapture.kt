package com.harsh.peakbud.feature.camera

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.shareDetails
import com.harsh.peakbud.platform.LocalPlatformServices
import com.harsh.peakbud.platform.currentTimeMillis
import com.harsh.peakbud.platform.softwareCopy
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.CanvasText
import com.harsh.peakbud.ui.theme.TrailCameraColors
import com.harsh.peakbud.ui.theme.TrailSpace
import com.harsh.peakbud.ui.theme.peakLabelTypography
import com.harsh.peakbud.resources.Res
import com.harsh.peakbud.resources.ic_image
import com.harsh.peakbud.resources.ic_logo_mark
import com.harsh.peakbud.resources.ic_share
import com.harsh.peakbud.feature.share.ShareBrand
import com.harsh.peakbud.feature.share.brandWidth
import com.harsh.peakbud.feature.share.drawBrand
import com.harsh.peakbud.feature.share.shareUnit
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import kotlinx.coroutines.launch

/**
 * A labelled photo from the camera view: the frame on screen, the peak names over it, and a short footer (place,
 * height, date). The platform preview supplies [grabFrame]; [CameraPanel] records its labels into [labels].
 */
class PhotoCapture internal constructor(internal val labels: GraphicsLayer) {
    /** The camera frame as shown on screen, at view size; set by the platform preview while it streams. */
    internal var grabFrame: (suspend () -> ImageBitmap?)? by mutableStateOf(null)
    /** Whether the labels on screen are live (no notice in their place), so the photo carries them. */
    internal var labelsShown by mutableStateOf(false)
    /** Bumped on every shot, so the view flashes. */
    internal var shots by mutableStateOf(0)
    var last by mutableStateOf<Photo?>(null)
        internal set
    var busy by mutableStateOf(false)
        internal set
    val ready: Boolean get() = grabFrame != null

    /** A finished photo, and whether it reached the phone's gallery. */
    class Photo(val image: ImageBitmap, val saved: Boolean, val caption: String)
}

@Composable
fun rememberPhotoCapture(): PhotoCapture {
    val layer = rememberGraphicsLayer()
    return remember(layer) { PhotoCapture(layer) }
}

/** The footer's two lines: where (with height) and when. */
internal fun photoFooter(state: PanoramaState, strings: TrailStrings, date: String): Pair<String, String> =
    shareDetails(state, strings, date)

/**
 * Draws the photo: camera [frame] filling the view, then [labels] (already at view size), then a soft dark fade at the
 * bottom carrying [footer] and the app's logo and name, so it reads on snow and sky alike.
 */
internal fun composePhoto(frame: ImageBitmap, labels: ImageBitmap?, footer: Pair<String, String>, brand: ShareBrand,
                          text: CanvasText, density: Density): ImageBitmap {
    val width = frame.width; val height = frame.height
    val out = ImageBitmap(width, height)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(out), Size(width.toFloat(), height.toFloat())) {
        drawImage(frame)
        labels?.let { drawImage(it, dstSize = IntSize(width, height), srcSize = IntSize(it.width, it.height), srcOffset = IntOffset.Zero, dstOffset = IntOffset.Zero) }
        val unit = shareUnit(width, height)
        val big = unit * 3.6f; val small = unit * 2.8f; val pad = unit * 4f
        val band = big + small + unit * 12f
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .55f)), startY = height - band, endY = height.toFloat()),
            topLeft = Offset(0f, height - band), size = Size(width.toFloat(), band))
        val shadow = Shadow(Color.Black.copy(alpha = .6f), Offset(0f, unit * .2f), unit * .8f)
        val room = width - pad * 3 - brandWidth(brand, text, unit)
        val bigMetrics = text.metrics(big); val smallMetrics = text.metrics(small)
        val secondBaseline = height - pad
        val firstBaseline = secondBaseline - smallMetrics.descent + smallMetrics.ascent - unit * .8f - bigMetrics.descent
        text.draw(this, text.ellipsize(footer.first, big, room), pad, firstBaseline, big, Color.White, shadow = shadow)
        text.draw(this, text.ellipsize(footer.second, small, room), pad, secondBaseline, small, Color.White.copy(alpha = .85f), shadow = shadow)
        // Centred on the two lines beside it.
        drawBrand(brand, text, width - pad, (firstBaseline + bigMetrics.ascent + secondBaseline + smallMetrics.descent) / 2, unit, shadow)
    }
    return out
}

/**
 * The shutter, with opening a photo ([onOpenPhoto]) and the last photo on one side and "take and share" on the other. The shutter saves the photo to the
 * gallery and then offers Share for a few seconds; "take and share" opens the share sheet straight away (without
 * saving). Tapping the last photo shares it again. Disabled until the camera is streaming. [vertical]: stacked for a
 * landscape screen's end edge, the note to the start side, so the shutter never moves.
 */
@Composable
fun CameraShutter(capture: PhotoCapture, state: PanoramaState, modifier: Modifier = Modifier, vertical: Boolean = false, onOpenPhoto: (() -> Unit)? = null) {
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    val density = LocalDensity.current
    val type = peakLabelTypography()
    val brand = ShareBrand(strings(Str.app_name), painterResource(Res.drawable.ic_logo_mark))
    val scope = rememberCoroutineScope()
    // The note after a shot; [offerShare] adds a Share button to it. A new shot restarts its timer.
    var note by remember { mutableStateOf<String?>(null) }
    var offerShare by remember { mutableStateOf(false) }
    LaunchedEffect(note, capture.shots) { if (note != null) { delay(if (offerShare) 4_000 else 2_500); note = null; offerShare = false } }
    fun share(photo: PhotoCapture.Photo) {
        note = null; offerShare = false
        Telemetry.event("photo_shared")
        scope.launch { runCatching { platform.sharePhoto(photo.image, photo.caption) }.onFailure { Telemetry.error("share photo", it) } }
    }
    fun shoot(shareNow: Boolean) {
        val grab = capture.grabFrame ?: return
        if (capture.busy) return
        capture.busy = true
        capture.shots++
        scope.launch {
            try {
                val frame = grab()?.let(::softwareCopy) ?: run { note = strings(Str.photo_failed); offerShare = false; return@launch }
                val labels = if (capture.labelsShown) runCatching { softwareCopy(capture.labels.toImageBitmap()) }.getOrNull() else null
                val now = currentTimeMillis()
                val footer = photoFooter(state, strings, strings(Str.photo_when, platform.formatDate(now), platform.formatTime(now)))
                val photo = composePhoto(frame, labels, footer, brand, type.text, density)
                val saved = !shareNow && runCatching { platform.savePhoto(photo) }.onFailure { Telemetry.error("save photo", it) }.getOrDefault(false)
                val taken = PhotoCapture.Photo(photo, saved, listOf(strings(Str.app_name), footer.first).joinToString(" · "))
                capture.last = taken
                Telemetry.event("photo_taken", "saved" to saved.toString(), "labels" to (labels != null).toString(), "share" to shareNow.toString())
                if (shareNow) share(taken)
                else { note = strings(if (saved) Str.photo_saved else Str.photo_not_saved); offerShare = true }
            } catch (error: Exception) {
                Telemetry.error("take photo", error)
                note = strings(Str.photo_failed); offerShare = false
            } finally {
                capture.busy = false
            }
        }
    }
    val noteChip = @Composable {
        AnimatedVisibility(note != null, enter = fadeIn(), exit = fadeOut()) {
            Surface(shape = CircleShape, color = TrailCameraColors.scrim, contentColor = Color.White) {
                Row(Modifier.padding(start = TrailSpace.md, end = if (offerShare) TrailSpace.xs else TrailSpace.md).heightIn(min = 36.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                    Text(note.orEmpty(), style = MaterialTheme.typography.labelMedium)
                    val last = capture.last
                    if (offerShare && last != null) Surface(onClick = { share(last) }, shape = CircleShape, color = Color.White, contentColor = Color.Black) {
                        Row(Modifier.padding(horizontal = TrailSpace.md, vertical = TrailSpace.xs), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
                            Icon(painterResource(Res.drawable.ic_share), null, Modifier.size(16.dp))
                            Text(strings(Str.share_now), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
    val side = 48.dp
    // Opens a photo already on the phone to name its peaks. The last photo taken sits just outside it (tap to share it
    // again), without a place of its own, so the shutter never moves.
    val lastPhoto = @Composable {
        Box(Modifier.size(side), contentAlignment = Alignment.Center) {
            if (onOpenPhoto != null) Surface(onClick = onOpenPhoto, shape = CircleShape, color = TrailCameraColors.scrim, contentColor = Color.White,
                modifier = Modifier.size(side)) {
                Box(contentAlignment = Alignment.Center) { Icon(painterResource(Res.drawable.ic_image), strings(Str.photo_names), Modifier.size(22.dp)) }
            }
            capture.last?.let { photo ->
                Image(photo.image, strings(Str.share_photo), Modifier.offset(x = if (onOpenPhoto == null) 0.dp else -(side + TrailSpace.sm)).size(44.dp).clip(RoundedCornerShape(10.dp))
                    .border(2.dp, Color.White, RoundedCornerShape(10.dp)).clickable { share(photo) }, contentScale = ContentScale.Crop)
            }
        }
    }
    val ready = capture.ready && !capture.busy
    val shareShot = @Composable {
        Surface(onClick = { shoot(shareNow = true) }, enabled = ready, shape = CircleShape, color = TrailCameraColors.scrim,
            contentColor = Color.White.copy(alpha = if (ready) 1f else .4f), modifier = Modifier.size(side)) {
            Box(contentAlignment = Alignment.Center) { Icon(painterResource(Res.drawable.ic_share), strings(Str.take_and_share), Modifier.size(22.dp)) }
        }
    }
    val shutter = @Composable { ShutterButton(enabled = ready, label = strings(Str.take_photo)) { shoot(shareNow = false) } }
    if (vertical) Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
        noteChip()
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(TrailSpace.xl)) {
            shareShot(); shutter(); lastPhoto()
        }
    } else Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
        noteChip()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.xl)) {
            lastPhoto(); shutter(); shareShot()
        }
    }
}

/** Round white shutter in a ring, as in camera apps. */
@Composable
private fun ShutterButton(enabled: Boolean, label: String, onClick: () -> Unit) {
    val outer = 68.dp; val inner = 54.dp
    Box(Modifier.size(outer).semantics { contentDescription = label }.clip(CircleShape).border(3.dp, Color.White.copy(alpha = if (enabled) 1f else .4f), CircleShape)
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(inner).background(Color.White.copy(alpha = if (enabled) 1f else .4f), CircleShape))
    }
}

/** A quick white flash over the camera view for each shot. */
@Composable
internal fun ShutterFlash(capture: PhotoCapture, modifier: Modifier) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(capture.shots) {
        if (capture.shots == 0) return@LaunchedEffect
        alpha.snapTo(.7f); alpha.animateTo(0f, tween(300))
    }
    if (alpha.value > 0f) Box(modifier.background(Color.White.copy(alpha = alpha.value)))
}

/** Records the labels drawn on screen into [PhotoCapture.labels] as well. */
internal fun Modifier.recordLabels(capture: PhotoCapture?): Modifier = if (capture == null) this
    else drawWithContent { capture.labels.record { this@drawWithContent.drawContent() }; drawLayer(capture.labels) }
