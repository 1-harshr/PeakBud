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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harsh.peakbud.platform.NativeCover
import com.harsh.peakbud.core.photo.PhotoAim
import com.harsh.peakbud.data.online.OnlineView
import com.harsh.peakbud.feature.camera.PhotoCapture
import com.harsh.peakbud.feature.camera.composePhoto
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.PanoramaViewModel
import com.harsh.peakbud.feature.panorama.SpotPicker
import com.harsh.peakbud.feature.panorama.height
import com.harsh.peakbud.feature.share.ShareBrand
import com.harsh.peakbud.platform.IncomingLinks
import com.harsh.peakbud.platform.LocalPlatformServices
import com.harsh.peakbud.platform.PhotoPlaceAccess
import com.harsh.peakbud.platform.fullScreenDialogProperties
import com.harsh.peakbud.platform.rememberPhotoPicker
import com.harsh.peakbud.platform.rememberPhotoPlaceAccess
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.resources.Res
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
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
    // A place sent from another app while the photo needs one is where it was taken: it fills "Where was it taken?".
    var sent by remember { mutableStateOf<String?>(null) }
    val asking = choosing || session.step == PhotoStep.NEEDS_SPOT
    val incoming by IncomingLinks.pending.collectAsStateWithLifecycle()
    DisposableEffect(asking) { IncomingLinks.photoAsks.value = asking; onDispose { IncomingLinks.photoAsks.value = false } }
    LaunchedEffect(incoming, asking) { if (asking) incoming?.let { sent = it; choosing = true; IncomingLinks.taken() } }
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
                val place = listOfNotNull(s.placeName, height(scene.observer.groundHeightM, state, strings)).joinToString(" · ")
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

    NativeCover(whole = true)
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
                            Icon(painterResource(com.harsh.peakbud.platform.shareIcon()), strings(Str.share_photo)) }
                        TextButton(enabled = !busy, onClick = { finish { photo ->
                            val saved = platform.savePhoto(photo.image)
                            Telemetry.event("photo_label_saved", "saved" to saved.toString())
                            note = strings(if (saved) Str.photo_saved else Str.photo_not_saved)
                        } }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text(strings(Str.photo_save)) }
                    }
                }
                var shown by remember { mutableStateOf(IntSize.Zero) }
                // Everything in view, then without the names taken off: with none left, the photo isn't short of peaks.
                val inView = remember(session.scene, session.aim, session.covered, shown, state.preferences, strings) {
                    val scene = session.scene; val aim = session.aim
                    if (scene == null || aim == null || shown == IntSize.Zero) null else photoPins(scene, aim, session.covered, shown.toSize(), state, strings)
                }
                val labels = remember(inView, session.removed, text) { photoLabels(inView.orEmpty().filter { it.item.peak.id !in session.removed }, shown.toSize(), text) }
                val drawn by rememberUpdatedState(labels)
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
                    session.photo?.let { photo ->
                        Box(Modifier.aspectRatio(photo.width.toFloat() / photo.height).onSizeChanged { shown = it }.clipToBounds()
                            .semantics {
                                contentDescription = strings(Str.photo_adjust_description)
                                if (session.step == PhotoStep.READY) customActions = moves(strings) { change -> model.photos.adjust { change(it, shown) } }
                            }
                            .pointerInput(Unit) { detectTapGestures { at -> drawn.lastOrNull { it.bounds.contains(at) }?.let { model.photos.remove(it.pin.item.peak.id) } } }) {
                            Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                            val scene = session.scene; val aim = session.aim
                            if (scene != null && aim != null) Canvas(Modifier.fillMaxSize()) {
                                drawPhotoLabels(labels, scene, aim.takeIf { session.source != AimSource.SKYLINE }, text)
                            }
                            // The names are only drawn; these stand over them for screen readers. Fingers go through to the photo.
                            for (label in labels) key(label.pin.item.peak.id) {
                                Box(Modifier.offset { label.bounds.topLeft.round() }.size(with(density) { label.bounds.size.toDpSize() }).semantics {
                                    contentDescription = listOfNotNull(label.pin.name, label.pin.height).joinToString(", ")
                                    onClick(strings(Str.photo_remove_name)) { model.photos.remove(label.pin.item.peak.id); true }
                                })
                            }
                        }
                    }
                    if (session.step == PhotoStep.OPENING) CircularProgressIndicator(color = Color.White)
                }
                Footer(session, model, note, noPeaks = inView?.isEmpty() == true, onPick = pick, onChoose = { choosing = true })
            }
        }
        if (choosing) SpotPicker(state, model, sent = sent, onDismiss = { choosing = false; sent = null }, onShowPeak = null, onPick = { choosing = false; sent = null; model.photos.place(it) })
    }
}

