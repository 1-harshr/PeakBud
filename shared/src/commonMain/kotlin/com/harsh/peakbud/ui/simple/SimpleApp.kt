package com.harsh.peakbud.ui.simple

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.harsh.peakbud.data.online.OnlineView
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.device.DeviceReadings
import com.harsh.peakbud.feature.camera.CameraPanel
import com.harsh.peakbud.feature.panorama.*
import com.harsh.peakbud.platform.*
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.ui.simple.theme.SimpleRadius
import com.harsh.peakbud.ui.simple.theme.SimpleSize
import com.harsh.peakbud.ui.simple.theme.SimpleSpace
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.data.settings.HeightFilter
import com.harsh.peakbud.ui.text.rememberTrailStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** The Simple UI's main view: the drawn skyline or the camera, both full screen. */
enum class SimpleView { SKYLINE, CAMERA }
/** Pages above the main view; system back returns one step. */
internal enum class SimplePage { MAIN, SETTINGS, AREAS, TREKS }

/**
 * The Simple UI (see docs/redesign.md): one full-screen view that names the peaks around you, a "You're looking at"
 * card, a short nearby list, and a settings page. It shares [PanoramaViewModel] with Classic ([PeakBudApp]); the
 * device-following effects below mirror Classic's.
 */
@Composable
fun SimpleApp(model: PanoramaViewModel = viewModel { PanoramaViewModel() }, readings: DeviceReadings? = null) {
    val state by model.state.collectAsStateWithLifecycle()
    var view by rememberSaveable { mutableStateOf(SimpleView.SKYLINE) }
    var page by rememberSaveable { mutableStateOf(SimplePage.MAIN) }
    var selected by remember { mutableStateOf<PeakView?>(null) }
    var tutorial by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    var cameraFov by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    // The camera's on-screen horizontal field of view, kept for the session: the Skyline's 1× (see SimpleZoom).
    var cameraHfov by rememberSaveable { mutableStateOf<Double?>(null) }
    val platform = LocalPlatformServices.current
    val device = remember(platform, readings) { readings ?: platform.deviceReadings }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val rotation = rememberDisplayRotation()
    // Starts following once at launch (per ViewModel, not per composition) and picks up access granted in Settings.
    val useMyLocation = rememberUseMyLocation(model, state.initialized)
    fun hasLocation() = platform.hasPermission(AppPermission.LOCATION)
    fun gps() = useMyLocation()
    val onMain = page == SimplePage.MAIN
    // Landscape-first: the whole Simple UI holds landscape, so it never flips between the view and its pages.
    LandscapeLock(enabled = true)
    val landscape = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.let { it.width > it.height }

    PlatformBackHandler(enabled = page != SimplePage.MAIN) { page = if (page == SimplePage.AREAS || page == SimplePage.TREKS) SimplePage.SETTINGS else SimplePage.MAIN }
    PlatformBackHandler(enabled = onMain && view == SimpleView.CAMERA) { view = SimpleView.SKYLINE }
    LaunchedEffect(view, page) { Telemetry.screen(if (!onMain) "simple_${page.name.lowercase()}" else "simple_${view.name.lowercase()}") }

    // Same device wiring as Classic: follow GPS and the compass only while the view is shown.
    LaunchedEffect(state.followingGps, lifecycle, onMain, device) {
        if (state.followingGps && onMain) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.refreshFixAge()
            launch { device.fixes().collect(model::gps) }
            launch { while (true) { delay(5000); model.refreshFixAge() } }
        }
    }
    LaunchedEffect(state.followingCompass, rotation, lifecycle, onMain, device) {
        if (state.followingCompass && onMain) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { device.poses(rotation).collect(model::pose) }
    }
    LaunchedEffect(view, state.activePack?.key, state.initialized, state.isDemo) {
        if (view == SimpleView.CAMERA && state.initialized && !state.isDemo) {
            model.startCameraTracking()
            if (!state.followingGps && hasLocation()) model.startGps()
        }
    }
    // An around-me download is offered while there is nothing to show.
    val cell = state.gpsFix?.point?.let { (it.latitude * 100).toInt() to (it.longitude * 100).toInt() }
    val nothingToShow = state.noRegion || !state.calculating && state.scene == null && state.spotProblem != null
    LaunchedEffect(cell, state.catalog.size, nothingToShow) { if (nothingToShow) model.planNearby() }
    LaunchedEffect(state.scene?.observer) { selected = null }
    LaunchedEffect(state.tutorialSeen) { if (state.tutorialSeen == false) tutorial = true }

    when (page) {
        SimplePage.MAIN -> MainScreen(state, model, view, onView = { view = it }, onSettings = { page = SimplePage.SETTINGS },
            onAreas = { page = SimplePage.AREAS }, onTreks = { page = SimplePage.TREKS }, onGps = ::gps, cameraFov = cameraFov, onFov = { cameraFov = it; it?.first?.takeIf { f -> f.isFinite() && f > 0 }?.let { f -> cameraHfov = f } },
            zoomReference = cameraHfov ?: SimpleZoom.DEFAULT_REFERENCE_FOV,
            onPeak = { selected = it }, onSearch = { search = true })
        SimplePage.SETTINGS -> SimpleSettings(state, model, onBack = { page = SimplePage.MAIN }, onAreas = { page = SimplePage.AREAS }, onTreks = { page = SimplePage.TREKS },
            onTutorial = { tutorial = true })
        SimplePage.AREAS -> SimpleAreas(state, model, onBack = { page = SimplePage.SETTINGS }, onUsed = { page = SimplePage.MAIN })
        SimplePage.TREKS -> SimpleAreas(state, model, onBack = { page = SimplePage.SETTINGS }, onUsed = { page = SimplePage.MAIN }, treks = true)
    }
    com.harsh.peakbud.feature.photo.PhotoLabelHost(state, model)
    if (search && state.isOnline) SpotPicker(state, model, onDismiss = { search = false }, onShowPeak = { peak ->
        model.focus(peak.peak.id); model.pan(Geography.wrap180(peak.bearingDeg - state.heading)); search = false })
    selected?.let { peak ->
        PeakSheet(peak, state, view, landscape && onMain, onDismiss = { selected = null }, onSkyline = {
            model.focus(peak.peak.id); model.pan(Geography.wrap180(peak.bearingDeg - state.heading)); selected = null; view = SimpleView.SKYLINE
        }, onCamera = { model.focus(peak.peak.id); selected = null; view = SimpleView.CAMERA })
    }
    if (tutorial) com.harsh.peakbud.feature.tutorial.TutorialScreen(state.preferences) { tutorial = false; model.markTutorialSeen() }
    // A place another app sent: "Choose a spot" with it filled in. Simple mode has no way in of its own.
    var sent by rememberSaveable { mutableStateOf<String?>(null) }
    val incoming by IncomingLinks.pending.collectAsStateWithLifecycle()
    val photoAsks by IncomingLinks.photoAsks.collectAsStateWithLifecycle()
    LaunchedEffect(incoming, photoAsks, state.initialized, state.tutorialSeen) {
        if (incoming != null && !photoAsks && state.initialized && state.tutorialSeen == true) {
            sent = incoming; IncomingLinks.taken()
            selected = null; page = SimplePage.MAIN; view = SimpleView.SKYLINE
        }
    }
    sent?.let { text ->
        SpotPicker(state, model, sent = text, onDismiss = { sent = null }, onShowPeak = { peak ->
            model.focus(peak.peak.id); model.pan(Geography.wrap180(peak.bearingDeg - state.heading)); sent = null })
    }
}

