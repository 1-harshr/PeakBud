package com.harsh.peakbud.ui.simple

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.heading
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
import com.harsh.peakbud.platform.LocalNativeTabBar
import com.harsh.peakbud.platform.LocalNativeUi
import com.harsh.peakbud.data.online.OnlineView
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.device.DeviceReadings
import com.harsh.peakbud.feature.camera.CameraPanel
import com.harsh.peakbud.feature.panorama.*
import com.harsh.peakbud.platform.NativeCover
import com.harsh.peakbud.platform.buttonGap
import com.harsh.peakbud.platform.NativeGlassButton
import com.harsh.peakbud.platform.NativeLook
import com.harsh.peakbud.platform.NativeNotice
import com.harsh.peakbud.platform.NativeNoticeCard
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
internal enum class SimplePage { MAIN, SETTINGS, AREAS }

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
    // Areas opens from the main view and from Settings; back returns to whichever it was.
    var areasFrom by rememberSaveable { mutableStateOf(SimplePage.MAIN) }
    fun openAreas() { areasFrom = page; page = SimplePage.AREAS }
    var selected by remember { mutableStateOf<PeakView?>(null) }
    var tutorial by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    var cameraFov by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val platform = LocalPlatformServices.current
    val device = remember(platform, readings) { readings ?: platform.deviceReadings }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val rotation = rememberDisplayRotation()
    // After the first-run tutorial, which says why. Starts following once at launch (per ViewModel, not per composition) and picks up access granted in Settings.
    val useMyLocation = rememberUseMyLocation(model, state.initialized && state.tutorialSeen == true)
    fun hasLocation() = platform.hasPermission(AppPermission.LOCATION)
    fun gps() = useMyLocation()
    val onMain = page == SimplePage.MAIN
    // Landscape-first: the whole Simple UI holds landscape, so it never flips between the view and its pages.
    LandscapeLock(enabled = true)
    val landscape = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.let { it.width > it.height }

    PlatformBackHandler(enabled = page != SimplePage.MAIN) { page = if (page == SimplePage.AREAS) areasFrom else SimplePage.MAIN }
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
    // The skyline faces the way the phone does from the start; dragging it lets go, and the compass button takes it back.
    LaunchedEffect(view, state.followingGps, state.activePack?.key, state.isOnline, state.initialized, state.isDemo) {
        if (view == SimpleView.SKYLINE && state.initialized && !state.isDemo && state.followingGps && !state.followingCompass) model.startCameraTracking()
    }
    // An around-me download is offered while there is nothing to show.
    val cell = state.gpsFix?.point?.let { (it.latitude * 100).toInt() to (it.longitude * 100).toInt() }
    val nothingToShow = state.noRegion || !state.calculating && state.scene == null && state.spotProblem != null
    LaunchedEffect(cell, state.catalog.size, nothingToShow) { if (nothingToShow) model.planNearby() }
    LaunchedEffect(state.scene?.observer) { selected = null }
    LaunchedEffect(state.tutorialSeen) { if (state.tutorialSeen == false) tutorial = true }

    // System pages are sheets over the main view, one on top of the other; Compose ones each fill the screen.
    val sheets = LocalNativeUi.current != null
    if (onMain || sheets) MainScreen(state, model, view, onView = { view = it }, onSettings = { page = SimplePage.SETTINGS },
        onAreas = ::openAreas, onGps = ::gps, cameraFov = cameraFov, onFov = { cameraFov = it },
        onPeak = { selected = it }, onSearch = { search = true })
    if (page == SimplePage.SETTINGS || sheets && page == SimplePage.AREAS && areasFrom == SimplePage.SETTINGS) SimpleSettings(state, model,
        onBack = { page = SimplePage.MAIN }, onAreas = ::openAreas, onTutorial = { if (sheets) page = SimplePage.MAIN; tutorial = true })
    if (page == SimplePage.AREAS) SimpleAreas(state, model, onBack = { page = areasFrom }, onUsed = { page = SimplePage.MAIN })
    com.harsh.peakbud.feature.photo.PhotoLabelHost(state, model)
    if (search) SpotPicker(state, model, onDismiss = { search = false }, onShowPeak = { peak ->
        model.focus(peak.peak.id); model.pan(Geography.wrap180(peak.bearingDeg - state.heading)); search = false })
    selected?.let { peak ->
        PeakSheet(peak, state, view, landscape && onMain, onDismiss = { selected = null }, onCamera = { model.focus(peak.peak.id); selected = null; view = SimpleView.CAMERA })
    }
    if (tutorial) com.harsh.peakbud.feature.tutorial.TutorialScreen(state.preferences, firstRun = state.tutorialSeen == false) { tutorial = false; model.markTutorialSeen() }
    // A place another app sent: "Choose a spot" with it filled in.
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
                       onAreas: () -> Unit, onGps: () -> Unit, cameraFov: Pair<Double, Double>?, onFov: (Pair<Double, Double>?) -> Unit,
                       onPeak: (PeakView) -> Unit, onSearch: () -> Unit) {
    val strings = rememberTrailStrings()
    val camera = view == SimpleView.CAMERA
    val scope = rememberCoroutineScope()
    val zoomAnimation = remember { androidx.compose.animation.core.Animatable(state.fov.toFloat()) }
    // Only while the Skyline is zoomed (by pinching): how far, and a tap goes back to where it started.
    // Camera has none: this app's camera preview does not zoom.
    val zoomed = SimpleZoom.zoomed(state.fov)
    val zoomChip = @Composable {
        SuggestionChip(onClick = {
            val target = SimpleZoom.DEFAULT_FOV
            scope.launch {
                zoomAnimation.snapTo(state.fov.toFloat())
                zoomAnimation.animateTo(target.toFloat(), androidx.compose.animation.core.tween(300)) { model.setFov(value.toDouble()) }
            }
        }, label = { Text(SimpleZoom.label(SimpleZoom.factor(state.fov)), style = MaterialTheme.typography.labelLarge) },
            shape = CircleShape, colors = SuggestionChipDefaults.suggestionChipColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = .6f), labelColor = MaterialTheme.colorScheme.onSurface),
            border = null, modifier = Modifier.semantics { contentDescription = strings(Str.simple_zoom, SimpleZoom.label(SimpleZoom.factor(state.fov))) })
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
    // Following is the normal state, so the button shows only when the view has let go of the phone.
    val follow = !camera && !state.isDemo && !nothing && state.scene != null && !state.followingCompass
    // The way back to where you are; from a place chosen online, the pill that names it has one.
    val locate = !camera && !state.isDemo && !state.followingGps && chosenPlace(state, strings) == null
    // Landscape: a navigation rail on the start edge (height is the scarce axis, so nothing sits on top or bottom).
    // Portrait (only when the landscape lock is refused, e.g. iPad Split View): a bottom navigation bar.
    // iOS: the system tab bar (Liquid Glass) at the bottom in both orientations instead of either.
    val nativeBar = nativeTabBar(listOf(NativeTab(strings(Str.simple_skyline), "mountain.2"), NativeTab(strings(Str.simple_camera), "camera")),
        if (camera) 1 else 0, visible = true, accent = com.harsh.peakbud.ui.simple.theme.SlateLightColors.primary, darkAccent = com.harsh.peakbud.ui.simple.theme.SlateDarkColors.primary, onSelect = { onView(if (it == 1) SimpleView.CAMERA else SimpleView.SKYLINE) },
        dark = camera || scheme.background.luminance() < .5f)
    val rail = landscape && nativeBar == null
    NativeLook(overCamera = camera)
    // Space the bottom bar covers above the safe area (the Material bar, or the system tab bar on iOS).
    val barClearance = nativeBar?.let { (it - safe.calculateBottomPadding()).coerceAtLeast(0.dp) } ?: NavBarClearance
    val railInset = if (rail) safe.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + RailWidth else 0.dp
    val photos = com.harsh.peakbud.feature.camera.rememberPhotoCapture()
    Box(Modifier.fillMaxSize().background(if (camera) Color.Black else scheme.background)) {
        // The view is the screen: mountains edge to edge; the navigation floats over it, translucent.
        com.harsh.peakbud.ui.simple.theme.ClearOfScreenSides(start = railInset.takeIf { rail }) {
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
                if (!NativeGlassButton(Res.drawable.ic_explore, strings(Str.follow_phone), onClick = model::startCameraTracking)) FilledTonalIconButton(onClick = model::startCameraTracking,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = veil, contentColor = MaterialTheme.colorScheme.onSurface)) {
                    Icon(painterResource(Res.drawable.ic_explore), contentDescription = strings(Str.follow_phone))
                }
            }
            val locateButton = @Composable {
                if (!NativeGlassButton(Res.drawable.ic_my_location, strings(Str.use_my_location), onClick = onGps)) FilledTonalIconButton(onClick = onGps, colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = veil, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
                    Icon(painterResource(Res.drawable.ic_my_location), contentDescription = strings(Str.use_my_location))
                }
            }
            val settingsButton = @Composable {
                // Off the rail it sits on the picture itself: over the camera, on a veil of its own.
                if (!NativeGlassButton(Res.drawable.ic_settings, strings(Str.settings), onClick = onSettings)) IconButton(onClick = onSettings, colors = IconButtonDefaults.iconButtonColors(containerColor = if (camera && !rail) veil else Color.Transparent)) { Icon(painterResource(Res.drawable.ic_settings), contentDescription = strings(Str.settings)) }
            }
            // Look from another place. The camera always looks from where you are.
            val searchable = !camera && !state.isDemo
            if (rail) NavigationRail(Modifier.fillMaxHeight(), containerColor = veil, contentColor = MaterialTheme.colorScheme.onSurface,
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical)) {
                if (searchable) SearchButton(onClick = onSearch)
                Spacer(Modifier.weight(1f))
                destinations.forEach { (value, label, icon) ->
                    NavigationRailItem(selected = view == value, onClick = { onView(value) },
                        icon = { Icon(painterResource(icon), contentDescription = null) }, label = { Text(strings(label)) })
                }
                Spacer(Modifier.weight(1f))
                settingsButton()
                Spacer(Modifier.height(SimpleSpace.sm))
            } else {
                Row(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))
                    .padding(SimpleSpace.xs), horizontalArrangement = Arrangement.spacedBy(buttonGap())) {
                    if (searchable) SearchButton(onClick = onSearch)
                    settingsButton()
                }
                if (nativeBar == null) NavigationBar(Modifier.align(Alignment.BottomCenter), containerColor = veil) {
                    destinations.forEach { (value, label, icon) ->
                        NavigationBarItem(selected = view == value, onClick = { onView(value) },
                            icon = { Icon(painterResource(icon), contentDescription = null) }, label = { Text(strings(label)) })
                    }
                }
            }

            // A download, from start to "ready", clear of the search and settings buttons; the bottom keeps the notices that ask for something.
            com.harsh.peakbud.ui.DownloadBar(state, model, onOpen = onAreas.takeUnless { state.isOnline }, modifier = Modifier.align(Alignment.TopCenter)
                .padding(start = railInset).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))
                .padding(start = if (rail || !landscape) SimpleSpace.md else TopClearance * 2, end = if (rail) SimpleSpace.md else TopClearance * 2)
                .padding(vertical = SimpleSpace.sm).widthIn(max = 360.dp))

            // Landscape camera: the shutter on the end edge, like a camera app, clear of the peak names.
            if (landscape && camera && !nothing && !state.isDemo) com.harsh.peakbud.feature.camera.CameraShutter(photos, state,
                modifier = Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)).padding(end = SimpleSpace.md), vertical = true)
            // Clear of the notices in the middle; each only while there is something to go back to.
            if (rail && !camera) Row(Modifier.align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.End)).padding(SimpleSpace.md),
                horizontalArrangement = Arrangement.spacedBy(SimpleSpace.sm), verticalAlignment = Alignment.CenterVertically) {
                if (zoomed && !nothing && state.scene != null) zoomChip()
                if (locate) locateButton()
                if (follow) followButton()
            }
            if (!camera && needsSpot(state)) ChooseSpotHint(onSearch, Modifier.align(Alignment.Center).padding(start = railInset))
            val waiting = if (state.isOnline) onlineWaiting(state, strings) else strings(Str.simple_finding_peaks).takeIf { state.calculating && state.scene == null }
            if (!camera && waiting != null) Surface(Modifier.align(Alignment.Center), shape = CircleShape, color = veil) {
                Row(Modifier.padding(horizontal = SimpleSpace.lg, vertical = SimpleSpace.sm), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(waiting, style = MaterialTheme.typography.labelLarge)
                }
            }

            // Landscape without the rail (iOS): at the end edge, beside the notices, so a tall one can't push these onto the
            // buttons at the top.
            if (landscape && !rail && !camera) Column(Modifier.align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End)).padding(bottom = barClearance + safe.calculateBottomPadding()).padding(SimpleSpace.md),
                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
                if (zoomed && !nothing) zoomChip()
                if (locate) locateButton()
                if (follow) followButton()
            }

            // Notices: stock snackbars, bottom-centre of the view (beside the rail in landscape, above the bar in portrait).
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .padding(start = railInset, bottom = if (rail) safe.calculateBottomPadding() else barClearance + safe.calculateBottomPadding())
                // Landscape without the rail (iOS): keep the row clear of the Dynamic Island and the rounded corners.
                .then(if (landscape && !rail) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)) else Modifier)
                .padding(top = safe.calculateTopPadding())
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
                // Online: the place chosen and names on their way, low on the ground so they never cover a name.
                val onlineControls = @Composable { modifier: Modifier ->
                    if (state.isOnline) OnlineControls(state, modifier, color = veil, onLocate = onGps.takeIf { !camera })
                }
                // One row where the width allows, so it takes as little height as it can.
                val oneRow = landscape && !rail
                if (!oneRow) onlineControls(Modifier.align(Alignment.Start))
                if (!rail && (!camera || oneRow)) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) {
                    if (oneRow) onlineControls(Modifier)
                    else {
                        Spacer(Modifier.weight(1f))
                        if (zoomed && !nothing) zoomChip()
                        if (locate) locateButton()
                        if (follow) followButton()
                    }
                }
                val notice = Modifier.widthIn(max = 480.dp)
                // Downloads are in the bar at the top (DownloadBar), not a notice here.
                // The height filter hid every peak: say so in one line, with a way out. Online, only once every name is in.
                val named = !state.isOnline || state.onlineNames == OnlineView.Names.LOADED
                val filterHint = if (state.scene != null && !state.calculating && shown.isEmpty() && named) emptyFilterHint(filter, state.preferences.useFeet, strings) else null
                val problem = onlineProblem(state, strings)
                val platform = LocalPlatformServices.current
                // One at a time, over as little of the mountains as possible; the next appears when it closes.
                when (simpleNotice(state, camera, nothing && !state.isOnline, problem != null, filterHint != null && looking == null)) {
                    // Messages pass like toasts: up for a few seconds, or until dismissed.
                    SimpleNotice.MESSAGE -> state.message?.let { text ->
                        LaunchedEffect(text) { delay(Toast.MESSAGE_SHOWN_MS); model.clearMessage() }
                        Notice(text, strings(Str.dismiss), model::clearMessage, notice)
                    }
                    SimpleNotice.ONLINE -> problem?.let {
                        Notice(it.text, strings(Str.retry), model::retryOnline, notice, secondary = (strings(Str.online_leave) to model::goOffline).takeIf { _ -> it.canLeave })
                    }
                    SimpleNotice.LOCATION -> Notice(strings(Str.peakbud_needs_precise_location_to_line_up_peaks_turn_it_on_in_android_settin), strings(Str.open_settings),
                        platform::openAppSettings, notice, onClose = model::dismissLocationNotice)
                    // Nothing to show: look online now, or download first (AreaRecommendation).
                    SimpleNotice.EMPTY -> EmptyViewCard(recommendationView(state, strings), state, model, onAreas, notice, scrolls = true)
                    SimpleNotice.SWITCHED -> state.switchedFrom?.let { from ->
                        LaunchedEffect(from.key) { delay(Toast.UNDO_SHOWN_MS); model.dismissAutoSwitch() }
                        Notice(strings(Str.switched_area, state.activePack?.name.orEmpty()), strings(Str.undo), model::undoAutoSwitch, notice, onClose = model::dismissAutoSwitch)
                    }
                    // Mountains beyond the area may be in view from here: offer their terrain and names, as Classic does.
                    SimpleNotice.FARTHER -> state.farOffer?.let { offer ->
                        Notice(strings(Str.far_offer_title, wholeDistance(offer.reachM, state, strings)) + " · " +
                            storageSize(offer.downloadBytes, strings),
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
private val TopClearance = 56.dp        // portrait: one button at the top (settings)
private val NavBarClearance = 80.dp     // portrait: Material 3 NavigationBar

/** A stock Material 3 snackbar: one line, one action, optionally a second action or a close button. */
@Composable
private fun Notice(text: String, action: String, onAction: () -> Unit, modifier: Modifier, secondary: Pair<String, () -> Unit>? = null, onClose: (() -> Unit)? = null) {
    val strings = rememberTrailStrings()
    val close = onClose ?: onAction.takeIf { action == strings(Str.dismiss) }
    if (NativeNoticeCard(NativeNotice(text, action = action.takeUnless { close == onAction }, secondAction = secondary?.first, closeLabel = close?.let { strings(Str.dismiss) }), modifier,
            onAction = onAction, onSecond = { secondary?.second?.invoke() }, onClose = { close?.invoke() })) return
    Snackbar(modifier,
        action = {
            Row {
                secondary?.let { (label, go) -> TextButton(onClick = go, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) { Text(label) } }
                TextButton(onClick = onAction, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) { Text(action) }
            }
        },
        dismissAction = onClose?.let { close -> { IconButton(onClick = close) { Icon(painterResource(Res.drawable.ic_close), contentDescription = strings(Str.dismiss)) } } }) {
        Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** One peak: name, distance, height and how much higher or lower it is than you, and a way to find it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeakSheet(peak: PeakView, state: PanoramaState, view: SimpleView, side: Boolean, onDismiss: () -> Unit, onCamera: () -> Unit) {
    if (side) {
        // Landscape: a compact card at the right edge, so the view (and the peak) stays visible beside it.
        PlatformBackHandler(enabled = true, onBack = onDismiss)
        NativeCover()
        // Above the system tab bar (iOS), scrolling when larger text needs more height.
        val bar = LocalNativeTabBar.current?.height ?: 0.dp
        Box(Modifier.fillMaxSize().padding(bottom = (bar - WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()).coerceAtLeast(0.dp))
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(SimpleSpace.md), contentAlignment = Alignment.CenterEnd) {
            Surface(Modifier.width(SidePanelWidth), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp) {
                Box {
                    PeakDetails(peak, state, view, Modifier.verticalScroll(rememberScrollState()).padding(SimpleSpace.lg).padding(end = SimpleSpace.xl), onCamera)
                    IconButton(onClick = onDismiss, Modifier.align(Alignment.TopEnd)) {
                        Icon(painterResource(Res.drawable.ic_close), contentDescription = rememberTrailStrings()(Str.dismiss), Modifier.size(SimpleSize.iconSmall))
                    }
                }
            }
        }
        return
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        PeakDetails(peak, state, view, Modifier.padding(horizontal = SimpleSpace.section).padding(bottom = SimpleSpace.section), onCamera)
    }
}

private val SidePanelWidth = 300.dp

@Composable
private fun PeakDetails(peak: PeakView, state: PanoramaState, view: SimpleView, modifier: Modifier, onCamera: () -> Unit) {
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
            // From the camera you are already looking at it.
            if (view == SimpleView.SKYLINE) Button(onClick = onCamera, Modifier.fillMaxWidth().heightIn(min = SimpleSize.touchTarget)) { Text(strings(Str.find_in_camera)) }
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
        TopAppBar(title = { Text(title, Modifier.semantics { heading() }) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), contentDescription = strings(Str.back)) }
        }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) { content() }
    }
}
