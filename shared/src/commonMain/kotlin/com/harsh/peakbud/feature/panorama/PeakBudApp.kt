package com.harsh.peakbud.feature.panorama

import androidx.compose.ui.window.Dialog
import com.harsh.peakbud.ui.text.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import kotlin.math.roundToInt
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.harsh.peakbud.data.settings.ThemeMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.StringRes
import org.jetbrains.compose.resources.DrawableResource
import com.harsh.peakbud.ui.text.Plurals
import com.harsh.peakbud.resources.Res
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.data.regions.Vicinity
import com.harsh.peakbud.core.projection.CameraPose
import com.harsh.peakbud.core.projection.simplePeakList
import com.harsh.peakbud.feature.camera.AlignmentUi
import com.harsh.peakbud.core.alignment.AlignmentProblem
import com.harsh.peakbud.core.alignment.AlignmentPhase
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.platform.*
import androidx.compose.ui.text.font.FontWeight
import com.harsh.peakbud.ui.theme.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.harsh.peakbud.feature.camera.CameraPanel
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.data.regions.PackKind
import com.harsh.peakbud.data.regions.CoverageInstall
import com.harsh.peakbud.feature.map.CoverageMap
import com.harsh.peakbud.feature.map.ImportProgress
import com.harsh.peakbud.device.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@Composable
fun PeakBudApp(model: PanoramaViewModel = viewModel { PanoramaViewModel() }, readings: DeviceReadings? = null) {
    val strings = rememberTrailStrings()
    val state by model.state.collectAsStateWithLifecycle()
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val compact = window.width > window.height
    var tab by rememberSaveable { mutableIntStateOf(1) }  // open on Home
    // Tabs: 0 Camera (always full screen), 1 Home (landing: the drawn skyline), 2 Peaks, 3 Regions.
    val cameraTab = tab == 0
    // Regions is for downloading: online mode has no use for it.
    val regionsTab = !state.isOnline
    LaunchedEffect(regionsTab) { if (!regionsTab && tab == 3) tab = 1 }
    // Full screen hides navigation but keeps position metadata and an explicit exit control.
    var immersive by rememberSaveable { mutableStateOf(false) }
    // Home's two views: the skyline (what is ahead) or the circle (every peak around you, the way you face at the top).
    var circle by rememberSaveable { mutableStateOf(false) }
    fun showCircle(on: Boolean) {
        if (on == circle) return
        circle = on
        Telemetry.event("home_view", "view" to if (on) "circle" else "skyline")
    }
    // Switching tab leaves full screen; rotating (which recreates the screen) keeps it.
    var fullScreenTabShown by rememberSaveable { mutableIntStateOf(tab) }
    LaunchedEffect(tab) {
        if (tab != fullScreenTabShown) { immersive = false; fullScreenTabShown = tab }
        Telemetry.screen(listOf("camera", "home", "peaks", "regions")[tab])
    }
    PlatformBackHandler(enabled = immersive) { immersive = false }
    PlatformBackHandler(enabled = !immersive && tab != 1) { tab = 1 }
    var cameraFov by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var downloadArea by rememberSaveable { mutableStateOf(false) }
    if (downloadArea) AreaPicker(state.gpsFix?.point, onDismiss = { downloadArea = false }, onDownload = { area -> downloadArea = false; model.downloadArea(area) },
        state = state, peaks = model::searchPeaks)
    var manual by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var tutorial by rememberSaveable { mutableStateOf(false) }
    var selectedPeak by remember { mutableStateOf<PeakView?>(null) }
    var attribution by remember { mutableStateOf<String?>(null) }
    var deletePack by remember { mutableStateOf<RegionPack?>(null) }
    var trekDialog by remember { mutableStateOf<CatalogRegion?>(null) }
    var extendPack by remember { mutableStateOf<RegionPack?>(null) }
    // Opened from the Regions list as its own full-screen page.
    var coverageMap by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val platform = LocalPlatformServices.current
    val device = remember(platform, readings) { readings ?: platform.deviceReadings }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Starts following once at launch (per ViewModel, not per composition) and picks up access granted in Settings.
    val useMyLocation = rememberUseMyLocation(model, state.initialized)
    fun hasLocation() = platform.hasPermission(AppPermission.LOCATION)
    val rotation = rememberDisplayRotation()
    LaunchedEffect(state.followingGps, lifecycle, tab, device) {
        if (state.followingGps && tab <= 1) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            model.refreshFixAge()
            launch { device.fixes().collect(model::gps) }
            launch { while (true) { delay(5000); model.refreshFixAge() } }
        }
    }
    LaunchedEffect(state.followingCompass, rotation, lifecycle, tab, device) {
        if (state.followingCompass && tab <= 1) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            device.poses(rotation).collect(model::pose)
        }
    }
    LaunchedEffect(tab, state.activePack?.key, state.initialized, state.isDemo) {
        if (cameraTab && state.initialized && !state.isDemo) {
            model.startCameraTracking()
            if (!state.followingGps && hasLocation()) model.startGps()
        }
    }
    // Partial scenes arrive while distant peaks are checked; only a new viewpoint closes the open peak.
    LaunchedEffect(state.scene?.observer) { selectedPeak = null }
    LaunchedEffect(selectedPeak?.peak?.id) { selectedPeak?.let { Telemetry.event("peak_open", "visibility" to it.visibility.name.lowercase(), "from" to listOf("camera", "home", "peaks", "regions")[tab]) } }
    /**
     * "Use my location" never turns location off: people tap it to find themselves again, so when already following it
     * asks for a fresh fix and recentres on it. Location following ends by choosing a spot instead.
     */
    fun gps() {
        useMyLocation()  // demo mode never uses the real location
    }
    var locationDetails by rememberSaveable { mutableStateOf(false) }
    // The skyline is recorded into a layer so Share (in Home's menu) saves exactly what is on screen.
    val viewLayer = androidx.compose.ui.graphics.rememberGraphicsLayer()
    var homeInfo by rememberSaveable { mutableStateOf(false) }
    val openPhoto = com.harsh.peakbud.platform.rememberPhotoPicker(model.photos::open)
    val shareBrand = com.harsh.peakbud.feature.share.ShareBrand(strings(Str.app_name), painterResource(Res.drawable.ic_logo_mark))
    val shareText = com.harsh.peakbud.ui.theme.rememberCanvasText()
    val shareDensity = androidx.compose.ui.platform.LocalDensity.current
    fun shareView() {
        Telemetry.event("share_view")
        val directionAndDate = strings(Str.bearing_with_cardinal, state.heading.toInt(), cardinal(state.heading, strings)) + " · " + platform.formatDate(currentTimeMillis())
        val details = shareDetails(state, strings, directionAndDate)
        scope.launch {
            runCatching {
                val view = com.harsh.peakbud.platform.softwareCopy(viewLayer.toImageBitmap())
                val image = com.harsh.peakbud.feature.share.composeSharedView(view, details, shareBrand, shareText, shareDensity)
                platform.shareImage(image, listOf(shareBrand.name, details.first, details.second).filter { it.isNotEmpty() }.joinToString(" · "))
            }.onFailure { Telemetry.error("share view", it) }
        }
    }
    val homeSubtitle = homeSubtitle(state)
    // Light status-bar icons over the camera, dark ones over the paper background.
    val lightChrome = !cameraTab && MaterialTheme.colorScheme.background.luminance() > .5f
    // Camera and Home both have a full-screen mode: system bars, header and tab bar give way to the view.
    val fullScreen = fullScreenTab(tab, immersive)
    SystemBarsEffect(lightChrome, immersive = fullScreen)
    // Home's header sits on the top of the sky, so the view seems to fill the screen with no seam under the header.
    val homeSky = LocalTrailSceneColors.current.skyTop
    // iOS: the system tab bar (Liquid Glass) replaces the floating bar and the rail, at the bottom in both orientations.
    val nativeBar = nativeTabBar(listOf(NativeTab(strings(Str.camera), "camera"), NativeTab(strings(Str.home), "house"),
        NativeTab(strings(Str.peaks), "mountain.2"), NativeTab(strings(Str.regions), "map")).take(if (regionsTab) 4 else 3), tab.coerceAtMost(if (regionsTab) 3 else 2), visible = !fullScreen,
        accent = TrailLightColors.primary, darkAccent = TrailDarkColors.primary, onSelect = { tab = it },
        dark = cameraTab || MaterialTheme.colorScheme.background.luminance() < .5f)
    val rail = compact && nativeBar == null
    Box(Modifier.fillMaxSize().background(if (cameraTab) Color.Black else if (tab == 1 && !state.noRegion) homeSky else MaterialTheme.colorScheme.background)) {
        // Space the floating tab bar occupies above the system navigation bar.
        // Portrait: floating bar at the bottom. Landscape: a vertical rail on the left so the scene keeps its height.
        val railSpace = if (rail) TrailSize.tabWidth + TrailSpace.lg + WindowInsets.displayCutout.asPaddingValues().calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) else TrailSpace.none
        val barSpace = nativeBar ?: if (compact) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + TrailSpace.sm
            else TrailSize.bottomBarClearance + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        if (cameraTab) CameraTab(state, model, cameraFov, barSpace, railSpace, compact, immersive, bottomBar = nativeBar != null, onImmersive = { immersive = it }, onFov = { cameraFov = it },
            onRegions = { tab = 3 }, onGps = ::gps, onSettings = { settings = true }, onPeak = { selectedPeak = it })
        else if (tab == 1 && fullScreen) PanoramaPanel(state, model, viewLayer, Modifier.fillMaxSize(), { tab = 3 }, ::gps, { manual = true },
            onShare = ::shareView, onInfo = { homeInfo = true }, fullScreen = true, onFullScreen = { immersive = it }, circle = circle, onCircle = ::showCircle) { selectedPeak = it }
        else {
        // Home: the skyline runs edge to edge and under the tab bar; only the header keeps the side margins.
        val home = tab == 1
        // Landscape with the bottom tab bar (iOS): no rail, so keep lists and the header clear of the Dynamic Island.
        val sideInsets = if (compact && nativeBar != null) WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal) else WindowInsets(0)
        val margins = Modifier.windowInsetsPadding(if (home) sideInsets else WindowInsets(0)).padding(horizontal = if (home) TrailSpace.lg else TrailSpace.none)
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(start = railSpace).windowInsetsPadding(if (home) WindowInsets(0) else sideInsets)
            .padding(horizontal = if (home) TrailSpace.none else TrailSpace.lg)
            .padding(bottom = if (!home && rail) barSpace else TrailSpace.none),
            verticalArrangement = Arrangement.spacedBy(if (compact) TrailSpace.sm else TrailSpace.md)) {
            AppHeader(compact, when (tab) { 1 -> headerStatus(state, strings); 2 -> strings(Str.peaks); else -> strings(Str.regions) }, when (tab) {
                2 -> if (state.noRegion) strings(Str.peaks_pick_a_hiking_area_to_start) else if (state.isDemo) strings(Str.peaks_demo_landscape)
                    else if (state.preferences.simpleMode) strings(Str.peaks_in_view_from_here) else strings(Str.peaks_within_km_of_this_spot , roundedDistance(viewRange(state) ?: 0.0, state, strings))
                3 -> strings(Str.hiking_areas_download_once_works_offline)
                else -> homeSubtitle
            }, onContext = if (home && !state.noRegion && !state.isDemo) ({ locationDetails = true }) else null, modifier = margins,
                actions = {
                    // Skyline or circle: one quiet icon showing the view it switches to.
                    if (home && state.scene != null) IconButton(onClick = { showCircle(!circle) }) {
                        Icon(painterResource(if (circle) Res.drawable.ic_landscape else Res.drawable.ic_circle_view),
                            contentDescription = strings(if (circle) Str.show_skyline_view else Str.show_circle_view), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (home && (state.scene != null || !state.isDemo && !state.noRegion)) HomeMenu(state, onShare = ::shareView, onViewpoint = { manual = true },
                        onInfo = { homeInfo = true }, onFullScreen = { immersive = true }, onFarther = model::seeFarther, onPhoto = openPhoto)
                }) { settings = true }
            when (tab) {
                // The bearing is on the skyline's compass ruler and location detail sits behind the header, so the skyline
                // gets the whole height.
                1 -> PanoramaPanel(state, model, viewLayer, Modifier.fillMaxWidth().weight(1f), { tab = 3 }, ::gps, { manual = true },
                    onShare = ::shareView, onInfo = { homeInfo = true }, bottomInset = barSpace, onFullScreen = { immersive = it }, circle = circle, onCircle = ::showCircle,
                    notice = { NoticeStack(state, model, home = true, onDownloads = { tab = 3 }.takeIf { regionsTab }) }) { selectedPeak = it }
                2 -> PeakList(state, Modifier.weight(1f), barSpace, onOnline = model::goOnline) { selectedPeak = it }
                3 -> {
                    val cell = state.gpsFix?.point?.let { (it.latitude * 100).toInt() to (it.longitude * 100).toInt() }
                    LaunchedEffect(cell, state.catalog.size, state.placeName) { model.planNearby() }
                    Regions(state, Modifier.weight(1f), barSpace, model::downloadRegion,
                    { model.selectRegion(it); tab = 1 }, { deletePack = it }, { pack -> scope.launch { attribution = runCatching { model.attribution(pack) }.getOrDefault(strings(Str.credits_couldn_t_be_loaded)) } }, model::cancelImport,
                    model::discardDownload, { downloadArea = true }, { coverageMap = true }, simple = state.preferences.simpleMode, onTrek = { trekDialog = it }) { extendPack = it }
                }
            }
        }
        }
        // Peaks and Regions: the same single notice, floating just above the tab bar.
        if (!cameraTab && tab != 1) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = railSpace).padding(horizontal = TrailSpace.lg)
            .padding(bottom = barSpace + TrailSpace.sm), contentAlignment = Alignment.BottomCenter) { NoticeStack(state, model, home = false, onDownloads = { tab = 3 }.takeIf { regionsTab && tab != 3 }) }
        if (rail) AnimatedVisibility(!fullScreen, Modifier.align(Alignment.CenterStart),
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInHorizontally { -it / 2 },
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutHorizontally { -it / 2 }) {
            TabRail(tab, cameraTab, regionsTab, { tab = it }, Modifier.displayCutoutPadding().padding(start = TrailSpace.sm))
        } else if (nativeBar == null) AnimatedVisibility(!fullScreen, Modifier.align(Alignment.BottomCenter),
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 2 },
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { it / 2 }) {
            FloatingTabBar(tab, cameraTab, regionsTab, { tab = it }, Modifier.navigationBarsPadding().padding(bottom = TrailSpace.md))
        }
    }
    com.harsh.peakbud.feature.photo.PhotoLabelHost(state, model)
    if (homeInfo) HomeInfoDialog(state.preferences.simpleMode) { homeInfo = false }
    if (locationDetails) LocationDetailsDialog(state, onLocate = { locationDetails = false; gps() }) { locationDetails = false }
    // A place another app sent opens "Choose a spot" with it filled in, once the first-launch walkthrough is out of the way.
    var sent by rememberSaveable { mutableStateOf<String?>(null) }
    val incoming by com.harsh.peakbud.platform.IncomingLinks.pending.collectAsStateWithLifecycle()
    val photoAsks by com.harsh.peakbud.platform.IncomingLinks.photoAsks.collectAsStateWithLifecycle()
    LaunchedEffect(incoming, photoAsks, state.initialized, state.tutorialSeen) {
        if (incoming != null && !photoAsks && state.initialized && state.tutorialSeen == true) {
            sent = incoming; com.harsh.peakbud.platform.IncomingLinks.taken()
            selectedPeak = null; tab = 1; manual = true
        }
    }
    if (manual) SpotPicker(state, model, sent = sent, onDismiss = { manual = false; sent = null }, onShowPeak = { peak ->
        model.focus(peak.peak.id); model.pan(Geography.wrap180(peak.bearingDeg - state.heading)); manual = false; sent = null })
    if (coverageMap) CoverageMapScreen(state, model, onDelete = { deletePack = it }) { coverageMap = false }
    if (settings) SettingsDialog(state, model, onTutorial = { settings = false; tutorial = true }) { settings = false }
    // First launch: show the walkthrough once; finishing or skipping it is saved in DataStore.
    LaunchedEffect(state.tutorialSeen) { if (state.tutorialSeen == false) tutorial = true }
    if (tutorial) com.harsh.peakbud.feature.tutorial.TutorialScreen(state.preferences) { tutorial = false; model.markTutorialSeen() }
    selectedPeak?.let { peak ->
        AlertDialog(onDismissRequest = { selectedPeak = null }, containerColor = MaterialTheme.colorScheme.surface, title = { Text(peak.peak.name) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
                Text(peak.peak.publishedHeightM?.let { height(it, state, strings) } ?: strings(Str.height_unknown), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                    listOfNotNull(strings(Str.away , distance(peak.distanceM, state, strings)), strings(Str.bearing_with_cardinal , peak.bearingDeg.toInt(), cardinal(peak.bearingDeg, strings)),
                        peak.elevationDeg?.let { angleText(it, strings) }).forEach {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Text(it, Modifier.padding(horizontal = TrailSpace.md, vertical = TrailSpace.xs), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                // Simple mode shows only peaks in view, so a visibility pill would say the same thing every time.
                if (!state.preferences.simpleMode) StatusPill(visibilityName(peak.visibility, strings), when (peak.visibility) {
                    Visibility.TERRAIN_VISIBLE -> MaterialTheme.colorScheme.primary; Visibility.UNCERTAIN -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant })
                Text(peakReason(peak, strings), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { Telemetry.event("open_in_maps"); platform.openInMaps(peak.peak.point, peak.peak.name) }, contentPadding = PaddingValues(0.dp)) {
                    Icon(painterResource(Res.drawable.ic_map), null, Modifier.padding(end = TrailSpace.sm).size(18.dp)); Text(strings(Str.open_in_maps))
                }
                Text(strings(Str.nsource , coordinate(peak.peak.point.latitude), coordinate(peak.peak.point.longitude), peak.peak.source), style = MaterialTheme.typography.bodySmall)
                peak.geometryHeightM?.let { Text(strings(Str.the_map_puts_the_ground_here_at_the_official_summit_height_may_differ , height(it, state, strings)), style = MaterialTheme.typography.bodySmall) }
            }
        }, confirmButton = {
            Row {
                TextButton(onClick = { model.focus(peak.peak.id); selectedPeak = null; tab = 0 }) { Text(strings(Str.find_in_camera)) }
                TextButton(onClick = { model.focus(peak.peak.id); model.pan(Geography.wrap180(peak.bearingDeg - state.heading)); selectedPeak = null; tab = 1 }) { Text(strings(Str.show_on_home)) }
            }
        }, dismissButton = {
            // The focused peak stays ringed until it is closed here.
            if (state.focusedPeakId == peak.peak.id) TextButton(onClick = { model.focus(null); selectedPeak = null }) { Text(strings(Str.stop_showing)) }
            else TextButton(onClick = { selectedPeak = null }) { Text(strings(Str.close)) }
        })
    }
    attribution?.let { text ->
        // The readable credits first; the full record (file URLs, hashes) on request.
        var fullRecord by remember(text) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { attribution = null }, containerColor = MaterialTheme.colorScheme.surface, title = { Text(strings(Str.map_and_peak_credits)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (fullRecord) text else com.harsh.peakbud.data.regions.CreditsText.readable(text), style = if (fullRecord) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { fullRecord = !fullRecord }, contentPadding = PaddingValues(TrailSpace.none)) { Text(strings(if (fullRecord) Str.credits_show_summary else Str.credits_show_full_record)) }
            }
        }, confirmButton = { TextButton(onClick = { attribution = null }) { Text(strings(Str.done)) } }) }
    extendPack?.let { pack ->
        // Traces sight lines over 150 km, so it is worked out off the main thread; from where you are if you're in this area.
        val from = state.point.takeIf { state.activePack?.key == pack.key }
        val lookup by produceState<Pair<com.harsh.peakbud.data.regions.FarViewPlan?, Boolean>>(null to true, pack.key, state.packs) { value = model.planFarView(pack, from) to false }
        val (plan, working) = lookup
        ExtendViewDialog(pack, plan, working, plan?.let { wholeDistance(it.reachM, state, strings) }, { extendPack = null }) { extendPack = null; model.extendView(it) }
    }
    trekDialog?.let { region -> TrekDialog(region, state, model, onDismiss = { trekDialog = null }) }
    deletePack?.let { pack -> AlertDialog(onDismissRequest = { deletePack = null }, containerColor = MaterialTheme.colorScheme.surface, title = { Text(strings(Str.delete , if (pack.kind == PackKind.FAR) strings(Str.far_view_name, pack.name) else pack.name)) }, text = { Text(strings(Str.its_maps_and_peak_names_will_be_removed_from_this_phone_you_can_download_it)) }, confirmButton = { TextButton(onClick = { model.deleteRegion(pack); deletePack = null }) { Text(strings(Str.delete_2)) } }, dismissButton = { TextButton(onClick = { deletePack = null }) { Text(strings(Str.keep)) } }) }
}