@Composable
private fun MainScreen(state: PanoramaState, model: PanoramaViewModel, view: SimpleView, onView: (SimpleView) -> Unit, onSettings: () -> Unit,
                       onAreas: () -> Unit, onTreks: () -> Unit, onGps: () -> Unit, cameraFov: Pair<Double, Double>?, onFov: (Pair<Double, Double>?) -> Unit,
                       zoomReference: Double, onPeak: (PeakView) -> Unit, onSearch: () -> Unit) {
    val strings = rememberTrailStrings()
    val camera = view == SimpleView.CAMERA
    val scope = rememberCoroutineScope()
    val zoomAnimation = remember { androidx.compose.animation.core.Animatable(state.fov.toFloat()) }
    // The Skyline's zoom, camera-style: live while pinching; a tap steps 0.5× → 1× → 2× (as far as the skyline allows).
    // Camera has none: this app's camera preview does not zoom.
    val zoomChip = @Composable {
        SuggestionChip(onClick = {
            val target = SimpleZoom.nextStopFov(state.fov, zoomReference)
            scope.launch {
                zoomAnimation.snapTo(state.fov.toFloat())
                zoomAnimation.animateTo(target.toFloat(), androidx.compose.animation.core.tween(300)) { model.setFov(value.toDouble()) }
            }
        }, label = { Text(SimpleZoom.label(SimpleZoom.factor(state.fov, zoomReference)), style = MaterialTheme.typography.labelLarge) },
            shape = CircleShape, colors = SuggestionChipDefaults.suggestionChipColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .6f), labelColor = MaterialTheme.colorScheme.onSurface),
            border = null, modifier = Modifier.semantics { contentDescription = strings(Str.simple_zoom, SimpleZoom.label(SimpleZoom.factor(state.fov, zoomReference))) })
    }
    val scheme = MaterialTheme.colorScheme
    val landscape = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.let { it.width > it.height }
    // Dark status icons over the light sky; light ones over the camera and the night sky. Landscape hides the bars:
    // height is scarce and the view should fill it, like a camera app.
    SystemBarsEffect(lightBackground = !camera && scheme.background.luminance() > .5f, immersive = landscape)
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val filter = state.preferences.heightFilter
    val shown = remember(state.scene, filter) { simpleUiPeaks(state.scene, filter) }
    val nothing = state.noRegion || !state.calculating && state.scene == null && state.spotProblem != null
    val follow = !camera && !state.isDemo && !nothing
    // The way back from a chosen spot or an area opened by hand; online mode's own controls have one.
    val locate = !camera && !state.isDemo && !state.isOnline && !state.followingGps
    // Landscape: a navigation rail on the start edge (height is the scarce axis, so nothing sits on top or bottom).
    // Portrait (only when the landscape lock is refused, e.g. iPad Split View): a bottom navigation bar.
    // iOS: the system tab bar (Liquid Glass) at the bottom in both orientations instead of either.
    val nativeBar = nativeTabBar(listOf(NativeTab(strings(Str.simple_skyline), "mountain.2"), NativeTab(strings(Str.simple_camera), "camera")),
        if (camera) 1 else 0, visible = true, accent = com.harsh.peakbud.ui.simple.theme.SlateLightColors.primary, darkAccent = com.harsh.peakbud.ui.simple.theme.SlateDarkColors.primary, onSelect = { onView(if (it == 1) SimpleView.CAMERA else SimpleView.SKYLINE) },
        dark = camera || scheme.background.luminance() < .5f)
    val rail = landscape && nativeBar == null
    // Space the bottom bar covers above the safe area (the Material bar, or the system tab bar on iOS).
    val barClearance = nativeBar?.let { (it - safe.calculateBottomPadding()).coerceAtLeast(0.dp) } ?: NavBarClearance
    val railInset = if (rail) safe.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + RailWidth else 0.dp
    val photos = com.harsh.peakbud.feature.camera.rememberPhotoCapture()
    Box(Modifier.fillMaxSize().background(if (camera) Color.Black else scheme.background)) {
        // The view is the screen: mountains edge to edge; the navigation floats over it, translucent.
        CompositionLocalProvider(com.harsh.peakbud.ui.simple.theme.LocalViewStartInset provides railInset) {
            if (camera) CameraPanel(state, Modifier.fillMaxSize(), onAreas, onGps, model::startCameraTracking, onFov, fullScreen = true,
                safeTop = safe.calculateTopPadding() + if (rail) SimpleSpace.sm else TopClearance,
                safeBottom = safe.calculateBottomPadding() + if (rail) SimpleSpace.sm else barClearance, capture = photos, onOnline = model::goOnline, onPeak = onPeak)
            else PanoramaCanvas(state, Modifier.fillMaxSize(), model::pan, onPeak, onZoom = model::zoomBy)
        }
        // Over the camera the controls take the dark Slate scheme so they stay legible on any photo; bare icons take its
        // content colour too, which the translucent containers below can't pass on.
        MaterialTheme(colorScheme = if (camera) com.harsh.peakbud.ui.simple.theme.SlateDarkColors else scheme) { CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            val veil = MaterialTheme.colorScheme.surface.copy(alpha = .6f)
            val destinations = listOf(Triple(SimpleView.SKYLINE, Str.simple_skyline, Res.drawable.ic_landscape), Triple(SimpleView.CAMERA, Str.simple_camera, Res.drawable.ic_photo_camera))
            val followButton = @Composable {
                FilledTonalIconToggleButton(checked = state.followingCompass, onCheckedChange = { model.toggleCompass() },
                    colors = IconButtonDefaults.filledTonalIconToggleButtonColors(containerColor = veil)) {
                    Icon(painterResource(Res.drawable.ic_explore), contentDescription = strings(Str.follow_phone))
                }
            }
            val locateButton = @Composable {
                FilledTonalIconButton(onClick = onGps, colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = veil, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
                    Icon(painterResource(Res.drawable.ic_my_location), contentDescription = strings(Str.use_my_location))
                }
            }
            val settingsButton = @Composable {
                // Off the rail it sits on the picture itself: over the camera, on a veil of its own.
                IconButton(onClick = onSettings, colors = IconButtonDefaults.iconButtonColors(containerColor = if (camera && !rail) veil else Color.Transparent)) { Icon(painterResource(Res.drawable.ic_settings), contentDescription = strings(Str.settings)) }
            }
            if (rail) NavigationRail(Modifier.fillMaxHeight(), containerColor = veil,
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)) {
                Spacer(Modifier.weight(1f))
                destinations.forEach { (value, label, icon) ->
                    NavigationRailItem(selected = view == value, onClick = { onView(value) },
                        icon = { Icon(painterResource(icon), contentDescription = null) }, label = { Text(strings(label)) })
                }
                Spacer(Modifier.weight(1f))
                if (locate) locateButton()
                if (follow) followButton()
                settingsButton()
                Spacer(Modifier.height(SimpleSpace.sm))
            } else {
                Box(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))
                    .padding(SimpleSpace.xs)) { settingsButton() }
                if (nativeBar == null) NavigationBar(Modifier.align(Alignment.BottomCenter), containerColor = veil) {
                    destinations.forEach { (value, label, icon) ->
                        NavigationBarItem(selected = view == value, onClick = { onView(value) },
                            icon = { Icon(painterResource(icon), contentDescription = null) }, label = { Text(strings(label)) })
                    }
                }
            }

            // Passing news (a download started or finished) and, while one runs, a small "downloading" pill: top centre,
            // clear of the settings button, so the bottom keeps only notices that ask for something.
            com.harsh.peakbud.ui.StatusPill(state, model, onDownloads = onAreas.takeUnless { state.isOnline }, modifier = Modifier.align(Alignment.TopCenter)
                .padding(start = railInset).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(horizontal = if (rail) SimpleSpace.md else TopClearance, vertical = SimpleSpace.sm))

            // Landscape camera: the shutter on the end edge, like a camera app, clear of the peak names. Outside every area
            // too: naming a photo already on the phone works anywhere.
            if (landscape && camera && !state.isDemo) com.harsh.peakbud.feature.camera.CameraShutter(photos, state,
                onOpenPhoto = com.harsh.peakbud.platform.rememberPhotoPicker(model.photos::open), modifier = Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)).padding(end = SimpleSpace.md), vertical = true)
            if (rail && !camera && !nothing && state.scene != null) Box(Modifier.align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)).padding(SimpleSpace.md)) { zoomChip() }
            if (!camera && needsSpot(state)) ChooseSpotHint(onSearch, Modifier.align(Alignment.Center).padding(start = railInset))
            val waiting = if (state.isOnline) onlineWaiting(state, strings) else strings(Str.simple_finding_peaks).takeIf { state.calculating && state.scene == null }
            if (!camera && waiting != null) Surface(Modifier.align(Alignment.Center), shape = CircleShape, color = veil) {
                Row(Modifier.padding(horizontal = SimpleSpace.lg, vertical = SimpleSpace.sm), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(waiting, style = MaterialTheme.typography.labelLarge)
                }
            }

            // Notices: stock snackbars, bottom-centre of the view (beside the rail in landscape, above the bar in portrait).
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(start = railInset, bottom = if (rail) safe.calculateBottomPadding() else barClearance + safe.calculateBottomPadding())
                // Landscape without the rail (iOS): keep the row clear of the Dynamic Island and the rounded corners.
                .then(if (landscape && !rail) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)) else Modifier)
                .padding(SimpleSpace.md), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
                val looking = if (!camera && waiting == null) locating(state, strings) else null
                if (looking != null) {
                    Surface(shape = CircleShape, color = veil) {
                        Row(Modifier.padding(horizontal = SimpleSpace.lg, vertical = SimpleSpace.sm), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
                            if (looking.searching) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(looking.text, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                // Online mode's pill, low on the ground so it never covers a name; the camera always looks from where you are.
                val onlineControls = @Composable { modifier: Modifier ->
                    if (state.isOnline) OnlineControls(state, model::goOffline, { model.updatePreferences(state.preferences.copy(onlineRangeKm = it)) }, modifier, color = veil,
                        onSearch = onSearch.takeIf { !camera }, onLocate = onGps.takeIf { !camera && !state.followingGps }, place = true)
                }
                // One row where the width allows, so it takes as little height as it can.
                val oneRow = landscape && !rail
                if (!oneRow) onlineControls(Modifier.align(Alignment.Start))
                if (!rail && (!camera || oneRow)) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
                    if (oneRow) onlineControls(Modifier)
                    Spacer(Modifier.weight(1f))
                    if (!camera && !nothing) zoomChip()
                    if (locate) locateButton()
                    if (follow) followButton()
                }
                val notice = Modifier.widthIn(max = 480.dp)
                // The height filter hid every peak: say so in one line, with a way out. Online, only once every name is in.
                val named = !state.isOnline || state.onlineNames == OnlineView.Names.LOADED
                val filterHint = if (state.scene != null && !state.calculating && shown.isEmpty() && named) emptyFilterHint(filter, state.preferences.useFeet, strings) else null
                val problem = onlineProblem(state, strings)
                val platform = LocalPlatformServices.current
                // One at a time, over as little of the mountains as possible; the next appears when it closes.
                when (simpleNotice(state, camera, nothing, problem != null, filterHint != null && looking == null)) {
                    // Messages pass like toasts: up for a few seconds, or until dismissed.
                    SimpleNotice.MESSAGE -> state.message?.let { text ->
                        LaunchedEffect(text) { kotlinx.coroutines.delay(com.harsh.peakbud.feature.panorama.Toast.MESSAGE_SHOWN_MS); model.clearMessage() }
                        Notice(text, strings(Str.dismiss), model::clearMessage, notice)
                    }
                    SimpleNotice.ONLINE -> problem?.let {
                        Notice(it.text, strings(Str.retry), model::retryOnline, notice, secondary = (strings(Str.online_leave) to model::goOffline).takeIf { _ -> it.canLeave })
                    }
                    SimpleNotice.INTERRUPTED -> state.interrupted?.let {
                        Notice(strings(if (it.closed) Str.download_interrupted_closed else Str.download_interrupted_background, it.download.name),
                            strings(Str.retry), model::retryInterrupted, notice, onClose = model::dismissInterrupted)
                    }
                    SimpleNotice.LOCATION -> Notice(strings(Str.peakbud_needs_precise_location_to_line_up_peaks_turn_it_on_in_android_settin), strings(Str.open_settings),
                        platform::openAppSettings, notice, onClose = model::dismissLocationNotice)
                    // Nothing to show: recommend what to download from here (AreaRecommendation), else offer the list.
                    SimpleNotice.EMPTY -> recommendationView(state, strings).let { recommended ->
                        if (recommended != null) Surface(notice.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
                            RecommendationContent(recommended, state, model, onAreas, Modifier.padding(start = SimpleSpace.lg, end = SimpleSpace.lg, top = SimpleSpace.md), onTreks = onTreks, onOnline = model::goOnline)
                        }
                        else Notice(strings(if (state.noRegion) Str.simple_no_area_title else Str.simple_outside_area) + "\n" + strings(Str.online_shares), strings(Str.simple_choose_area), onAreas, Modifier.widthIn(max = 640.dp),
                            secondary = strings(Str.online_open) to model::goOnline, lines = 4)
                    }
                    SimpleNotice.SWITCHED -> state.switchedFrom?.let { from ->
                        LaunchedEffect(from.key) { kotlinx.coroutines.delay(com.harsh.peakbud.feature.panorama.Toast.UNDO_SHOWN_MS); model.dismissAutoSwitch() }
                        Notice(strings(Str.switched_area, state.activePack?.name.orEmpty()), strings(Str.undo), model::undoAutoSwitch, notice, onClose = model::dismissAutoSwitch)
                    }
                    // Mountains beyond the area may be in view from here: offer their terrain and names, as Classic does.
                    SimpleNotice.FARTHER -> state.farOffer?.let { offer ->
                        Notice(strings(Str.far_offer_title, com.harsh.peakbud.feature.panorama.wholeDistance(offer.reachM, state, strings)) + " · " +
                            com.harsh.peakbud.feature.panorama.storageSize(offer.downloadBytes, strings),
                            strings(Str.extend_view_action), { model.extendView(offer) }, notice, onClose = model::dismissFarOffer)
                    }
                    SimpleNotice.FILTER -> filterHint?.let { hint ->
                        Notice(hint, strings(Str.simple_show_all), { model.updatePreferences(state.preferences.copy(heightFilter = HeightFilter.ALL_VISIBLE)) }, notice)
                    }
                    null -> Unit
                }
            }
        } }
    }
}

