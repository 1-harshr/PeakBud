package com.harsh.peakbud.feature.photo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.data.regions.DownloadArea
import com.harsh.peakbud.feature.camera.PhotoCapture
import com.harsh.peakbud.feature.camera.composePhoto
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.PanoramaViewModel
import com.harsh.peakbud.feature.panorama.SpotPicker
import com.harsh.peakbud.feature.panorama.coveringAreas
import com.harsh.peakbud.feature.panorama.height
import com.harsh.peakbud.feature.panorama.storageSize
import com.harsh.peakbud.feature.share.ShareBrand
import com.harsh.peakbud.platform.LocalPlatformServices
import com.harsh.peakbud.platform.fullScreenDialogProperties
import com.harsh.peakbud.platform.rememberPhotoPicker
import com.harsh.peakbud.platform.rememberPhotoPlaceAccess
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.resources.Res
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.rememberTrailStrings
import com.harsh.peakbud.ui.theme.TrailSpace
import com.harsh.peakbud.ui.theme.TrailSystemBars
import com.harsh.peakbud.ui.theme.rememberCanvasText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource

/**
 * A photo from the phone with peak names on it: they are placed from what the photo says about itself, then dragged onto
 * the ridge if they are off, and saved or shared as a new picture. Shows itself while a photo is open.
 */
@Composable
internal fun PhotoLabelHost(state: PanoramaState, model: PanoramaViewModel) {
    val session by model.photos.state.collectAsStateWithLifecycle()
    session?.let { PhotoLabelScreen(it, state, model) }
}

@Composable
private fun PhotoLabelScreen(session: PhotoLabelState, state: PanoramaState, model: PanoramaViewModel) {
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    val density = LocalDensity.current
    val text = rememberCanvasText()
    val brand = ShareBrand(strings(Str.app_name), painterResource(Res.drawable.ic_logo_mark))
    val scope = rememberCoroutineScope()
    val pick = rememberPhotoPicker(model.photos::open)
    val latest by rememberUpdatedState(session)
    var choosing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(note) { if (note != null) { delay(3_000); note = null } }

    /** The photo with its names and footer, as a new picture; the original file is never written. */
    fun finish(use: suspend (PhotoCapture.Photo) -> Unit) {
        val s = latest
        val photo = s.photo ?: return; val scene = s.scene ?: return; val aim = s.aim ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val place = listOfNotNull(s.pack?.name, height(scene.observer.groundHeightM, state, strings)).joinToString(" · ")
                val taken = PhotoLabeler.epochMs(s.facts)?.let { strings(Str.photo_when, platform.formatDate(it), platform.formatTime(it)) }.orEmpty()
                val picture = withContext(Dispatchers.Default) {
                    composePhoto(photo, photoLabelLayer(photo.width, photo.height, scene, aim, s.hidden, state, strings, text), place to taken, brand, text, density)
                }
                use(PhotoCapture.Photo(picture, false, listOf(brand.name, place).joinToString(" · ")))
            } catch (error: Exception) {
                Telemetry.error("finish photo", error)
                note = strings(Str.photo_not_saved)
            } finally { busy = false }
        }
    }

    Dialog(onDismissRequest = model.photos::close, properties = fullScreenDialogProperties()) {
        Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            TrailSystemBars(false)
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = TrailSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = model.photos::close) { Icon(painterResource(Res.drawable.ic_close), strings(Str.close)) }
                    Text(strings(Str.photo_names_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (session.photo != null) IconButton(onClick = pick) { Icon(painterResource(Res.drawable.ic_image), strings(Str.photo_try_another)) }
                    if (session.step == PhotoStep.READY) {
                        IconButton(enabled = !busy, onClick = { finish { photo -> Telemetry.event("photo_label_shared"); platform.sharePhoto(photo.image, photo.caption) } }) {
                            Icon(painterResource(Res.drawable.ic_share), strings(Str.share_photo)) }
                        TextButton(enabled = !busy, onClick = { finish { photo ->
                            val saved = platform.savePhoto(photo.image)
                            Telemetry.event("photo_label_saved", "saved" to saved.toString())
                            note = strings(if (saved) Str.photo_saved else Str.photo_not_saved)
                        } }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text(strings(Str.photo_save)) }
                    }
                }
                var shown by remember { mutableStateOf(IntSize.Zero) }
                // The black space around a small photo takes the fingers too: a pinch needs the room.
                Box(Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
                    // The first clear movement decides between turning and moving, so a drag never tilts the names by accident.
                    detectTransformGestures(panZoomLock = true) { _, pan, zoom, rotation ->
                        if (latest.step == PhotoStep.READY && shown.width > 0 && (pan != Offset.Zero || zoom != 1f || rotation != 0f)) model.photos.adjust { aim ->
                            aim.dragged(pan.x.toDouble(), pan.y.toDouble(), shown.width.toDouble(), shown.height.toDouble())
                                .zoomed(zoom.toDouble()).turned(rotation.toDouble())
                        }
                    }
                }, contentAlignment = Alignment.Center) {
                    // Written while drawing and read on a tap: no recomposition needed.
                    val drawn = remember { arrayOf<List<Pair<Rect, PeakView>>>(emptyList()) }
                    session.photo?.let { photo ->
                        Box(Modifier.aspectRatio(photo.width.toFloat() / photo.height).onSizeChanged { shown = it }.clipToBounds()
                            .semantics { contentDescription = strings(Str.photo_adjust_description) }
                            .pointerInput(Unit) { detectTapGestures { at -> drawn[0].lastOrNull { it.first.contains(at) }?.let { model.photos.remove(it.second.peak.id) } } }) {
                            Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                            val scene = session.scene; val aim = session.aim
                            if (scene != null && aim != null) Canvas(Modifier.fillMaxSize()) {
                                drawn[0] = drawPhotoLabels(scene, aim, session.hidden, state, strings, text, guide = session.source != AimSource.SKYLINE)
                            }
                        }
                    }
                    if (session.step == PhotoStep.OPENING) CircularProgressIndicator(color = Color.White)
                }
                Footer(session, state, model, note, onPick = pick, onChoose = { choosing = true })
            }
        }
        if (choosing) SpotPicker(state, model, onDismiss = { choosing = false }, onShowPeak = null, onPick = { choosing = false; model.photos.place(it) })
    }
}