/**
 * Full-screen camera tab. The preview fills the display; controls float above it on translucent pills,
 * following AR conventions (PeakFinder, Star Walk, Apple HIG): status at the top, area and navigation at
 * the bottom, fine adjustment behind the heading chip and by dragging the view.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CameraTab(state: PanoramaState, model: PanoramaViewModel, cameraFov: Pair<Double, Double>?, barSpace: Dp, railSpace: Dp, landscape: Boolean, immersive: Boolean,
                      bottomBar: Boolean,
                      onImmersive: (Boolean) -> Unit, onFov: (Pair<Double, Double>?) -> Unit, onRegions: () -> Unit, onGps: () -> Unit,
                      onSettings: () -> Unit, onPeak: (PeakView) -> Unit) {
    val strings = rememberTrailStrings()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var sheet by rememberSaveable { mutableStateOf(false) }
    // Drag-to-nudge bookkeeping: where the gesture started (for Undo) and the last whole degree (for haptic ticks).
    var dragStart by remember { mutableStateOf<Double?>(null) }
    var shifted by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(shifted) { if (shifted != null) { kotlinx.coroutines.delay(8000); shifted = null } }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val topBar = statusTop + TrailSize.cameraBarClearance
    val showControls = !immersive
    // Simple mode keeps automatic alignment (compass, Align with camera) but not the manual nudge tools.
    val simple = state.preferences.simpleMode
    val realAlignment by model.alignment.ui.collectAsStateWithLifecycle()
    // Demo mode: no camera. Pre-rendered footage of the made-up range, and a scripted "Align with camera".
    val demo = state.isDemo
    val demoStory = remember { androidx.compose.animation.core.Animatable(0f) }
    var demoPhase by remember { mutableStateOf(AlignmentPhase.SENSOR) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(demo) { if (!demo) { demoPhase = AlignmentPhase.SENSOR; demoStory.snapTo(0f) } }
    val alignment = if (demo) AlignmentUi(demoPhase, if (demoPhase == AlignmentPhase.ALIGNED) com.harsh.peakbud.core.alignment.AlignmentCorrection(0.0, 0.0) else null)
        else realAlignment
    val startAlign: () -> Unit = if (demo) ({
        scope.launch {
            demoStory.snapTo(0f); demoPhase = AlignmentPhase.ALIGNING
            demoStory.animateTo(1f, androidx.compose.animation.core.tween(4_500, easing = androidx.compose.animation.core.LinearEasing))
            demoPhase = AlignmentPhase.ALIGNED
        }
    }) else ({ model.startAlignment(cameraFov?.first) })
    val resetAlign: () -> Unit = if (demo) ({ scope.launch { demoStory.snapTo(0f); demoPhase = AlignmentPhase.SENSOR } }) else model::resetAlignment
    // Prepare the terrain prediction in the background once camera geometry and a heading are known, after the peak
    // calculation finishes so the two do not compete for the CPU. Tapping Align earlier builds it immediately.
    val headingBucket = state.cameraPose?.heading?.let { (it / 20).toInt() }
    LaunchedEffect(state.point, state.activePack?.key, cameraFov?.first?.toInt(), headingBucket, state.calculating) {
        if (!state.calculating && !demo) model.prefetchAlignment(cameraFov?.first)
    }
    val pose = if (demo) CameraPose(state.heading, 0.0, 0.0) else alignment.pose(state.cameraPose)
    val photos = com.harsh.peakbud.feature.camera.rememberPhotoCapture()
    Box(Modifier.fillMaxSize()) {
        if (demo) com.harsh.peakbud.feature.tutorial.DemoCamera(state.scene, Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onImmersive(!immersive) } },
            com.harsh.peakbud.feature.tutorial.CameraDemo.ALIGN, storyProgress = demoStory.value, showPill = false, useFeet = state.preferences.useFeet)
        else CameraPanel(state, Modifier.fillMaxSize(), onRegions, onGps, model::startCameraTracking, onFov, fullScreen = true,
            pose = pose, aligned = alignment.aligned, hiddenPeaks = alignment.hiddenByForeground,
            alignment = model.alignment, rawPose = { model.state.value.cameraPose }, capture = photos,
            safeTop = if (showControls) topBar else statusTop + TrailSize.touchTarget,
            // Landscape with the tab bar at the bottom (iOS): the bar alone, the actions sit at the end edge above it.
            safeBottom = if (showControls && landscape && bottomBar) barSpace + TrailSize.cameraBarClearance
                else (if (showControls) barSpace + (if (landscape) TrailSize.cameraBarClearance else TrailSize.chip)
                else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + (if (landscape || demo) TrailSpace.none else TrailSize.chip)) + TrailSize.cameraBarClearance,
            onBackgroundTap = { onImmersive(!immersive) },
            onDragNudge = { degrees ->
                if (simple) return@CameraPanel
                if (dragStart == null) dragStart = state.labelTrim
                val before = kotlin.math.floor(state.labelTrim)
                model.trimCompass(degrees)
                if (kotlin.math.floor(state.labelTrim + degrees) != before) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
            },
            onDragEnd = { dragStart?.let { shifted = it }; dragStart = null },
            onOnline = model::goOnline,
            onPeak = { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.ContextClick); onPeak(it) })
        AnimatedVisibility(showControls, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                // Gradient scrims keep white controls legible over snow and sky without boxing in the scene.
                Box(Modifier.fillMaxWidth().height(statusTop + TrailSize.cameraScrimDepth).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(TrailCameraColors.scrim, Color.Transparent))))
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(barSpace + TrailSize.cameraScrimDepth).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .5f)))))
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = railSpace).padding(horizontal = TrailSpace.lg, vertical = TrailSpace.sm), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                    Box(Modifier.fillMaxWidth()) {
                        LocationChip(state, Modifier.align(Alignment.CenterStart)) { if (!demo) sheet = true }
                        HeadingChip(state, pose, alignment.aligned, Modifier.align(Alignment.Center)) { sheet = true }
                        GlassIconButton(Res.drawable.ic_settings, strings(Str.settings), Modifier.align(Alignment.CenterEnd), onSettings)
                    }
                    if (state.followingCompass && state.cameraPose != null && !state.poseReliable)
                        GlassPill(color = TrailCameraColors.warningSurface) { Text(strings(Str.compass_unsteady_wave_your_phone_in_a_figure_eight), style = MaterialTheme.typography.labelMedium) }
                }
                // Landscape: actions sit in the bottom-right corner, clear of the scene's centre and the left rail.
                Column(if (landscape && bottomBar) Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                        .padding(end = TrailSpace.lg, bottom = barSpace + TrailSize.touchTarget + TrailSpace.md)
                    else if (landscape) Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = TrailSpace.lg, bottom = TrailSize.cameraBarClearance + TrailSpace.lg)
                    else Modifier.align(Alignment.BottomCenter).padding(bottom = barSpace + TrailSize.cameraBarClearance + TrailSpace.xs),
                    horizontalAlignment = if (landscape) Alignment.End else Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                    // Undo sits above Align: the column is anchored at the bottom, so the chip going away never moves Align
                    // under a finger reaching for Undo.
                    shifted?.let { start ->
                        GlassPill(Modifier.padding(start = TrailSpace.lg, end = TrailSpace.xs)) {
                            Text(strings(Str.labels_shifted , signedDegrees(state.labelTrim, strings)), style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = { model.trimCompass(start - state.labelTrim); shifted = null }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text(strings(Str.undo)) }
                        }
                    }
                    // Aligning by the skyline needs a downloaded area's terrain.
                    if (state.isOnline) MaterialTheme(colorScheme = com.harsh.peakbud.ui.simple.theme.SlateDarkColors) {
                        OnlineControls(state, model::goOffline, { model.updatePreferences(state.preferences.copy(onlineRangeKm = it)) }, color = MaterialTheme.colorScheme.surface.copy(alpha = .6f))
                    }
                    else AlignControl(alignment, showHiddenCount = !simple, onAlign = startAlign, onReset = resetAlign)
                    if (!state.isOnline) Row(Modifier.clip(CircleShape).clickable(onClick = onRegions).padding(horizontal = TrailSpace.md, vertical = TrailSpace.sm), verticalAlignment = Alignment.CenterVertically) {
                        Text(state.activePack?.name ?: if (state.isDemo) strings(Str.demo_landscape) else strings(Str.choose_a_hiking_area), style = MaterialTheme.typography.labelLarge, color = Color.White)
                        Icon(painterResource(Res.drawable.ic_expand_more), null, Modifier.size(TrailSize.iconSmall), tint = Color.White.copy(alpha = .8f))
                    }
                }
            }
        }
        // Coordinates and altitude live in the compass sheet ("Your position"), not over the view.
        if (showControls) GlassIconButton(Res.drawable.ic_fullscreen, strings(Str.enter_full_screen),
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = TrailSpace.lg, bottom = barSpace)) { onImmersive(true) }
        if (immersive) GlassIconButton(Res.drawable.ic_fullscreen_exit, strings(Str.exit_full_screen),
            Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(TrailSpace.lg)) { onImmersive(false) }
        // Photos are taken in full screen only, where the view is clear of controls: bottom centre, or the end edge in landscape.
        if (immersive && !demo) com.harsh.peakbud.feature.camera.CameraShutter(photos, state, onOpenPhoto = com.harsh.peakbud.platform.rememberPhotoPicker(model.photos::open), modifier =
            (if (landscape) Modifier.align(Alignment.CenterEnd) else Modifier.align(Alignment.BottomCenter))
                .windowInsetsPadding(WindowInsets.safeDrawing).padding(if (landscape) PaddingValues(end = TrailSpace.lg) else PaddingValues(bottom = TrailSpace.lg)),
            vertical = landscape)
    }
    if (sheet) ModalBottomSheet(onDismissRequest = { sheet = false }, sheetState = rememberModalBottomSheetState(),
        containerColor = MaterialTheme.colorScheme.background) {
        TrailSystemBars(MaterialTheme.colorScheme.background.luminance() > .5f)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = TrailSpace.sheet).padding(bottom = TrailSpace.xl), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Text(state.cameraPose?.heading?.let { strings(Str.pointing , it.toInt().toString().padStart(3, '0'), cardinal(it, strings)) } ?: strings(Str.compass), style = MaterialTheme.typography.titleLarge)
            Text(when {
                !state.followingCompass -> strings(Str.the_compass_is_off_turn_it_on_so_labels_follow_where_you_point)
                !state.poseReliable -> state.compassStatus ?: strings(Str.the_compass_is_unsteady_move_away_from_metal_and_wave_your_phone_in_a_figure)
                else -> strings(Str.the_compass_is_steady_and_labels_follow_where_you_point)
            }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!simple) SectionLabel(strings(Str.line_up_labels))
            if (!simple) SettingsGroup {
                Column(Modifier.padding(TrailSpace.lg), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
                    Text(strings(Str.if_labels_sit_beside_the_real_peaks_shift_them_here_or_drag_the_camera_view), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        FilledTonalIconButton(onClick = { model.trimCompass(-1.0); haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick) },
                            modifier = Modifier.size(TrailSize.touchTarget)) { Text(strings(Str.nudge_left), style = MaterialTheme.typography.labelLarge) }
                        Text(if (state.labelTrim == 0.0) strings(Str.not_shifted) else signedDegrees(state.labelTrim, strings), style = MaterialTheme.typography.titleMedium)
                        FilledTonalIconButton(onClick = { model.trimCompass(1.0); haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick) },
                            modifier = Modifier.size(TrailSize.touchTarget)) { Text(strings(Str.nudge_right), style = MaterialTheme.typography.labelLarge) }
                        TextButton(enabled = state.labelTrim != 0.0, onClick = { model.resetTrim(); haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm) }) { Text(strings(Str.reset)) }
                    }
                }
            }
            SectionLabel(strings(Str.your_position))
            SettingsGroup { Box(Modifier.padding(TrailSpace.lg)) { LocationDetails(state, cameraMode = true) } }
        }
    }
}

fun signedDegrees(value: Double, strings: TrailStrings) = strings(Str.signed_angle, if (value > 0) "+" else if (value < 0) "−" else "", kotlin.math.abs(value))

/** Top-left: location accuracy at a glance. */
@Composable
private fun LocationChip(state: PanoramaState, modifier: Modifier, onClick: () -> Unit) {
    val strings = rememberTrailStrings()
    val text = when {
        state.isDemo -> strings(Str.demo)
        !state.followingGps -> strings(Str.off)
        state.gpsFresh && state.gpsFix != null -> height(state.gpsFix!!.accuracyM.toDouble(), state, strings)
        else -> strings(Str.finding)
    }
    Surface(onClick = onClick, modifier = modifier.heightIn(min = TrailSize.touchTarget).semantics { contentDescription = strings(Str.location_show_details , state.gpsStatus ?: text) },
        shape = CircleShape, color = TrailCameraColors.scrim, contentColor = Color.White) {
        Row(Modifier.padding(horizontal = TrailSpace.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            if (!state.isDemo && state.followingGps && !state.gpsFresh) CircularProgressIndicator(Modifier.size(TrailSize.iconSmall), color = Color.White, strokeWidth = TrailStroke.normal)
            else Icon(painterResource(Res.drawable.ic_my_location), null, Modifier.size(TrailSize.iconSmall))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Top-centre: heading with a status dot (green steady, amber unsteady, white ring when labels are shifted). */
@Composable
private fun HeadingChip(state: PanoramaState, pose: CameraPose?, aligned: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val strings = rememberTrailStrings()
    val heading = pose?.heading
    val dot = when { aligned -> TrailCameraColors.alignedRing; !state.followingCompass || heading == null -> Color.White.copy(alpha = .5f); !state.poseReliable -> TrailCameraColors.uncertain; else -> TrailCameraColors.steady }
    Surface(onClick = onClick, modifier = modifier.heightIn(min = TrailSize.touchTarget).semantics { contentDescription = strings(Str.heading_degrees_compass_and_label_settings , heading?.toInt() ?: strings(Str.unknown)) },
        shape = CircleShape, color = TrailCameraColors.scrim, contentColor = Color.White) {
        Row(Modifier.padding(horizontal = TrailSpace.lg), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Box(Modifier.size(TrailSpace.sm).clip(CircleShape).background(dot)
                .then(if (state.labelTrim != 0.0) Modifier.border(TrailStroke.selected, Color.White, CircleShape) else Modifier))
            Text(heading?.let { strings(Str.bearing_with_cardinal , it.toInt().toString().padStart(3, '0'), cardinal(it, strings)) } ?: strings(Str.heading_pending), style = MaterialTheme.typography.titleSmall)
        }
    }
}

/**
 * "Align with camera" and its states. Short labels only: Aligning, Aligned, Couldn't match this view, with one reason
 * line and a single action. Manual nudging stays available as the fallback and replaces alignment when used.
 */
@Composable
private fun AlignControl(ui: AlignmentUi, showHiddenCount: Boolean, onAlign: () -> Unit, onReset: () -> Unit) {
    val strings = rememberTrailStrings()
    val white = ButtonDefaults.textButtonColors(contentColor = Color.White)
    androidx.compose.animation.AnimatedContent(ui.phase, label = "align") { phase ->
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
            when (phase) {
                AlignmentPhase.SENSOR -> GlassPill(Modifier.clickable(onClick = onAlign).semantics { role = Role.Button }) {
                    Icon(painterResource(Res.drawable.ic_landscape), null, Modifier.size(TrailSize.iconSmall))
                    Spacer(Modifier.width(TrailSpace.sm))
                    Text(strings(Str.align_with_camera), style = MaterialTheme.typography.labelLarge)
                }
                AlignmentPhase.ALIGNING -> GlassPill(Modifier.padding(end = TrailSpace.xs)) {
                    CircularProgressIndicator(Modifier.size(TrailSize.iconSmall), color = Color.White, strokeWidth = TrailStroke.selected)
                    Spacer(Modifier.width(TrailSpace.sm))
                    Text(strings(if (ui.preparing) Str.reading_the_terrain else Str.aligning), style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = onReset, colors = white) { Text(strings(Str.cancel)) }
                }
                AlignmentPhase.ALIGNED -> GlassPill(Modifier.padding(end = TrailSpace.xs)) {
                    Box(Modifier.size(TrailSpace.sm).clip(CircleShape).background(TrailCameraColors.alignedRing))
                    Spacer(Modifier.width(TrailSpace.sm))
                    Text(strings(Str.aligned_with_camera), style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = onReset, colors = white) { Text(strings(Str.reset)) }
                }
                AlignmentPhase.FAILED, AlignmentPhase.LOST -> {
                    GlassPill(Modifier.padding(end = TrailSpace.xs), color = TrailCameraColors.warningSurface) {
                        Text(strings(if (phase == AlignmentPhase.LOST) Str.alignment_lost else Str.couldnt_match_this_view), style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = onAlign, colors = white) { Text(strings(Str.retry)) }
                    }
                    Text(if (phase == AlignmentPhase.LOST) strings(Str.alignment_lost_hint) else strings(alignmentProblemText(ui.problem)),
                        style = MaterialTheme.typography.labelMedium, color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.widthIn(max = TrailSize.noticeWidth).background(TrailCameraColors.scrim, MaterialTheme.shapes.small).padding(horizontal = TrailSpace.md, vertical = TrailSpace.xs))
                }
            }
            if (showHiddenCount && ui.aligned && ui.hiddenByForeground.isNotEmpty()) Text(strings(Str.peaks_hidden_by_foreground, ui.hiddenByForeground.size),
                style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .85f))
        }
    }
}

internal fun alignmentProblemText(problem: AlignmentProblem?): StringRes = when (problem) {
    AlignmentProblem.NO_CLEAR_SKY -> Str.align_problem_no_clear_sky
    AlignmentProblem.NOT_ENOUGH_SHAPE -> Str.align_problem_not_enough_shape
    AlignmentProblem.NO_TERRAIN -> Str.align_problem_no_terrain
    AlignmentProblem.NO_CLEAR_MATCH -> Str.align_problem_no_clear_match
    AlignmentProblem.HOLD_UPRIGHT -> Str.align_problem_hold_upright
    AlignmentProblem.MOVING -> Str.align_problem_moving
    AlignmentProblem.ROUGH_LOCATION -> Str.align_problem_rough_location
    AlignmentProblem.NO_CAMERA -> Str.align_problem_no_camera
    AlignmentProblem.NO_SKYLINE, null -> Str.align_problem_no_skyline
}

@Composable
private fun GlassIconButton(icon: DrawableResource, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = TrailCameraColors.scrim, contentColor = Color.White, modifier = modifier.size(TrailSize.touchTarget)) {
        Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), contentDescription = description, Modifier.size(TrailSize.iconMedium)) }
    }
}