private val RailWidth = 80.dp           // Material 3 NavigationRail
private val TopClearance = 56.dp        // portrait: the settings button
private val NavBarClearance = 80.dp     // portrait: Material 3 NavigationBar

/** A stock Material 3 snackbar: one line, one action, optionally a second action or a close button. */
@Composable
private fun Notice(text: String, action: String, onAction: () -> Unit, modifier: Modifier, secondary: Pair<String, () -> Unit>? = null, onClose: (() -> Unit)? = null, lines: Int = 2) {
    val strings = rememberTrailStrings()
    Snackbar(modifier,
        action = {
            Row {
                secondary?.let { (label, go) -> TextButton(onClick = go, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) { Text(label) } }
                TextButton(onClick = onAction, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) { Text(action) }
            }
        },
        dismissAction = onClose?.let { close -> { IconButton(onClick = close) { Icon(painterResource(Res.drawable.ic_close), contentDescription = strings(Str.dismiss)) } } }) {
        Text(text, maxLines = lines, overflow = TextOverflow.Ellipsis)
    }
}

/** One peak: name, distance, height and how much higher or lower it is than you, and a way to find it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeakSheet(peak: PeakView, state: PanoramaState, view: SimpleView, side: Boolean, onDismiss: () -> Unit, onSkyline: () -> Unit, onCamera: () -> Unit) {
    if (side) {
        // Landscape: a compact card at the right edge, so the view (and the peak) stays visible beside it.
        PlatformBackHandler(enabled = true, onBack = onDismiss)
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(SimpleSpace.md), contentAlignment = Alignment.CenterEnd) {
            Surface(Modifier.width(SidePanelWidth), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp) {
                Box {
                    PeakDetails(peak, state, view, Modifier.padding(SimpleSpace.lg).padding(end = SimpleSpace.xl), onSkyline, onCamera)
                    IconButton(onClick = onDismiss, Modifier.align(Alignment.TopEnd)) {
                        Icon(painterResource(Res.drawable.ic_close), contentDescription = rememberTrailStrings()(Str.dismiss), Modifier.size(SimpleSize.iconSmall))
                    }
                }
            }
        }
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        PeakDetails(peak, state, view, Modifier.padding(horizontal = SimpleSpace.section).padding(bottom = SimpleSpace.section), onSkyline, onCamera)
    }
}

private val SidePanelWidth = 300.dp

@Composable
private fun PeakDetails(peak: PeakView, state: PanoramaState, view: SimpleView, modifier: Modifier, onSkyline: () -> Unit, onCamera: () -> Unit) {
    val strings = rememberTrailStrings()
    val feet = state.preferences.useFeet
    val summit = peak.peak.publishedHeightM ?: peak.geometryHeightM
    run {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
            Text(peak.peak.name, style = MaterialTheme.typography.headlineSmall)
            Text(strings(Str.away, roundedDistance(peak.distanceM, state, strings)), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            summit?.let { h ->
                Text(listOfNotNull(groupedHeight(h, feet, strings), state.scene?.observer?.groundHeightM?.let { relativeToYou(h - it, feet, strings) }).joinToString(" · "),
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(SimpleSpace.sm))
            if (view == SimpleView.CAMERA) Button(onClick = onSkyline, Modifier.fillMaxWidth().heightIn(min = SimpleSize.touchTarget)) { Text(strings(Str.simple_show_on_skyline)) }
            else Button(onClick = onCamera, Modifier.fillMaxWidth().heightIn(min = SimpleSize.touchTarget)) { Text(strings(Str.find_in_camera)) }
            val platform = LocalPlatformServices.current
            TextButton(onClick = { Telemetry.event("open_in_maps"); platform.openInMaps(peak.peak.point, peak.peak.name) },
                Modifier.fillMaxWidth().heightIn(min = SimpleSize.touchTarget)) { Text(strings(Str.open_in_maps)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PageScaffold(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val strings = rememberTrailStrings()
    SystemBarsEffect(lightBackground = MaterialTheme.colorScheme.background.luminance() > .5f)
    Scaffold(topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), contentDescription = strings(Str.back)) }
        }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) { content() }
    }
}
