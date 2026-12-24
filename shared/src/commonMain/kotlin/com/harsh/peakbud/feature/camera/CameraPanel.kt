package com.harsh.peakbud.feature.camera

import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.ui.text.*
import com.harsh.peakbud.ui.text.Str
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.harsh.peakbud.ui.theme.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.projection.*
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.feature.panorama.*
import com.harsh.peakbud.platform.AppPermission
import com.harsh.peakbud.platform.LocalPlatformServices
import com.harsh.peakbud.platform.rememberPermissionRequest

/**
 * Live rear camera preview filling [modifier] (CameraX on Android, AVFoundation on iOS). Reports the calibrated lens
 * in preview pixels through [onLens] (null while not streaming) and status text through [onStatus] (null once
 * streaming). While [alignment] wants frames, hands it small upright frames mapped to preview pixels. While streaming,
 * sets [capture]'s frame grab: the frame as shown on screen, at the view's pixel size.
 */
@Composable
internal expect fun CameraPreview(modifier: Modifier, onLens: (CameraLens?) -> Unit, onStatus: (String?) -> Unit,
                                  alignment: CameraAlignmentController?, rawPose: () -> CameraPose?, peaks: () -> List<PeakView>,
                                  capture: PhotoCapture?)

/** Camera permission is requested only by the explicit Enable camera action. */
@Composable
fun CameraPanel(state: PanoramaState, modifier: Modifier, onRegions: () -> Unit, onGps: () -> Unit, onTrack: () -> Unit, onFov: (Pair<Double, Double>?) -> Unit,
                fullScreen: Boolean = false, safeTop: androidx.compose.ui.unit.Dp = TrailSpace.none, safeBottom: androidx.compose.ui.unit.Dp = TrailSpace.none,
                onBackgroundTap: () -> Unit = {}, onDragNudge: (Double) -> Unit = {}, onDragEnd: () -> Unit = {},
                pose: CameraPose? = state.cameraPose, aligned: Boolean = false, hiddenPeaks: Set<String> = emptySet(),
                alignment: CameraAlignmentController? = null, rawPose: () -> CameraPose? = { state.cameraPose }, capture: PhotoCapture? = null,
                /** Outside every area: the names without a download. */ onOnline: (() -> Unit)? = null,
                onPeak: (PeakView) -> Unit) {
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    val owner = LocalLifecycleOwner.current
    fun granted() = platform.hasPermission(AppPermission.CAMERA)
    var permission by remember { mutableStateOf(granted()) }
    var denied by remember { mutableStateOf(false) }
    val request = rememberPermissionRequest(AppPermission.CAMERA) { permission = it; denied = !it }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) permission = granted() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    var lens by remember { mutableStateOf<CameraLens?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(lens, viewport) { onFov(lens?.takeIf { viewport.width > 0 && viewport.height > 0 }?.fieldOfView(viewport.width, viewport.height)) }
    DisposableEffect(Unit) { onDispose { onFov(null) } }
    var cameraStatus by remember { mutableStateOf<String?>(strings(Str.starting_camera)) }
    val notice = when {
        !permission -> strings(Str.turn_on_the_camera_to_see_peak_names_over_the_view_in_front_of_you)
        cameraStatus != null -> cameraStatus
        state.noRegion -> strings(Str.download_a_hiking_area_to_see_the_names_of_peaks_around_you)
        state.isDemo -> strings(Str.this_is_a_made_up_demo_landscape_download_a_hiking_area_to_name_real_peaks)
        !state.followingGps -> strings(Str.share_your_location_so_peaks_appear_in_the_right_place)
        !state.gpsFresh -> state.gpsStatus ?: strings(Str.finding_your_location)
        !state.followingCompass -> strings(Str.turn_on_the_compass_so_labels_follow_where_you_point)
        pose == null -> strings(Str.point_the_back_of_your_phone_toward_the_mountains)
        !state.poseReliable && !fullScreen -> state.compassStatus ?: strings(Str.compass_is_unsteady_move_away_from_metal_and_wave_your_phone_in_a_figure_eig)
        state.isOnline && state.scene == null -> strings(if (state.onlineUnreachable) Str.online_unavailable else Str.online_loading)
        state.calculating && state.scene == null -> strings(Str.finding_the_peaks_you_can_see)
        state.scene == null -> strings(Str.this_hiking_area_doesn_t_cover_where_you_are_pick_one_that_does)
        lens == null -> strings(Str.this_phone_s_camera_can_t_place_labels_accurately_use_home_instead)
        else -> null
    }
    SideEffect { capture?.labelsShown = notice == null }
    Box(modifier.onSizeChanged { viewport = it }.clipToBounds().background(Color.Black)) {
        if (permission) CameraPreview(Modifier.fillMaxSize(), { lens = it }, { cameraStatus = it }, alignment, rawPose, { state.scene?.peaks.orEmpty() }, capture)
        if (permission && cameraStatus == null && state.followingCompass && pose != null && lens != null && com.harsh.peakbud.ui.simple.theme.LocalSceneChrome.current.levelHorizon)
            CameraHorizon(pose, lens!!, Modifier.fillMaxSize())
        if (notice == null) CameraLabels(state, pose!!, aligned, hiddenPeaks, lens!!, Modifier.fillMaxSize().recordLabels(capture), safeTop, safeBottom, onBackgroundTap, onDragNudge, onDragEnd, onPeak)
        else if (fullScreen) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onBackgroundTap() } }
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> change.consume() } })  // a swipe is not a tap
        if (notice != null) {
            val action: (@Composable () -> Unit)? = when {
                !permission -> { { Button(onClick = {
                    if (denied) platform.openAppSettings()
                    else request() }) { Text(if (denied) strings(Str.open_settings) else strings(Str.turn_on_camera)) } } }
                cameraStatus != null -> null
                state.noRegion && onOnline != null -> { {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                        Button(onClick = onRegions) { Text(strings(Str.choose_region)) }
                        OutlinedButton(onClick = onOnline) { Text(strings(Str.online_open)) }
                    }
                    Text(strings(Str.online_shares), style = MaterialTheme.typography.bodySmall)
                } }
                state.isDemo || state.noRegion -> { { Button(onClick = onRegions) { Text(strings(Str.choose_region)) } } }
                !state.followingGps -> { { Button(onClick = onGps) { Text(strings(Str.use_my_location)) } } }
                !state.followingCompass -> { { Button(onClick = onTrack) { Text(strings(Str.turn_on_compass)) } } }
                else -> null
            }
            // A notice with an action blocks use, so it sits centre stage; progress notes stay small near the top.
            val blocking = action != null
            // Blocking notices sit centred in the space between the top chips and the bottom controls.
            // Wider in landscape so the message fits in fewer lines within the short height.
            val wide = LocalWindowInfo.current.containerSize.let { it.width > it.height }
            Surface(Modifier.align(if (blocking && fullScreen) Alignment.Center else Alignment.TopCenter).widthIn(max = if (wide) TrailSize.noticeWidth * 1.6f else TrailSize.noticeWidth)
                .padding(start = TrailSpace.lg, end = TrailSpace.lg,
                    top = if (fullScreen) safeTop + TrailSpace.sm else TrailSpace.md,
                    bottom = if (fullScreen && blocking) safeBottom else TrailSpace.md),
                shape = if (blocking) MaterialTheme.shapes.large else androidx.compose.foundation.shape.CircleShape,
                color = if (blocking) MaterialTheme.colorScheme.surface.copy(alpha = .94f) else TrailCameraColors.scrim,
                contentColor = if (blocking) MaterialTheme.colorScheme.onSurface else Color.White) {
                Column(Modifier.padding(horizontal = if (blocking) TrailSpace.sheet else TrailSpace.lg, vertical = if (blocking) TrailSpace.sheet else TrailSpace.md),
                    verticalArrangement = Arrangement.spacedBy(TrailSpace.lg), horizontalAlignment = if (blocking) Alignment.Start else Alignment.CenterHorizontally) {
                    // Text may shrink-scroll in short landscape windows; the action button must always stay visible.
                    Text(notice, style = if (blocking) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.labelLarge)
                    action?.invoke()
                }
            }
        }
        if (notice == null && !fullScreen) Surface(Modifier.align(Alignment.BottomCenter).padding(TrailSpace.md), shape = MaterialTheme.shapes.small, color = TrailCameraColors.scrim, contentColor = Color.White) {
            Text(strings(Str.labels_off_use_nudge_labels_to_line_them_up), Modifier.padding(TrailSpace.sm), style = MaterialTheme.typography.labelSmall)
        }
        if (capture != null) ShutterFlash(capture, Modifier.fillMaxSize())
    }
}