@Composable
private fun GlassPill(modifier: Modifier = Modifier, color: Color = TrailCameraColors.scrim, content: @Composable RowScope.() -> Unit) {
    Surface(shape = CircleShape, color = color, contentColor = Color.White) {
        Row(modifier.heightIn(min = TrailSize.readout).padding(horizontal = TrailSpace.lg), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

/**
 * Screen title (on Home, the place) with one quiet line under it, an optional menu and Settings. No logo tile or
 * tinted buttons: the view, not the chrome, is what people look at.
 */
@Composable
private fun AppHeader(compact: Boolean, title: String, context: String?, onContext: (() -> Unit)? = null, modifier: Modifier = Modifier,
                      actions: @Composable RowScope.() -> Unit = {}, onSettings: () -> Unit) {
    val strings = rememberTrailStrings()
    Row(modifier.fillMaxWidth().padding(top = if (compact) TrailSpace.xs else TrailSpace.sm, bottom = TrailSpace.xxs), verticalAlignment = Alignment.CenterVertically) {
        // On Home the title block opens Location details; the whole block is the (48 dp tall) target.
        Column(Modifier.weight(1f).heightIn(min = TrailSize.touchTarget).clip(MaterialTheme.shapes.small)
            .then(if (onContext != null) Modifier.clickable(onClickLabel = strings(Str.location_details), role = Role.Button, onClick = onContext) else Modifier),
            verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f, fill = false), style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (onContext != null) Icon(painterResource(Res.drawable.ic_expand_more), null, Modifier.padding(start = TrailSpace.xxs).size(TrailSize.iconMedium), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!context.isNullOrBlank()) Text(context, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
        IconButton(onClick = onSettings) { Icon(painterResource(Res.drawable.ic_settings), contentDescription = strings(Str.settings), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Home's occasional actions (full screen, share, choose a spot, what the view shows), kept out of the view itself. */
@Composable
private fun HomeMenu(state: PanoramaState, onShare: () -> Unit, onViewpoint: () -> Unit, onInfo: () -> Unit, onFullScreen: () -> Unit,
                     onFarther: () -> Unit, onPhoto: () -> Unit) {
    val strings = rememberTrailStrings()
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(painterResource(Res.drawable.ic_more_vert), contentDescription = strings(Str.more_view_options), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        ViewMenu(open, { open = false }, state, onShare, onViewpoint, onInfo, onFullScreen, onFarther, onPhoto)
    }
}

@Composable
private fun ViewMenu(open: Boolean, onClose: () -> Unit, state: PanoramaState, onShare: () -> Unit, onViewpoint: () -> Unit, onInfo: () -> Unit,
                     onFullScreen: (() -> Unit)? = null, onFarther: (() -> Unit)? = null, onPhoto: (() -> Unit)? = null) {
    val strings = rememberTrailStrings()
    DropdownMenu(open, onClose, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surface) {
        if (onFullScreen != null && state.scene != null) DropdownMenuItem(text = { Text(strings(Str.enter_full_screen)) },
            leadingIcon = { Icon(painterResource(Res.drawable.ic_fullscreen), null) }, onClick = { onClose(); onFullScreen() })
        if (state.scene != null) DropdownMenuItem(text = { Text(strings(Str.share_view)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_share), null) },
            onClick = { onClose(); onShare() })
        if (!state.isDemo && !state.preferences.simpleMode) DropdownMenuItem(text = { Text(strings(Str.choose_spot)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_pin_drop), null) },
            trailingIcon = if (!state.followingGps) ({ Icon(painterResource(Res.drawable.ic_check_circle), null, tint = MaterialTheme.colorScheme.primary) }) else null,
            onClick = { onClose(); onViewpoint() })
        if (onPhoto != null) DropdownMenuItem(text = { Text(strings(Str.photo_names)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_image), null) },
            onClick = { onClose(); onPhoto() })
        // Mountains beyond the area that may be in view from here (the Home offer, asked for again).
        if (onFarther != null && state.scene != null && !state.isDemo && state.activePack?.kind == com.harsh.peakbud.data.regions.PackKind.AREA)
            DropdownMenuItem(text = { Text(strings(Str.see_farther)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_landscape), null) },
                enabled = state.importing == null, onClick = { onClose(); onFarther() })
        DropdownMenuItem(text = { Text(strings(Str.home_info_title)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_info), null) },
            onClick = { onClose(); onInfo() })
    }
}

/**
 * Floating tab bar. A highlight pill springs between tabs; press and slide across the bar to move it with your
 * finger, iOS style, with a tick on each tab you cross. Lifting your finger opens the tab under it.
 * Items are equal width and never change structure, which keeps the slide smooth (and avoids a Compose crash
 * that structural changes caused on rapid switching).
 */
/** Landscape navigation: the same pill style as the bottom bar, stacked vertically on the left edge. */
@Composable
private fun TabRail(selected: Int, overCamera: Boolean, regions: Boolean, onSelect: (Int) -> Unit, modifier: Modifier) {
    val strings = rememberTrailStrings()
    val tabs = listOf(strings(Str.camera) to Res.drawable.ic_photo_camera, strings(Str.home) to Res.drawable.ic_home, strings(Str.peaks) to Res.drawable.ic_landscape, strings(Str.regions) to Res.drawable.ic_map).take(if (regions) 4 else 3)
    val pill = if (overCamera) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
    val onPill = if (overCamera) Color.White else MaterialTheme.colorScheme.onPrimaryContainer
    // The rail is the theme's inverse surface (dark in light theme, light in dark theme), so its labels take the
    // matching inverse colour; over the camera it is a dark veil with white labels.
    val onRail = if (overCamera) Color.White else MaterialTheme.colorScheme.inverseOnSurface
    Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = if (overCamera) Color.Black.copy(alpha = .55f) else MaterialTheme.colorScheme.inverseSurface,
        contentColor = onRail, shadowElevation = if (overCamera) TrailSpace.none else TrailSpace.md) {
        Column(Modifier.padding(TrailSpace.xs), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
            tabs.forEachIndexed { index, (label, icon) -> key(label) {
                val active = index == selected
                val tint by androidx.compose.animation.animateColorAsState(if (active) onPill else onRail.copy(alpha = .72f), label = "rail")
                Column(Modifier.size(TrailSize.tabWidth, TrailSize.tabHeight).clip(MaterialTheme.shapes.large)
                    .background(if (active) pill else Color.Transparent).clickable { onSelect(index) }
                    .semantics(mergeDescendants = true) { role = Role.Tab; this.selected = active; contentDescription = label },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(painterResource(icon), null, Modifier.size(TrailSize.icon), tint = tint)
                    Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
                }
            } }
        }
    }
}

@Composable
private fun FloatingTabBar(selected: Int, overCamera: Boolean, regions: Boolean, onSelect: (Int) -> Unit, modifier: Modifier) {
    val strings = rememberTrailStrings()
    val tabs = listOf(strings(Str.camera) to Res.drawable.ic_photo_camera, strings(Str.home) to Res.drawable.ic_home, strings(Str.peaks) to Res.drawable.ic_landscape, strings(Str.regions) to Res.drawable.ic_map).take(if (regions) 4 else 3)
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val windowWidth = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val labelWidth = with(density) { tabs.maxOf { measurer.measure(it.first, MaterialTheme.typography.labelSmall).size.width }.toDp() }
    val itemWidth = minOf(maxOf(TrailSize.tabWidth, labelWidth + TrailSpace.lg), (windowWidth - TrailSpace.xxl) / tabs.size)
    val itemHeight = TrailSize.tabHeight
    val itemPx = with(androidx.compose.ui.platform.LocalDensity.current) { itemWidth.toPx() }
    val maxPx = itemPx * (tabs.size - 1)
    val scope = rememberCoroutineScope()
    val indicator = remember { androidx.compose.animation.core.Animatable(selected * itemPx) }
    val glide = androidx.compose.animation.core.spring<Float>(dampingRatio = .78f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)
    var dragging by remember { mutableStateOf(false) }
    var hover by remember { mutableIntStateOf(selected) }
    val currentSelected by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    LaunchedEffect(selected, itemPx) { if (!dragging) { hover = selected; indicator.animateTo(selected * itemPx, glide) } }
    val lift by androidx.compose.animation.core.animateFloatAsState(if (dragging) 1.08f else 1f, label = "lift")
    val pill = if (overCamera) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
    val onPill = if (overCamera) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
    // Over the camera the bar turns translucent so the scene shows through; elsewhere it is solid forest green.
    Surface(modifier, shape = CircleShape, color = if (overCamera) TrailCameraColors.scrim else MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = if (overCamera) Color.White else MaterialTheme.colorScheme.onSurface, shadowElevation = if (overCamera) TrailElevation.none else TrailElevation.floating) {
        Box(Modifier.padding(TrailSpace.sm).size(itemWidth * tabs.size, itemHeight)
            .pointerInput(itemPx, tabs.size) {
                fun indexAt(x: Float) = (x / itemPx).toInt().coerceIn(0, tabs.size - 1)
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        dragging = true
                        hover = indexAt(start.x)
                        scope.launch { indicator.animateTo((start.x - itemPx / 2).coerceIn(0f, maxPx), androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessHigh)) }
                    },
                    onDragEnd = {
                        dragging = false
                        val target = hover
                        scope.launch { indicator.animateTo(target * itemPx, glide) }
                        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm)
                        select(target)
                    },
                    onDragCancel = { dragging = false; hover = currentSelected; scope.launch { indicator.animateTo(currentSelected * itemPx, glide) } },
                ) { change, dx ->
                    change.consume()
                    val x = (indicator.value + dx).coerceIn(0f, maxPx)
                    scope.launch { indicator.snapTo(x) }
                    val under = indexAt(x + itemPx / 2)
                    if (under != hover) { hover = under; haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick) }
                }
            }) {
            Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(indicator.value.roundToInt(), 0) }.size(itemWidth, itemHeight)
                .graphicsLayer { scaleX = lift; scaleY = lift }.clip(CircleShape).background(pill))
            Row {
                tabs.forEachIndexed { index, (label, icon) -> key(label) {
                    val lit = index == (if (dragging) hover else selected)
                    val tint by androidx.compose.animation.animateColorAsState(if (lit) onPill else if (overCamera) Color.White.copy(alpha = .85f) else MaterialTheme.colorScheme.onSurfaceVariant, label = "tint")
                    Column(Modifier.size(itemWidth, itemHeight).clip(CircleShape)
                        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { onSelect(index) }
                        .semantics(mergeDescendants = true) { role = Role.Tab; this.selected = index == selected; contentDescription = label },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(painterResource(icon), contentDescription = null, Modifier.size(TrailSize.icon), tint = tint)
                        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = if (lit) FontWeight.SemiBold else FontWeight.Medium, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } }
            }
        }
    }
}