/** What dragging and pinching do, as actions a screen reader can offer: each moves the names by a twentieth of the photo. */
private fun moves(strings: TrailStrings, adjust: ((PhotoAim, IntSize) -> PhotoAim) -> Unit): List<CustomAccessibilityAction> {
    fun move(name: String, x: Int, y: Int) = CustomAccessibilityAction(name) {
        adjust { aim, size -> aim.dragged(x * size.width / 20.0, y * size.height / 20.0, size.width.toDouble(), size.height.toDouble()) }; true
    }
    fun zoom(name: String, factor: Double) = CustomAccessibilityAction(name) { adjust { aim, _ -> aim.zoomed(factor) }; true }
    return listOf(move(strings(Str.photo_move_left), -1, 0), move(strings(Str.photo_move_right), 1, 0), move(strings(Str.photo_move_up), 0, -1),
        move(strings(Str.photo_move_down), 0, 1), zoom(strings(Str.photo_spread), 1.05), zoom(strings(Str.photo_gather), 1 / 1.05))
}

/** One line under the photo: how sure the names are, or the one thing needed next with its button; then quiet ways to change things. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Footer(session: PhotoLabelState, model: PanoramaViewModel, note: String?, noPeaks: Boolean, onPick: () -> Unit, onChoose: () -> Unit) {
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    val namesFailed = session.step == PhotoStep.READY && (session.names == OnlineView.Names.MISSING || session.names == OnlineView.Names.SOME_MISSING)
    val working = session.step == PhotoStep.WORKING || session.step == PhotoStep.READY && session.names == OnlineView.Names.LOADING
    val line = note ?: if (working) strings(if (session.online) Str.photo_working_online else Str.photo_working) else when (session.step) {
        PhotoStep.OPENING -> strings(Str.photo_opening)
        PhotoStep.UNREADABLE -> strings(Str.photo_unreadable)
        PhotoStep.FAILED -> strings(Str.photo_view_failed)
        PhotoStep.NEEDS_SPOT -> strings(if (!session.placeHidden) Str.photo_no_place else if (session.placeAccess == null) Str.photo_place_hidden else Str.photo_place_refused)
        PhotoStep.OFFLINE -> strings(Str.online_unavailable)
        else -> strings(when (session.names) {
            OnlineView.Names.MISSING -> Str.online_names_missing
            OnlineView.Names.SOME_MISSING -> Str.online_some_names_missing
            else -> if (noPeaks) Str.photo_no_peaks else when (session.source) {
                AimSource.SKYLINE -> Str.photo_aim_skyline
                AimSource.DIRECTION -> Str.photo_aim_direction
                AimSource.GUESS -> Str.photo_aim_guess
                AimSource.HAND -> Str.photo_aim_hand
            }
        })
    }
    val askPlace = rememberPhotoPlaceAccess(model.photos::placeAccess)
    val askable = session.step == PhotoStep.NEEDS_SPOT && session.placeHidden
    val action: Pair<String, () -> Unit>? = when {
        askable -> if (session.placeAccess == PhotoPlaceAccess.BLOCKED) strings(Str.open_settings) to platform::openAppSettings else strings(Str.photo_read_place) to askPlace
        session.step == PhotoStep.UNREADABLE -> strings(Str.photo_try_another) to onPick
        session.step == PhotoStep.NEEDS_SPOT || session.step == PhotoStep.FAILED -> strings(Str.photo_choose_place) to onChoose
        session.step == PhotoStep.OFFLINE || namesFailed -> strings(Str.retry) to model.photos::retry
        else -> null
    }
    val quiet = buildList<Pair<String, () -> Unit>> {
        if (askable) add(strings(Str.photo_choose_place) to onChoose)
        if (session.step == PhotoStep.READY || session.step == PhotoStep.OFFLINE) add(strings(Str.photo_change_place) to onChoose)
        if (session.step == PhotoStep.READY && session.source == AimSource.HAND) add(strings(Str.reset) to model.photos::reset)
        if (session.step == PhotoStep.READY && session.removed.isNotEmpty()) add(strings(Str.undo) to model.photos::undoRemove)
    }
    val message = @Composable { modifier: Modifier ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm, Alignment.CenterHorizontally)) {
            if (working && note == null) CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
            Text(line, Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
    val buttons = @Composable {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm, Alignment.CenterHorizontally), itemVerticalAlignment = Alignment.CenterVertically) {
            action?.let { (label, run) -> Button(onClick = run) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
            for ((label, run) in quiet) TextButton(onClick = run, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text(label) }
        }
    }
    // Sideways there is width to spare and the photo needs the height.
    val wide = LocalWindowInfo.current.containerSize.let { it.width > it.height }
    if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = TrailSpace.lg, vertical = TrailSpace.sm).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TrailSpace.lg)) { message(Modifier.weight(1f)); if (action != null || quiet.isNotEmpty()) buttons() }
    else Column(Modifier.fillMaxWidth().padding(start = TrailSpace.lg, end = TrailSpace.lg, top = TrailSpace.lg, bottom = TrailSpace.sm).heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TrailSpace.xs)) { message(Modifier.fillMaxWidth()); buttons() }
}