@Composable
private fun CameraLabels(state: PanoramaState, pose: CameraPose, aligned: Boolean, hiddenPeaks: Set<String>, lens: CameraLens, modifier: Modifier, safeTop: androidx.compose.ui.unit.Dp, safeBottom: androidx.compose.ui.unit.Dp,
                         onBackgroundTap: () -> Unit, onDragNudge: (Double) -> Unit, onDragEnd: () -> Unit, onPeak: (PeakView) -> Unit) {
    val strings = rememberTrailStrings()
    val type = peakLabelTypography()
    val hits = remember { mutableListOf<Pair<Rect, PeakView>>() }
    val selected by rememberUpdatedState(onPeak)
    val background by rememberUpdatedState(onBackgroundTap)
    val nudge by rememberUpdatedState(onDragNudge)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val chrome = com.harsh.peakbud.ui.simple.theme.LocalSceneChrome.current
    val safeLeft = with(androidx.compose.ui.platform.LocalDensity.current) { com.harsh.peakbud.ui.simple.theme.LocalViewStartInset.current.toPx() }
    val safeRight = with(androidx.compose.ui.platform.LocalDensity.current) { com.harsh.peakbud.ui.simple.theme.LocalViewEndInset.current.toPx() }
    Canvas(modifier.semantics { contentDescription = strings(Str.live_mountain_peak_labels_details_are_also_available_in_peaks) }
        .pointerInput(Unit) { detectTapGestures { p -> hits.lastOrNull { it.first.contains(p) }?.let { selected(it.second) } ?: background() } }
        // Drag sideways to line labels up with the real ridges; degrees follow the lens's horizontal scale.
        .pointerInput(lens) { detectHorizontalDragGestures(onDragEnd = { dragEnd() }) { change, dx -> change.consume(); nudge(-toDegrees(kotlin.math.atan(dx / lens.fx))) } }) {
        hits.clear()
        if (size.width <= TrailSpace.lg.toPx() * 2 || size.height <= 0) return@Canvas
        val peaks = if (chrome.simplePins != null) com.harsh.peakbud.ui.simple.simpleUiLabels(state.scene, state.preferences.heightFilter, state.focusedPeakId)
            else state.scene?.peaks.orEmpty().toLabel(state.preferences.showUncertain, state.focusedPeakId, state.preferences.simpleMode)
        // Overlays cover the top and bottom; dots stay inside the clear area.
        val clearTop = safeTop.toPx() + TrailCanvas.labelMargin.toPx()
        val clearBottom = size.height - safeBottom.toPx()
        // Simple UI: the "your height" line at eye level across the camera view (follows the phone's roll).
        chrome.eyeLine?.let { eye ->
            val a = CameraProjector.project(pose.heading - 10, 0.0, pose, lens); val b = CameraProjector.project(pose.heading + 10, 0.0, pose, lens)
            if (a != null && b != null && kotlin.math.abs(b.x - a.x) > 1f) {
                val slope = (b.y - a.y) / (b.x - a.x)
                val y0 = a.y - a.x * slope; val y1 = y0 + size.width * slope
                if (maxOf(y0, y1) > clearTop && minOf(y0, y1) < clearBottom)
                    com.harsh.peakbud.ui.simple.theme.SimplePins.drawEyeLine(this, type.text, Offset(0f, y0), Offset(size.width, y1),
                        com.harsh.peakbud.ui.simple.eyeLineLabel(state, strings), eye, type.axisPx, inset = safeLeft)
            }
        }
        val candidates = peaks.mapNotNull { peak ->
            if (peak.peak.id in hiddenPeaks) return@mapNotNull null  // the camera shows something nearer covering this summit
            val point = CameraProjector.project(peak.bearingDeg, peak.elevationDeg ?: return@mapNotNull null, pose, lens) ?: return@mapNotNull null
            if (point.x !in safeLeft..size.width - safeRight || point.y !in clearTop..clearBottom) return@mapNotNull null
            pinCandidate(peak, point.x, point.y, pinName(peak, strings), state, strings)
        }
        // Still pins: dot on the summit, vertical stick, tilted name/height pill. Camera-aligned pins get a green ring.
        val style = PinStyle(stick = Color.White, dot = Color.White, nameSurface = Color.White, nameText = Color(0xFF1B2B25),
            heightSurface = TrailCameraColors.pinHeight, heightText = Color.White, ring = if (aligned) TrailCameraColors.alignedRing else null)
        val textSize = type.detailPx * 1.05f
        // Simple UI: upright name cards (names only) instead of tilted name/height pills.
        chrome.simplePins?.let { colors ->
            hits += com.harsh.peakbud.ui.simple.theme.SimplePins.draw(this, type.text, com.harsh.peakbud.ui.simple.withHeightDifference(candidates, state, strings),
                type.titlePx, clearTop, colors, start = safeLeft, endInset = safeRight) { it.peak.id == state.focusedPeakId }.map { (rect, peak) -> rect to peak }
        }
        if (chrome.simplePins == null) for (pin in PeakPins.place(this, type.text, candidates, textSize, clearTop)) {
            hits += PeakPins.draw(this, type.text, pin.x, pin.y, pin.name, pin.height, pinStyleFor(pin.item, style, pin.item.peak.id == state.focusedPeakId),
                textSize, clearTop, pin.heightEstimated) to pin.item
        }
        // The focused peak is out of frame: an arrow at the edge shows which way to turn.
        state.focusedPeak?.takeIf { f -> candidates.none { it.item.peak.id == f.peak.id } }?.let { focus ->
            val turnRight = Geography.wrap180(focus.bearingDeg - pose.heading) > 0
            val y = (clearTop + clearBottom) / 2
            val radius = TrailSpace.lg.toPx()
            val cx = if (turnRight) size.width - TrailSpace.md.toPx() - radius else TrailSpace.md.toPx() + radius
            drawCircle(TrailCameraColors.scrim, radius, Offset(cx, y))
            val dir = if (turnRight) 1f else -1f
            val arm = radius * .45f
            drawLine(Color.White, Offset(cx - dir * arm * .5f, y - arm), Offset(cx + dir * arm * .5f, y), TrailSpace.xxs.toPx() * 1.5f, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(Color.White, Offset(cx + dir * arm * .5f, y), Offset(cx - dir * arm * .5f, y + arm), TrailSpace.xxs.toPx() * 1.5f, androidx.compose.ui.graphics.StrokeCap.Round)
            val label = strings(Str.turn_to_peak, focus.peak.name, kotlin.math.abs(Geography.wrap180(focus.bearingDeg - pose.heading)).toInt())
            val tw = type.text.width(label, type.detailPx)
            val tx = if (turnRight) cx - radius - TrailSpace.sm.toPx() - tw else cx + radius + TrailSpace.sm.toPx()
            val metrics = type.text.metrics(type.detailPx)
            type.text.draw(this, label, tx, y - (metrics.ascent + metrics.descent) / 2, type.detailPx, Color.White,
                shadow = Shadow(Color.Black, Offset(0f, 1f), 4f))
        }
    }
}