/** Slider with a round thumb on a thin track, closer to iOS than Material's tall bar thumb. The thumb grows slightly while held. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrailSlider(value: Float, onValueChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier,
                         onValueChangeFinished: (() -> Unit)? = null) {
    val strings = rememberTrailStrings()
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val held by interaction.collectIsDraggedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val grow by androidx.compose.animation.core.animateFloatAsState(if (held || pressed) 1.15f else 1f, label = "thumb")
    val active = MaterialTheme.colorScheme.primary
    val inactive = MaterialTheme.colorScheme.outlineVariant
    val sliderState = remember(valueRange) { SliderState(value, 0, valueRange) }
    // Follow the caller's value (for example after Reset) while the thumb is not being dragged.
    SideEffect { if (!held && sliderState.value != value) sliderState.value = value }
    Slider(state = sliderState, onValueChange = onValueChange, modifier = modifier, onValueChangeFinished = onValueChangeFinished, interactionSource = interaction,
        thumb = {
            Box(Modifier.size(TrailSize.sliderThumb).graphicsLayer { scaleX = grow; scaleY = grow }
                .shadow(TrailElevation.thumb, CircleShape).background(active, CircleShape).border(TrailStroke.hairline, inactive, CircleShape))
        },
        track = { sliderState: SliderState ->
            Canvas(Modifier.fillMaxWidth().height(TrailSpace.xs)) {
                val span = sliderState.trackRange.endInclusive - sliderState.trackRange.start
                val fraction = if (span > 0f) ((sliderState.value - sliderState.trackRange.start) / span).coerceIn(0f, 1f) else 0f
                val radius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                drawRoundRect(inactive, cornerRadius = radius)
                drawRoundRect(active, size = androidx.compose.ui.geometry.Size(size.width * fraction, size.height), cornerRadius = radius)
            }
        })
}

/**
 * Where the view is worked out from and how good the location is. Opened from the Home header ("Location details") and
 * shown in the Camera compass sheet; it replaces Home's heading card and the camera's coordinate box, since the bearing
 * is already on the compass ruler and the coordinates are only occasionally needed.
 */
@Composable
fun LocationDetails(state: PanoramaState, cameraMode: Boolean = false) {
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    val fix = state.gpsFix
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
        if (state.isDemo) Text(strings(Str.demo_viewpoint), style = MaterialTheme.typography.bodyMedium)
        else Text(if (state.followingGps) state.gpsStatus ?: strings(Str.finding_your_location) else strings(Str.location_off), style = MaterialTheme.typography.bodyMedium)
        state.compassStatus?.let { Text(it, style = small, color = MaterialTheme.colorScheme.error) }
        if (fix != null && !state.isDemo) {
            Text(strings(Str.your_location , coordinate(fix.point.latitude), coordinate(fix.point.longitude)), style = small, color = muted)
            if (!state.followingGps || !state.gpsFresh) Text(strings(Str.camera_last_known_location), style = small, color = muted)
            val altitude = fix.seaLevelAltitudeM ?: fix.ellipsoidAltitudeM
            Text(altitude?.let { strings(Str.altitude , height(it, state, strings), fix.verticalAccuracyM?.let { a -> if (state.preferences.useFeet) strings(Str.vertical_accuracy_ft, kotlin.math.ceil(a * 3.28084).toInt().coerceAtLeast(1)) else strings(Str.vertical_accuracy , kotlin.math.ceil(a.toDouble()).toInt().coerceAtLeast(1)) } ?: "") } ?: strings(Str.altitude_not_available), style = small, color = muted)
        } else if (!state.isDemo) Text(strings(Str.your_location_finding), style = small, color = muted)
        if (!state.isDemo) state.scene?.observer?.let { Text(strings(Str.ground_height , height(it.groundHeightM, state, strings)), style = small, color = muted) }
        if (!cameraMode) Text(strings(Str.viewing_from , coordinate(state.point.latitude), coordinate(state.point.longitude), if (state.isDemo) strings(Str.demo_spot) else if (state.followingGps) strings(Str.your_location_2) else strings(Str.chosen_spot)), style = small, color = muted)
        if (state.gpsStatus == strings(Str.location_is_off_turn_it_on_in_android_settings)) TextButton(onClick = { platform.openLocationSettings() }, contentPadding = PaddingValues(TrailSpace.none)) { Text(strings(Str.open_location_settings)) }
    }
}