/** One line under the photo: how sure the names are, or the one thing needed next with its button. */
@Composable
private fun Footer(session: PhotoLabelState, state: PanoramaState, model: PanoramaViewModel, note: String?, onPick: () -> Unit, onChoose: () -> Unit) {
    val strings = rememberTrailStrings()
    val point = session.point
    val download = if (session.step == PhotoStep.NEEDS_TERRAIN && point != null) downloadFor(point, state, model) else null
    val importing = state.importing.takeIf { session.step == PhotoStep.NEEDS_TERRAIN }
    val line = note ?: importing ?: when (session.step) {
        PhotoStep.OPENING -> strings(Str.photo_opening)
        PhotoStep.WORKING -> strings(Str.photo_working)
        PhotoStep.UNREADABLE -> strings(Str.photo_unreadable)
        PhotoStep.FAILED -> strings(Str.photo_view_failed)
        PhotoStep.NEEDS_SPOT -> strings(if (session.placeHidden) Str.photo_place_hidden else Str.photo_no_place)
        PhotoStep.NEEDS_TERRAIN -> strings(if (download != null) Str.photo_needs_area else Str.photo_not_covered)
        PhotoStep.READY -> strings(when (session.source) {
            AimSource.SKYLINE -> Str.photo_aim_skyline
            AimSource.DIRECTION -> Str.photo_aim_direction
            AimSource.GUESS -> Str.photo_aim_guess
            AimSource.HAND -> Str.photo_aim_hand
        })
    }
    val askPlace = rememberPhotoPlaceAccess(model.photos::placeAccess)
    val action: Pair<String, () -> Unit>? = when (session.step) {
        PhotoStep.UNREADABLE -> strings(Str.photo_try_another) to onPick
        PhotoStep.NEEDS_SPOT, PhotoStep.FAILED -> strings(Str.photo_choose_place) to onChoose
        PhotoStep.NEEDS_TERRAIN -> download.takeIf { importing == null }
        else -> null
    }
    Column(Modifier.fillMaxWidth().padding(TrailSpace.lg).heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
        Text(line, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (session.step == PhotoStep.NEEDS_SPOT && session.placeHidden) Button(onClick = askPlace) { Text(strings(Str.photo_read_place)) }
        action?.let { (label, run) -> if (session.placeHidden && session.step == PhotoStep.NEEDS_SPOT)
            TextButton(onClick = run, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text(label) } else Button(onClick = run) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
    }
}

/** The download that covers the photo's place, as "Choose a spot" offers it: a ready-made area, else one around it. */
@Composable
private fun downloadFor(point: GeoPoint, state: PanoramaState, model: PanoramaViewModel): Pair<String, () -> Unit>? {
    val strings = rememberTrailStrings()
    val ready = remember(point, state.catalog, state.packs) { coveringAreas(point, state).firstOrNull() }
    val name = strings(Str.photo_area_name)
    val around = remember(point) { runCatching { DownloadArea.plan(point, name) }.getOrNull() }
    return when {
        ready != null -> strings(Str.picker_download_named, ready.name, storageSize(ready.downloadBytes, strings)) to { model.downloadRegion(ready) }
        around != null -> strings(Str.picker_download_size, storageSize(around.installedBytes, strings)) to { model.downloadArea(around) }
        else -> null
    }
}