/** Home's "Location details", opened by tapping the place line in the header. */
@Composable
private fun LocationDetailsDialog(state: PanoramaState, onLocate: () -> Unit, onDismiss: () -> Unit) {
    val strings = rememberTrailStrings()
    AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(strings(Str.location_details)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { LocationDetails(state) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text(strings(Str.done)) } },
        dismissButton = { if (!state.followingGps && !state.isDemo) TextButton(onClick = onLocate) { Text(strings(Str.use_my_location)) } })
}

/**
 * The drawn skyline (or the circle view), edge to edge. On Home it carries only the two modes people switch often
 * (follow the phone's direction, use my location); the view switch sits in the header and occasional actions (full
 * screen, share, ...) in its menu. In full screen the same view fills the display, with exit, the view switch, the menu
 * and the two modes stacked in the corner.
 */
@Composable
private fun PanoramaPanel(state: PanoramaState, model: PanoramaViewModel, layer: androidx.compose.ui.graphics.layer.GraphicsLayer, modifier: Modifier,
                          onRegions: () -> Unit, onGps: () -> Unit, onViewpoint: () -> Unit, onShare: () -> Unit, onInfo: () -> Unit,
                          fullScreen: Boolean = false, bottomInset: Dp = TrailSpace.none, onFullScreen: (Boolean) -> Unit = {},
                          circle: Boolean = false, onCircle: (Boolean) -> Unit = {},
                          notice: @Composable () -> Unit = {}, onPeak: (PeakView) -> Unit) {
    val strings = rememberTrailStrings()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val wide = window.width > window.height
    // Where the panel and its floating controls are (in root pixels), so the circle view can keep clear of them: below
    // the switch and Full screen on Home (a tall screen), and no names or extra dots under any control.
    var panel by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var buttonsZone by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var noticeZone by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    Box(modifier.onGloballyPositioned { panel = it.boundsInRoot() }) {
        // Recorded into [layer] so Share saves exactly what is on screen, whichever view it is.
        val recorded = Modifier.fillMaxSize().drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }
        // Drag around the centre turns the circle; tap a peak for its card.
        val frame = panel
        if (circle && state.scene != null && frame != null) {
            val margin = with(density) { TrailSpace.xs.toPx() }
            val zones = listOfNotNull(buttonsZone, noticeZone).filter { it.height > 0f && it.width > 0f }
                .map { it.translate(-frame.left, -frame.top).inflate(margin) }
            val safe = WindowInsets.safeDrawing.asPaddingValues()
            // On a tall Home screen the dial sits above the tab bar and any notice; the map buttons may sit beside it.
            val firm = noticeZone?.takeIf { it.height > 0f }?.top
            val bottomReserve = when {
                fullScreen -> safe.calculateBottomPadding()
                wide || firm == null -> bottomInset
                else -> with(density) { (frame.bottom - firm).toDp() } + TrailSpace.sm
            }
            CompassDialView(state, recorded, model::pan, onPeak, bottomReserve = bottomReserve,
                topReserve = if (fullScreen) safe.calculateTopPadding() else TrailSpace.none, avoid = zones,
                // In full screen the button column sits over the view: the whole dial keeps clear of it.
                keepClear = if (fullScreen) listOfNotNull(buttonsZone?.translate(-frame.left, -frame.top)?.inflate(margin)) else emptyList())
        }
        // Drag turns the view, pinch zooms.
        else PanoramaCanvas(state, recorded, model::pan, onPeak, onZoom = model::zoomBy,
            dragHint = state.hintsSeen?.contains(com.harsh.peakbud.data.settings.Hint.DRAG_SKYLINE) == false,
            onDragged = { model.markHintSeen(com.harsh.peakbud.data.settings.Hint.DRAG_SKYLINE) })
        val controls = state.scene != null || !state.isDemo && !state.noRegion
        if (controls && fullScreen) Column(Modifier.align(Alignment.BottomEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(end = TrailSpace.sm, bottom = TrailSpace.lg)
            .onGloballyPositioned { buttonsZone = it.boundsInRoot() },
            verticalArrangement = Arrangement.spacedBy(TrailSpace.sm), horizontalAlignment = Alignment.CenterHorizontally) {
            MapButton(Res.drawable.ic_fullscreen_exit, strings(Str.exit_full_screen), active = false, small = true) { onFullScreen(false) }
            if (state.scene != null) MapButton(if (circle) Res.drawable.ic_landscape else Res.drawable.ic_circle_view,
                strings(if (circle) Str.show_skyline_view else Str.show_circle_view), active = false, small = true) { onCircle(!circle) }
            var more by remember { mutableStateOf(false) }
            Box {
                MapButton(Res.drawable.ic_more_vert, strings(Str.more_view_options), active = false, small = true) { more = true }
                ViewMenu(more, { more = false }, state, onShare, onViewpoint, onInfo, onFarther = model::seeFarther)
            }
            if (state.scene != null) MapButton(Res.drawable.ic_share, strings(Str.share_view), active = false, small = true, onClick = onShare)
            if (!state.isDemo) MapButton(Res.drawable.ic_explore, strings(Str.follow_phone), active = state.followingCompass, onClick = model::toggleCompass)
            if (!state.isDemo) MapButton(Res.drawable.ic_my_location, strings(Str.use_my_location_chip), active = state.followingGps, onClick = onGps)
        }
        // Bottom of Home: at most one notice, then the controls. Nothing over the sky or under the header.
        if (!fullScreen) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .padding(horizontal = TrailSpace.lg).padding(bottom = bottomInset + TrailSpace.md),
            verticalArrangement = Arrangement.spacedBy(TrailSpace.md), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.onGloballyPositioned { noticeZone = it.boundsInRoot() }) { notice() }
            if (controls && !state.isDemo) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f)) {
                    if (state.isOnline) OnlineControls(state, model::goOffline, { model.updatePreferences(state.preferences.copy(onlineRangeKm = it)) }, onSearch = onViewpoint)
                }
                Column(Modifier.onGloballyPositioned { buttonsZone = it.boundsInRoot() },
                    verticalArrangement = Arrangement.spacedBy(TrailSpace.sm), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!state.isDemo) MapButton(Res.drawable.ic_explore, strings(Str.follow_phone), active = state.followingCompass, onClick = model::toggleCompass)
                    if (!state.isDemo) MapButton(Res.drawable.ic_my_location, strings(Str.use_my_location_chip), active = state.followingGps, onClick = onGps)
                }
            }
        }
        val waiting = if (state.isOnline) onlineWaiting(state, strings) else strings(Str.tracing_the_ridgelines).takeIf { state.calculating && state.scene == null }
        if (waiting != null) Surface(Modifier.align(Alignment.Center), shape = MaterialTheme.shapes.medium) {
            Row(Modifier.padding(TrailSpace.lg), horizontalArrangement = Arrangement.spacedBy(TrailSpace.md), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(TrailSize.icon), strokeWidth = TrailStroke.normal)
                Text(waiting, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (needsSpot(state)) ChooseSpotHint(onViewpoint, Modifier.align(Alignment.Center))
        // The only place a spot problem is explained (no banner as well), with both ways out.
        val problem = state.spotProblem
        val stuck = !state.calculating && state.scene == null && (state.noRegion || problem != null)
        // Nothing to show from here: plan what to download for where you are, as Simple mode's main view does.
        val cell = state.gpsFix?.point?.let { (it.latitude * 100).toInt() to (it.longitude * 100).toInt() }
        LaunchedEffect(cell, state.catalog.size, stuck) { if (stuck) model.planNearby() }
        val recommended = if (stuck && !state.isDemo) com.harsh.peakbud.ui.simple.recommendationView(state, strings) else null
        if (recommended != null) Column(Modifier.align(Alignment.Center).padding(TrailSpace.xl).widthIn(max = TrailSize.noticeWidth),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
                com.harsh.peakbud.ui.simple.RecommendationContent(recommended, state, model, onRegions,
                    Modifier.padding(start = TrailSpace.lg, end = TrailSpace.lg, top = TrailSpace.md), onOnline = model::goOnline)
            }
            if (!state.noRegion) OutlinedButton(onClick = onViewpoint) { Text(strings(Str.choose_spot)) }
        }
        else if (stuck) Column(Modifier.align(Alignment.Center).padding(TrailSpace.xl).widthIn(max = TrailSize.noticeWidth),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
            val text = when {
                state.noRegion -> strings(Str.pick_a_hiking_area_to_see_the_mountains_around_you)
                problem == SpotProblem.OUTSIDE_AREA -> strings(Str.outside_area, state.activePack?.name.orEmpty())
                else -> strings(Str.there_s_no_map_data_for_this_spot_choose_a_spot_inside_the_hiking_area)
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                Button(onClick = onRegions) { Text(strings(Str.choose_region)) }
                if (!state.noRegion) OutlinedButton(onClick = onViewpoint) { Text(strings(Str.choose_spot)) }
                else OutlinedButton(onClick = model::goOnline) { Text(strings(Str.online_open)) }
            }
            if (state.noRegion) Text(strings(Str.online_shares), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** A short message for the person: what happened or what they could do, with at most one action. */
private data class AppNotice(val key: String, val title: String, val detail: String? = null, val error: Boolean = false,
                             val icon: org.jetbrains.compose.resources.DrawableResource, val action: String? = null,
                             val actionEnabled: Boolean = true, val onAction: () -> Unit = {}, val secondAction: Pair<String, () -> Unit>? = null, val onClose: (() -> Unit)? = null)

/**
 * The one notice worth showing now, most important first: something went wrong, then Home switched areas on its own,
 * then (Home only) the offer to see farther. One at a time keeps the screen calm; the next appears when it closes.
 */
private fun appNotice(state: PanoramaState, model: PanoramaViewModel, home: Boolean, strings: TrailStrings, openSettings: () -> Unit): AppNotice? {
    state.message?.let { return AppNotice("message:$it", it, error = it != strings(Str.far_view_nothing_more), icon = Res.drawable.ic_info, onClose = model::clearMessage) }
    if (home) onlineProblem(state, strings)?.let { return AppNotice("online:${it.text}", it.text, error = true, icon = Res.drawable.ic_info,
        action = strings(Str.retry), onAction = model::retryOnline, secondAction = (strings(Str.online_leave) to model::goOffline).takeIf { _ -> it.canLeave }) }
    if (!state.isOnline) state.interrupted?.let { return AppNotice("interrupted:${it.download.name}",
        strings(if (it.closed) Str.download_interrupted_closed else Str.download_interrupted_background, it.download.name), error = true,
        icon = Res.drawable.ic_info, action = strings(Str.retry), actionEnabled = state.importing == null, onAction = model::retryInterrupted,
        onClose = model::dismissInterrupted) }
    if (state.locationBlocked) return AppNotice("location", strings(Str.peakbud_needs_precise_location_to_line_up_peaks_turn_it_on_in_android_settin), error = true,
        icon = Res.drawable.ic_info, action = strings(Str.open_settings), onAction = openSettings, onClose = model::dismissLocationNotice)
    if (state.switchedFrom != null) return AppNotice("switched", strings(Str.switched_area, state.activePack?.name.orEmpty()), icon = Res.drawable.ic_landscape,
        action = strings(Str.undo), onAction = model::undoAutoSwitch, onClose = model::dismissAutoSwitch)
    // A running download is the small pill above this notice (StatusPill), with progress and Cancel under Regions.
    // Only with a view to extend: outside the open area, Home recommends a download for where you are instead.
    // Not while a download runs: its button can't be used then, and the running one may be this very offer.
    if (home && state.scene != null && state.importing == null) state.farOffer?.let { offer -> return AppNotice("far", strings(Str.far_offer_title, wholeDistance(offer.reachM, state, strings)),
        strings(Str.far_offer_detail, storageSize(offer.downloadBytes, strings)), icon = Res.drawable.ic_landscape,
        action = strings(Str.extend_view_action), actionEnabled = state.importing == null, onAction = { model.extendView(offer) }, onClose = model::dismissFarOffer) }
    return null
}

/**
 * The bottom of the screen: passing news and the "downloading" pill ([com.harsh.peakbud.ui.StatusPill]) over the one
 * notice worth showing. Messages and "Switched to …" clear themselves after a while, like toasts.
 */
@Composable
private fun NoticeStack(state: PanoramaState, model: PanoramaViewModel, home: Boolean, onDownloads: (() -> Unit)?) {
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    LaunchedEffect(state.message) { if (state.message != null) { delay(Toast.MESSAGE_SHOWN_MS); model.clearMessage() } }
    LaunchedEffect(state.switchedFrom?.key) { if (state.switchedFrom != null) { delay(Toast.UNDO_SHOWN_MS); model.dismissAutoSwitch() } }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
        com.harsh.peakbud.ui.StatusPill(state, model, onDownloads, fromTop = false)
        NoticeSlot(appNotice(state, model, home, strings, platform::openAppSettings))
    }
}

/** Shows [notice], easing in and out as it comes and goes, and crossfading when the next one takes its place. */
@Composable
private fun NoticeSlot(notice: AppNotice?) {
    androidx.compose.animation.AnimatedContent(notice, contentKey = { it?.key }, contentAlignment = Alignment.BottomCenter,
        transitionSpec = {
            (androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 3 }) togetherWith
                (androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { it / 3 })
        }, label = "notice") { current -> if (current != null) NoticeCard(current) }
}

/**
 * A quiet floating card: small icon, the message (with an optional second line), one text action and close. Errors are
 * told apart by a red icon only, not a red slab.
 */
@Composable
private fun NoticeCard(notice: AppNotice) {
    val strings = rememberTrailStrings()
    val colors = MaterialTheme.colorScheme
    // Light: a white card over the sky. Dark: a step lighter than the night sky, so it reads as a card.
    val dark = colors.background.luminance() < .5f
    Surface(Modifier.widthIn(max = TrailSize.noticeWidth * 1.4f).fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = if (dark) colors.surfaceContainerHighest else colors.surface, contentColor = colors.onSurface, shadowElevation = TrailSpace.xs) {
        Row(Modifier.padding(start = TrailSpace.lg, top = TrailSpace.xs, bottom = TrailSpace.xs, end = TrailSpace.xxs),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Icon(painterResource(notice.icon), null, Modifier.size(TrailSize.iconMedium), tint = if (notice.error) colors.error else colors.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(start = TrailSpace.xs, top = TrailSpace.sm, bottom = TrailSpace.sm)) {
                Text(notice.title, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                notice.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
            }
            notice.secondAction?.let { (label, go) -> TextButton(onClick = go) { Text(label) } }
            notice.action?.let { TextButton(onClick = notice.onAction, enabled = notice.actionEnabled) { Text(it) } }
            notice.onClose?.let { close ->
                IconButton(onClick = close) { Icon(painterResource(Res.drawable.ic_close), strings(Str.dismiss), Modifier.size(TrailSize.iconMedium), tint = colors.onSurfaceVariant) }
            }
        }
    }
}

/** Plain-language key to the Home skyline: what it is and what each part means. */
@Composable
private fun HomeInfoDialog(simple: Boolean, onDismiss: () -> Unit) {
    val strings = rememberTrailStrings()
    AlertDialog(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface,
        icon = { Icon(painterResource(Res.drawable.ic_landscape), null) },
        title = { Text(strings(Str.home_info_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(TrailSpace.md)) {
                Text(strings(Str.home_info_intro), style = MaterialTheme.typography.bodyMedium)
                listOf(Str.home_info_strip_title to Str.home_info_strip, Str.home_info_lines_title to Str.home_info_lines,
                    Str.home_info_labels_title to (if (simple) Str.home_info_labels_simple else Str.home_info_labels),
                    Str.home_info_controls_title to (if (simple) Str.home_info_controls_simple else Str.home_info_controls)).forEach { (title, body) ->
                    Column(verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
                        Text(strings(title), style = MaterialTheme.typography.titleSmall)
                        Text(strings(body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(strings(Str.got_it)) } })
}

/** Round floating button in the style of map apps; its icon takes the accent colour when its mode is on. */
@Composable
private fun MapButton(icon: DrawableResource, description: String, active: Boolean, small: Boolean = false, onClick: () -> Unit) {
    // A small button draws a smaller disc but keeps the full 48 dp touch target around it.
    Box(Modifier.size(TrailSize.touchTarget), contentAlignment = Alignment.Center) {
        Surface(onClick = onClick, shape = CircleShape, shadowElevation = TrailSpace.xs,
            // On: the icon turns the accent colour on the same white disc, as map apps show "following".
            color = MaterialTheme.colorScheme.surface,
            contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(if (small) TrailSize.chip else TrailSize.touchTarget).semantics { contentDescription = description; if (!small) selected = active }) {
            Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(if (small) TrailSize.iconSmall else TrailSize.iconMedium)) }
        }
    }
}

/**
 * Home's one quiet line under the place: how far peaks are named, then one note when there is one (compass trouble,
 * directions without map data, or when the sun next clears or drops behind the ridges).
 */
@Composable
private fun homeSubtitle(state: PanoramaState): String? {
    val strings = rememberTrailStrings()
    val now = rememberMinuteClock()
    val platform = LocalPlatformServices.current  // formatTime follows the phone's 12/24-hour setting
    // Terrain-aware: when the sun actually drops behind (or clears) the ridges around this spot, not the flat horizon.
    val sunNote = remember(state.scene, now / 300_000) {
        val scene = state.scene ?: return@remember null
        val skyline = com.harsh.peakbud.core.alignment.TerrainSkyline(scene.horizon)
        com.harsh.peakbud.core.sky.Sun.nextTerrainEvent(scene.observer.point, now, skyline::elevation)?.let { event ->
            val time = platform.formatTime(event.atMs)
            strings(if (event.kind == com.harsh.peakbud.core.sky.SunEvent.Kind.SET) Str.sun_sets_behind_ridge else Str.sun_clears_ridge, time)
        }
    }
    if (state.noRegion) return null
    // The title already says "Demo landscape"; the subtitle says what it is for.
    val range = if (state.isDemo) strings(Str.demo_subtitle)
        else viewRange(state)?.let { strings(Str.peaks_up_to, wholeDistance(it, state, strings)) }
    val note = if (state.preferences.simpleMode) null else listOfNotNull(
        state.compassStatus,
        state.scene?.horizon?.count { !it.complete }?.takeIf { it > 0 }?.let { strings(Str.some_directions_have_no_map_data_so_peaks_there_may_be_missing) },
        sunNote,
    ).firstOrNull()
    return listOfNotNull(range, note).joinToString(" · ").ifEmpty { null }
}

@Composable
private fun PeakList(state: PanoramaState, modifier: Modifier, bottomSpace: Dp, onOnline: () -> Unit, onPeak: (PeakView) -> Unit) {
    val strings = rememberTrailStrings()
    val simple = state.preferences.simpleMode
    val peaks = if (simple) state.scene?.peaks.orEmpty().simplePeakList()
    else state.scene?.peaks.orEmpty().sortedWith(compareBy<PeakView> { when (it.visibility) {
        Visibility.TERRAIN_VISIBLE -> 0; Visibility.UNCERTAIN -> 1; Visibility.OCCLUDED -> 2; Visibility.UNKNOWN -> 3
    } }.thenBy { it.distanceM })
    LazyColumn(modifier, contentPadding = PaddingValues(top = TrailSpace.xs, bottom = bottomSpace + TrailSpace.sm), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
        if (peaks.isEmpty()) item {
            EmptyState(if (state.isOnline && (state.scene == null || state.onlineNames != com.harsh.peakbud.data.online.OnlineView.Names.LOADED))
                onlineWaiting(state, strings) ?: onlineProblem(state, strings)?.text ?: onlineTitle(state, strings)
                else if (state.calculating && state.scene == null) strings(Str.finding_nearby_peaks) else if (state.noRegion) strings(Str.choose_a_hiking_area_in_regions_to_list_its_peaks)
                // Same reason Home gives when the view can't be worked out from here.
                else if (state.spotProblem == SpotProblem.OUTSIDE_AREA) strings(Str.outside_area, state.activePack?.name.orEmpty())
                else if (state.spotProblem != null) strings(Str.there_s_no_map_data_for_this_spot_choose_a_spot_inside_the_hiking_area)
                else strings(if (simple) Str.no_peaks_in_view_from_this_spot else Str.no_peaks_found_from_this_spot),
                // Outside every downloaded area, the same list without a download.
                (strings(Str.online_open) to onOnline).takeIf { state.noRegion || state.spotProblem != null && !state.calculating })
        }
        itemsIndexed(peaks, key = { _, it -> it.peak.id }) { index, peak ->
            val tone = when (peak.visibility) {
                Visibility.TERRAIN_VISIBLE -> MaterialTheme.colorScheme.primary
                Visibility.UNCERTAIN -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            // Rows read as one grouped card: only the first and last get outer corners.
            val shape = RoundedCornerShape(topStart = if (index == 0) TrailRadius.large else TrailRadius.small, topEnd = if (index == 0) TrailRadius.large else TrailRadius.small,
                bottomStart = if (index == peaks.lastIndex) TrailRadius.large else TrailRadius.small, bottomEnd = if (index == peaks.lastIndex) TrailRadius.large else TrailRadius.small)
            Surface(onClick = { onPeak(peak) }, shape = shape, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = TrailSpace.lg, vertical = TrailSpace.md), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
                        Text(peak.peak.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(
                            peak.peak.publishedHeightM?.let { height(it, state, strings) } ?: peak.geometryHeightM?.let { strings(Str.approximate_height, height(it, state, strings)) },
                            distance(peak.distanceM, state, strings),
                            peak.elevationDeg?.let { angleText(it, strings) },
                        ).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(TrailSpace.md))
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(TrailSpace.xs)) {
                        Text(strings(Str.bearing_with_cardinal , peak.bearingDeg.toInt(), cardinal(peak.bearingDeg, strings)), style = MaterialTheme.typography.labelLarge)
                        // Most rows are in view; a pill on every row is noise, so only the exceptions get one.
                        when (peak.visibility) {
                            Visibility.TERRAIN_VISIBLE -> null; Visibility.UNCERTAIN -> strings(Str.maybe)
                            Visibility.OCCLUDED -> strings(Str.hidden); Visibility.UNKNOWN -> strings(Str.no_data)
                        }?.let { StatusPill(it, tone) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, tone: Color) {
    val strings = rememberTrailStrings()
    Surface(shape = CircleShape, color = tone.copy(alpha = .12f), contentColor = tone) {
        Text(text, Modifier.padding(horizontal = TrailSpace.sm, vertical = TrailSpace.xxs), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun EmptyState(text: String, action: Pair<String, () -> Unit>? = null) {
    val strings = rememberTrailStrings()
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(TrailSpace.xl), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            action?.let { (label, go) ->
                OutlinedButton(onClick = go) { Text(label) }
                Text(strings(Str.online_shares), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val strings = rememberTrailStrings()
    Text(text.uppercase(), modifier.padding(start = TrailSpace.xs, top = TrailSpace.sm, bottom = TrailSpace.xxs), style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Regions(state: PanoramaState, modifier: Modifier, bottomSpace: Dp, onDownload: (CatalogRegion) -> Unit, onSelect: (RegionPack?) -> Unit, onDelete: (RegionPack) -> Unit, onAttribution: (RegionPack) -> Unit, onCancel: () -> Unit,
                    onDiscard: (CatalogRegion) -> Unit, onFindArea: () -> Unit, onMap: () -> Unit, simple: Boolean, onTrek: (CatalogRegion) -> Unit, onExtend: (RegionPack) -> Unit) {
    val strings = rememberTrailStrings()
    var query by rememberSaveable { mutableStateOf("") }
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    fun matches(vararg fields: String?) = words.all { word -> fields.any { it?.lowercase()?.contains(word) == true } }
    fun installedFor(region: CatalogRegion) = state.packs.lastOrNull { it.id == region.id && it.version == region.version }
    // Only small areas are offered; state-wide packs remain listed only if already installed.
    val catalog = state.catalog.filter { (it.offered || installedFor(it) != null) && matches(it.name, it.country, it.description) }
    val here = state.gpsFix?.point
    // With a location, list areas closest first and show how far each one is.
    val distances = here?.let { point -> Vicinity.suggestions(point, catalog, catalog.size).associate { it.region.id to it.distanceM } }.orEmpty()
    val (onDevice, unsorted) = catalog.partition { installedFor(it) != null }
    // Treks are listed in their own section, to download from anywhere before going (TrekDialog).
    val (trekRows, areaRows) = unsorted.partition { it.trek != null }
    val available = if (distances.isEmpty() || words.isNotEmpty()) areaRows else areaRows.sortedBy { distances[it.id] }
    val treks = if (distances.isEmpty() || words.isNotEmpty()) trekRows else trekRows.sortedBy { distances[it.id] }
    // Already somewhere to stand: an installed area covers this spot, or a listed one is within about a kilometre. Then
    // neither an around-me download nor the "no download for exactly where you are" note makes sense.
    val covered = here != null && (state.packs.any { it.canStand(here) } || distances.values.any { it <= 1000.0 })
    // No mountains around (AreaRecommendation): an around-me pack would show a flat skyline, so the list (sorted by
    // distance) is the offer instead.
    val flat = state.recommendation is com.harsh.peakbud.data.regions.AreaRecommendation.Result.Nearest
    val nearby = state.nearby?.takeIf { plan -> words.isEmpty() && !covered && !flat && state.packs.none { it.id == plan.id } }
    val legacy = state.packs.filter { pack -> pack.kind == PackKind.AREA && state.catalog.none { it.id == pack.id && it.version == pack.version } && matches(pack.name) }
    // Far-view packs are not places to stand; they are listed only to show their size and to delete them.
    // Simple mode leaves far views (and the coverage map that makes them) to Full mode.
    val far = if (simple) emptyList() else state.packs.filter { it.kind == PackKind.FAR && matches(it.name, strings(Str.far_view_name, it.name)) }
    // Like iOS lists: dragging the list puts the keyboard away, so the results can be read in full.
    val listState = rememberLazyListState()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val listDragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(listDragged) { if (listDragged) { keyboard?.hide(); focus.clearFocus() } }
    // A new search starts at the top, where its best matches are, not at the old scroll position.
    LaunchedEffect(query) { listState.scrollToItem(0) }
    // With the keyboard up, the last results can still be scrolled above it.
    val keyboardSpace = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
        // Search first; the two ways to get more coverage sit beside it as compact buttons.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); focus.clearFocus() }),
                placeholder = { Text(strings(Str.search_keywords), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(painterResource(Res.drawable.ic_search), null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(painterResource(Res.drawable.ic_close), contentDescription = strings(Str.clear_search)) } },
                colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant))
            FilledTonalIconButton(enabled = state.importing == null, onClick = onFindArea, modifier = Modifier.size(TrailSize.touchTarget)) {
                Icon(painterResource(Res.drawable.ic_add), contentDescription = strings(Str.download_an_area))
            }
            if (!simple) FilledTonalIconButton(onClick = onMap, modifier = Modifier.size(TrailSize.touchTarget)) {
                Icon(painterResource(Res.drawable.ic_map), contentDescription = strings(Str.coverage_map))
            }
        }
        LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(TrailSpace.sm), contentPadding = PaddingValues(bottom = maxOf(bottomSpace, keyboardSpace) + TrailSpace.sm)) {
            state.importing?.let { item { ImportProgress(it, onCancel) } }
            if (catalog.isEmpty() && legacy.isEmpty()) item { EmptyState(strings(Str.no_hiking_areas_match , query)) }
            val nearbyUnavailable = here != null && words.isEmpty() && nearby == null && !covered && !flat && state.packs.none { it.id.startsWith("nearby-") }
            if (nearby != null || nearbyUnavailable) item { SectionLabel(strings(Str.near_you)) }
            nearby?.let { plan ->
                item(key = "nearby") {
                    val downloading = state.downloadingRegionId == plan.id
                    val saved = state.pendingDownloads.any { transfer -> plan.tiles.any { it.url == transfer.address } }
                    RegionCard(plan.name, listOf(strings(Str.nearby_area_subtitle), storageSize(plan.downloadBytes, strings)).joinToString(" · "),
                        if (downloading) strings(Str.downloading) else if (saved) strings(Str.paused) else strings(Str.you_are_here), MaterialTheme.colorScheme.primary, highlighted = true) {
                        when {
                            downloading -> CircularProgressIndicator(Modifier.padding(TrailSpace.md).size(TrailSize.icon), strokeWidth = TrailStroke.progress)
                            else -> Button(enabled = state.importing == null, onClick = { onDownload(plan) }, contentPadding = PaddingValues(horizontal = TrailSpace.lg)) {
                                Text(strings(if (saved) Str.resume else Str.download_action))
                            }
                        }
                    }
                }
            }
            if (nearbyUnavailable) item {
                Text(strings(Str.nearby_unavailable), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = TrailSpace.xs))
            }
            if (onDevice.isNotEmpty() || legacy.isNotEmpty() || far.isNotEmpty()) item { SectionLabel(strings(Str.downloaded)) }
            items(onDevice, key = { it.id }) { region ->
                val installed = installedFor(region)!!
                val active = installed.key == state.activePack?.key
                RegionCard(region.name, strings(Str.area_country_and_range, region.country, roundedDistance(region.radiusKm * 1000.0, state, strings)), if (active) strings(Str.in_use) else null,
                    MaterialTheme.colorScheme.primary, highlighted = active,
                    menu = { close ->
                        if (!simple) DropdownMenuItem(text = { Text(strings(Str.extend_view)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_landscape), null) }, enabled = state.importing == null, onClick = { close(); onExtend(installed) })
                        DropdownMenuItem(text = { Text(strings(Str.map_credits)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_info), null) }, onClick = { close(); onAttribution(installed) })
                        DropdownMenuItem(text = { Text(strings(Str.delete_2)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_delete), null) }, enabled = state.importing == null, onClick = { close(); onDelete(installed) })
                    }) {
                    if (active) FilledTonalButton(onClick = { onSelect(installed) }, contentPadding = PaddingValues(horizontal = TrailSpace.lg)) { Text(strings(Str.open)) }
                    else OutlinedButton(onClick = { onSelect(installed) }, contentPadding = PaddingValues(horizontal = TrailSpace.lg)) { Text(strings(Str.use)) }
                }
            }
            items(legacy, key = { it.key }) { pack ->
                val active = pack.key == state.activePack?.key
                RegionCard(pack.name, strings(Str.peaks_up_to, roundedDistance(pack.radiusM, state, strings)), if (active) strings(Str.in_use) else null, MaterialTheme.colorScheme.primary, highlighted = active,
                    menu = { close ->
                        if (!simple) DropdownMenuItem(text = { Text(strings(Str.extend_view)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_landscape), null) }, enabled = state.importing == null, onClick = { close(); onExtend(pack) })
                        DropdownMenuItem(text = { Text(strings(Str.map_credits)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_info), null) }, onClick = { close(); onAttribution(pack) })
                        DropdownMenuItem(text = { Text(strings(Str.delete_2)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_delete), null) }, enabled = state.importing == null, onClick = { close(); onDelete(pack) })
                    }) {
                    if (active) FilledTonalButton(onClick = { onSelect(pack) }, contentPadding = PaddingValues(horizontal = TrailSpace.lg)) { Text(strings(Str.open)) }
                    else OutlinedButton(onClick = { onSelect(pack) }, contentPadding = PaddingValues(horizontal = TrailSpace.lg)) { Text(strings(Str.use)) }
                }
            }
            items(far, key = { it.key }) { pack ->
                RegionCard(strings(Str.far_view_name, pack.name), listOf(strings(Str.far_view_subtitle, pack.name), storageSize(pack.terrainBytes, strings)).joinToString(" · "), null, MaterialTheme.colorScheme.primary,
                    menu = { close ->
                        DropdownMenuItem(text = { Text(strings(Str.map_credits)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_info), null) }, onClick = { close(); onAttribution(pack) })
                        DropdownMenuItem(text = { Text(strings(Str.delete_2)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_delete), null) }, enabled = state.importing == null, onClick = { close(); onDelete(pack) })
                    }) { Icon(painterResource(Res.drawable.ic_landscape), null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (treks.isNotEmpty()) item { SectionLabel(strings(Str.treks_section)) }
            items(treks, key = { it.id }) { region ->
                val saved = state.pendingDownloads.any { transfer -> region.tiles.any { it.url == transfer.address } }
                val downloading = state.downloadingRegionId == region.id
                val away = distances[region.id]?.let { if (it < 1.0) strings(Str.you_are_here) else strings(Str.distance_away, roundedDistance(it, state, strings)) }
                RegionCard(region.name, listOfNotNull(away, trekSubtitle(region, strings)).joinToString(" · "),
                    if (downloading) strings(Str.downloading) else if (saved) strings(Str.paused) else null, MaterialTheme.colorScheme.tertiary,
                    menu = if (saved && !downloading) { close -> DropdownMenuItem(text = { Text(strings(Str.discard_download)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_delete), null) },
                        enabled = state.importing == null, onClick = { close(); onDiscard(region) }) } else null) {
                    when {
                        downloading -> CircularProgressIndicator(Modifier.padding(TrailSpace.md).size(TrailSize.icon), strokeWidth = TrailStroke.progress)
                        saved -> FilledTonalButton(enabled = state.importing == null, onClick = { onDownload(region) }, contentPadding = PaddingValues(horizontal = TrailSpace.lg)) { Text(strings(Str.resume)) }
                        else -> FilledTonalIconButton(enabled = state.importing == null, onClick = { onTrek(region) }) {
                            Icon(painterResource(Res.drawable.ic_download), contentDescription = strings(Str.download , region.name))
                        }
                    }
                }
            }
            if (available.isNotEmpty()) item { SectionLabel(if (words.isNotEmpty()) strings(Str.results)
                else if (distances.isNotEmpty()) strings.quantity(Plurals.explore_area_count, available.size, available.size) + " · " + strings(Str.closest_first)
                else strings.quantity(Plurals.explore_area_count, available.size, available.size)) }
            items(available, key = { it.id }) { region ->
                val saved = state.pendingDownloads.any { transfer -> region.tiles.any { it.url == transfer.address } }
                val downloading = state.downloadingRegionId == region.id
                // Two lines: name, then distance · country · download size. The description is still searched.
                val away = distances[region.id]?.let { if (it < 1.0) strings(Str.you_are_here) else strings(Str.distance_away, roundedDistance(it, state, strings)) }
                RegionCard(region.name, listOfNotNull(away, region.country, storageSize(region.downloadBytes, strings)).joinToString(" · "),
                    if (downloading) strings(Str.downloading) else if (saved) strings(Str.paused) else null, MaterialTheme.colorScheme.tertiary,
                    menu = if (saved && !downloading) { close -> DropdownMenuItem(text = { Text(strings(Str.discard_download)) }, leadingIcon = { Icon(painterResource(Res.drawable.ic_delete), null) },
                        enabled = state.importing == null, onClick = { close(); onDiscard(region) }) } else null) {
                    when {
                        downloading -> CircularProgressIndicator(Modifier.padding(TrailSpace.md).size(TrailSize.icon), strokeWidth = TrailStroke.progress)
                        saved -> FilledTonalButton(enabled = state.importing == null, onClick = { onDownload(region) }, contentPadding = PaddingValues(horizontal = TrailSpace.lg)) { Text(strings(Str.resume)) }
                        else -> FilledTonalIconButton(enabled = state.importing == null, onClick = { onDownload(region) }) {
                            Icon(painterResource(Res.drawable.ic_download), contentDescription = strings(Str.download , region.name))
                        }
                    }
                }
            }
            if (state.preferences.demoMode) item {
                Surface(onClick = { onSelect(null) }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
                    border = if (state.isDemo) androidx.compose.foundation.BorderStroke(TrailStroke.selected, MaterialTheme.colorScheme.primary) else null, modifier = Modifier.fillMaxWidth().padding(top = TrailSpace.sm)) {
                    Row(Modifier.padding(TrailSpace.lg), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.lg)) {
                        Icon(painterResource(Res.drawable.ic_explore), null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(strings(Str.demo_landscape), style = MaterialTheme.typography.titleSmall)
                            Text(strings(Str.a_made_up_view_for_trying_the_controls), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (state.isDemo) StatusPill(strings(Str.in_use), MaterialTheme.colorScheme.primary)
                        else Icon(painterResource(Res.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** The coverage map as its own full-screen page, opened from the Regions list; back or the arrow closes it. */
@Composable
private fun CoverageMapScreen(state: PanoramaState, model: PanoramaViewModel, onDelete: (RegionPack) -> Unit, onClose: () -> Unit) {
    val strings = rememberTrailStrings()
    Dialog(onDismissRequest = onClose, properties = fullScreenDialogProperties()) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            TrailSystemBars(MaterialTheme.colorScheme.background.luminance() > .5f)
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = TrailSpace.xs, vertical = TrailSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(painterResource(Res.drawable.ic_arrow_back), contentDescription = strings(Str.back)) }
                    Text(strings(Str.coverage_map), style = MaterialTheme.typography.titleLarge)
                }
                CoverageMap(state, Modifier.weight(1f).padding(horizontal = TrailSpace.sm), TrailSpace.sm, model::coverageChoice, { install ->
                    when (install) {
                        is CoverageInstall.Area -> model.downloadArea(install.area)
                        is CoverageInstall.Far -> model.extendView(install.plan)
                    }
                }, onDelete, model::cancelImport) { model.markHintSeen(com.harsh.peakbud.data.settings.Hint.MAP_SELECT) }
            }
        }
    }
}

/** Two lines: the name (with a status pill such as In use beside it) and one short [subtitle]. */
@Composable
private fun RegionCard(name: String, subtitle: String?, status: String?, statusTone: Color, highlighted: Boolean = false,
                       menu: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null, action: @Composable () -> Unit) {
    val strings = rememberTrailStrings()
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(if (highlighted) TrailStroke.selected else TrailStroke.thin, if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(start = TrailSpace.lg, end = if (menu != null) TrailSpace.xs else TrailSpace.md, top = TrailSpace.md, bottom = TrailSpace.md), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(TrailSpace.xxs)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                    Text(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    status?.let { StatusPill(it, statusTone) }
                }
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            Spacer(Modifier.width(TrailSpace.md))
            action()
            menu?.let { items ->
                var open by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { open = true }) { Icon(painterResource(Res.drawable.ic_more_vert), contentDescription = strings(Str.more_options_for , name), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    DropdownMenu(open, { open = false }, shape = MaterialTheme.shapes.medium, containerColor = MaterialTheme.colorScheme.surface) { items { open = false } }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDialog(state: PanoramaState, model: PanoramaViewModel, onTutorial: () -> Unit, onDismiss: () -> Unit) {
    val strings = rememberTrailStrings()
    var phoneHeight by remember { mutableFloatStateOf(state.preferences.phoneHeightM.toFloat()) }
    val prefs = state.preferences
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background) {
        TrailSystemBars(MaterialTheme.colorScheme.background.luminance() > .5f)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = TrailSpace.sheet).padding(bottom = TrailSpace.xl), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
            Text(strings(Str.settings), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = TrailSpace.xs))
            val simple = prefs.simpleMode
            SettingsGroup {
                Column(Modifier.padding(TrailSpace.card), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                    Text(strings(Str.mode), style = MaterialTheme.typography.bodyLarge)
                    Text(strings(Str.mode_description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(true to Str.mode_simple, false to Str.mode_full).forEachIndexed { index, (value, label) ->
                            SegmentedButton(selected = simple == value, onClick = { model.updatePreferences(prefs.copy(simpleMode = value)) },
                                shape = SegmentedButtonDefaults.itemShape(index, 2), icon = {}) { Text(strings(label), maxLines = 1) }
                        }
                    }
                }
            }
            SettingsGroup { OnlineChoice(prefs.onlineMode && !prefs.demoMode, { if (it) model.goOnline() else model.goOffline() }, Modifier.padding(TrailSpace.card)) }
            SectionLabel(strings(Str.display))
            SettingsGroup {
                Column(Modifier.padding(TrailSpace.card), verticalArrangement = Arrangement.spacedBy(TrailSpace.sm)) {
                    Text(strings(Str.appearance), style = MaterialTheme.typography.bodyLarge)
                    Text(strings(Str.appearance_description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // One row of three segments instead of three radio rows.
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(selected = prefs.themeMode == mode, onClick = { model.updatePreferences(prefs.copy(themeMode = mode)) },
                                shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size), icon = {}) {
                                Text(strings(when (mode) { ThemeMode.SYSTEM -> Str.theme_system; ThemeMode.LIGHT -> Str.theme_light; ThemeMode.DARK -> Str.theme_dark }), maxLines = 1)
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = TrailSpace.lg), color = MaterialTheme.colorScheme.outlineVariant)
                SettingSwitch(strings(Str.feet_and_miles), strings(Str.show_heights_and_distances_in_imperial_units), prefs.useFeet) { model.updatePreferences(prefs.copy(useFeet = it)) }
                // Simple mode never labels maybe-visible peaks, and keeps the finer display choices for Full.
                if (!simple) {
                    HorizontalDivider(Modifier.padding(horizontal = TrailSpace.lg), color = MaterialTheme.colorScheme.outlineVariant)
                    SettingSwitch(strings(Str.show_maybe_visible_peaks), strings(Str.include_peaks_that_terrain_might_hide), prefs.showUncertain) { model.updatePreferences(prefs.copy(showUncertain = it)) }
                    HorizontalDivider(Modifier.padding(horizontal = TrailSpace.lg), color = MaterialTheme.colorScheme.outlineVariant)
                    SettingSwitch(strings(Str.follow_phone_tilt), strings(Str.follow_phone_tilt_detail), prefs.followTilt) { model.updatePreferences(prefs.copy(followTilt = it)) }
                }
                HorizontalDivider(Modifier.padding(horizontal = TrailSpace.lg), color = MaterialTheme.colorScheme.outlineVariant)
                SettingSwitch(strings(Str.true_heights), strings(Str.true_heights_detail), prefs.trueScale) { model.updatePreferences(prefs.copy(trueScale = it)) }
            }
            SectionLabel(strings(Str.help))
            SettingsGroup {
                Row(Modifier.fillMaxWidth().clickable(onClick = onTutorial).padding(horizontal = TrailSpace.lg, vertical = TrailSpace.md), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(strings(Str.tutorial), style = MaterialTheme.typography.bodyLarge)
                        Text(strings(Str.tutorial_settings_detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(painterResource(Res.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!simple) {
                SectionLabel(strings(Str.demo))
                SettingsGroup {
                    SettingSwitch(strings(Str.demo_mode), strings(Str.adds_a_made_up_landscape_so_you_can_try_peakbud_without_downloading), prefs.demoMode) { model.updatePreferences(prefs.copy(demoMode = it)) }
                }
            }
            SectionLabel(strings(Str.privacy))
            SettingsGroup {
                SettingSwitch(strings(Str.send_crash_reports_and_usage), strings(Str.helps_fix_problems_your_location_is_never_sent), prefs.shareDiagnostics) { model.updatePreferences(prefs.copy(shareDiagnostics = it)) }
            }
            // Rarely needed: folded away so it doesn't sit beside everyday settings, and left out of Simple mode.
            var advanced by rememberSaveable { mutableStateOf(false) }
            if (!simple) Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { advanced = !advanced }.padding(top = TrailSpace.sm),
                verticalAlignment = Alignment.CenterVertically) {
                SectionLabel(strings(Str.advanced), Modifier.weight(1f))
                Icon(painterResource(if (advanced) Res.drawable.ic_expand_less else Res.drawable.ic_expand_more),
                    contentDescription = strings(if (advanced) Str.hide_details else Str.show_details), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AnimatedVisibility(advanced && !simple) {
                SettingsGroup {
                    SettingSlider(strings(Str.phone_height), strings(Str.phone_height_value, phoneHeight), phoneHeight, .5f..3f, { phoneHeight = it }) {
                        model.updatePreferences(prefs.copy(phoneHeightM = phoneHeight.toDouble()))
                    }
                    Text(strings(Str.standing_height_detail), Modifier.padding(start = TrailSpace.lg, end = TrailSpace.lg, bottom = TrailSpace.lg),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            SectionLabel(strings(Str.about), Modifier.padding(top = TrailSpace.sm))
            SettingsGroup {
                val platform = LocalPlatformServices.current
                val email = strings(Str.support_email)
                Column(Modifier.padding(horizontal = TrailSpace.lg, vertical = TrailSpace.lg)) {
                    Text(strings(Str.developed_by), style = MaterialTheme.typography.bodyLarge)
                    val version = platform.appVersion
                    version?.let { Text(strings(Str.app_version, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                HorizontalDivider(Modifier.padding(horizontal = TrailSpace.lg), color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().clickable {
                    platform.openEmail(email, strings(Str.support_subject))
                }.padding(horizontal = TrailSpace.lg, vertical = TrailSpace.md), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(strings(Str.report_an_issue), style = MaterialTheme.typography.bodyLarge)
                        Text(strings(Str.report_an_issue_detail, email), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(painterResource(Res.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(strings(Str.peak_visibility_is_worked_out_from_maps_clouds_trees_location_errors_and_nea),
                Modifier.padding(start = TrailSpace.xs, top = TrailSpace.sm), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) { Column(content = content) }
}

@Composable
private fun SettingSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = TrailSpace.lg, vertical = TrailSpace.lg), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(TrailSpace.md))
        Switch(checked, onChange)
    }
}

@Composable
private fun SettingSlider(title: String, value: String, current: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit, onDone: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(start = TrailSpace.lg, end = TrailSpace.lg, top = TrailSpace.lg, bottom = TrailSpace.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        TrailSlider(current, onChange, range, onValueChangeFinished = onDone)
    }
}

/** Where the phone is right now: a place name when online, otherwise coordinates. */
/**
 * How far peaks are named all the way round: the packs made for this spot, not a far patch borrowed in one direction
 * (that once read "Peaks up to 576 km" at Ghorepani).
 */
internal fun viewRange(state: PanoramaState): Double? = state.viewRangeM ?: state.activePack?.radiusM ?: state.scene?.radiusM

internal fun currentPlace(state: PanoramaState, strings: TrailStrings): String {
    if (state.isDemo) return strings(Str.demo_landscape)
    // Not following the phone's location: the view is from the area's own spot (or one picked on the map), so name that
    // area, not where the phone last was.
    if (!state.followingGps) {
        // Bare coordinates fill the line on their own.
        if (state.isOnline && state.spotName == null) return chosenPlace(state, strings) ?: strings(Str.online_view)
        val area = state.activePack?.name ?: state.spotName ?: return strings(Str.location_off)
        return state.scene?.observer?.groundHeightM?.let { strings(Str.place_with_height, area, height(it, state, strings)) } ?: area
    }
    val fix = state.gpsFix ?: return strings(Str.finding_your_location)
    val where = state.placeName ?: strings(Str.place_coordinates, kotlin.math.abs(fix.point.latitude),
        strings(if (fix.point.latitude >= 0) Str.n else Str.s), kotlin.math.abs(fix.point.longitude), strings(if (fix.point.longitude >= 0) Str.e else Str.w))
    // Height of the ground the view is worked out from, so the subtitle reads like a trail sign: "Dhanaulti · 2245 m".
    val ground = state.scene?.observer?.takeIf { Geography.distance(it.point, fix.point) < 500 }?.groundHeightM
    return ground?.let { strings(Str.place_with_height, where, height(it, state, strings)) } ?: where
}
/**
 * The two lines on a shared picture: the place, then [second] (direction, date). A picture outlives the moment, so it
 * never says "Finding your location…": without a fix it names the open area the view is from, or has no place line.
 */
internal fun shareDetails(state: PanoramaState, strings: TrailStrings, second: String): Pair<String, String> {
    val located = state.isDemo || state.followingGps && state.gpsFix != null
    val place = if (located) currentPlace(state, strings) else if (state.activePack != null || chosenPlace(state, strings) != null) currentPlace(state.copy(followingGps = false), strings) else null
    return if (place != null) place to second else second to ""
}
/**
 * Home's header line: where you are ([currentPlace]) while location is fine, also while a good fix is being refreshed
 * (the place hardly changes in seconds); otherwise the location problem itself (finding, poor accuracy, switched off).
 */
internal fun headerStatus(state: PanoramaState, strings: TrailStrings): String {
    if (state.isDemo || !state.followingGps) return currentPlace(state, strings)
    val fix = state.gpsFix
    val fine = fix != null && fix.accuracyM <= POOR_ACCURACY_M
    return if (fine) currentPlace(state, strings) else state.gpsStatus ?: currentPlace(state, strings)
}
/** Beyond this the location is too rough to line labels up (the camera's alignment uses the same limit). */
internal const val POOR_ACCURACY_M = 50f

/** Distances in lists and captions: whole units from 10 up ("62 km", "15 km"), one decimal below ("3.4 km"). */
internal fun roundedDistance(metres: Double, state: PanoramaState, strings: TrailStrings): String {
    val value = if (state.preferences.useFeet) metres / 1609.344 else metres / 1000
    return if (value < 10) distance(metres, state, strings)
    else strings(if (state.preferences.useFeet) Str.distance_miles_whole else Str.distance_kilometres_whole, value.roundToInt())
}
/** Whole kilometres (or miles): how far one can see is never known to a decimal, so far-view copy shows none. */
internal fun wholeDistance(metres: Double, state: PanoramaState, strings: TrailStrings): String {
    val value = if (state.preferences.useFeet) metres / 1609.344 else metres / 1000
    return strings(if (state.preferences.useFeet) Str.distance_miles_whole else Str.distance_kilometres_whole, value.roundToInt().coerceAtLeast(1))
}
internal fun angleText(degrees: Double, strings: TrailStrings) = strings(if (degrees >= 0) Str.angle_up else Str.angle_down, kotlin.math.abs(degrees))
/** Decimal degrees are also editable input; keep an unambiguous decimal point for parsing. */
internal fun coordinate(value: Double) = formatUs("%.5f", value)
fun height(metres: Double, state: PanoramaState, strings: TrailStrings) = strings(if (state.preferences.useFeet) Str.height_feet else Str.height_metres,
    // Rounded, as Simple mode does, so the same peak never reads 1 m apart between modes.
    kotlin.math.round(if (state.preferences.useFeet) metres * 3.28084 else metres).toInt())
fun distance(metres: Double, state: PanoramaState, strings: TrailStrings) = strings(if (state.preferences.useFeet) Str.distance_miles else Str.distance_kilometres,
    if (state.preferences.useFeet) metres / 1609.344 else metres / 1000)
internal fun cardinal(degrees: Double, strings: TrailStrings) = listOf(strings(Str.n), strings(Str.ne), strings(Str.e), strings(Str.se), strings(Str.s), strings(Str.sw), strings(Str.w), strings(Str.nw))[(Geography.wrap360(degrees + 22.5) / 45).toInt() % 8]
internal fun visibilityName(value: Visibility, strings: TrailStrings) = when (value) {
    Visibility.TERRAIN_VISIBLE -> strings(Str.should_be_in_view)
    Visibility.OCCLUDED -> strings(Str.hidden_behind_a_closer_ridge)
    Visibility.UNCERTAIN -> strings(Str.might_be_hidden)
    Visibility.UNKNOWN -> strings(Str.no_map_data_here)
}

internal fun peakReason(peak: PeakView, strings: TrailStrings): String = when (peak.reason) {
    PeakReason.NO_SUMMIT_DATA -> strings(Str.peak_reason_no_summit)
    PeakReason.HEIGHT_MISMATCH -> strings(Str.peak_reason_height_difference, peak.heightDifferenceM ?: 0)
    PeakReason.VISIBLE -> strings(Str.peak_reason_visible)
    PeakReason.OCCLUDED -> strings(Str.peak_reason_occluded)
    PeakReason.BORDERLINE -> strings(Str.peak_reason_uncertain)
    PeakReason.MISSING_TERRAIN -> strings(Str.peak_reason_missing_path)
}

internal fun storageSize(bytes: Long, strings: TrailStrings): String = if (bytes >= 1_000_000_000)
    strings(Str.storage_gb, bytes / 1_000_000_000.0)
else strings(Str.storage_mb, (bytes + 999_999) / 1_000_000)

/** Whether [tab] shows full screen: Camera (0) and Home (1) have a full-screen mode; Peaks and Regions don't. */
internal fun fullScreenTab(tab: Int, immersive: Boolean): Boolean = immersive && (tab == 0 || tab == 1)
