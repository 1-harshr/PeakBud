package com.harsh.peakbud.feature.panorama

import com.harsh.peakbud.platform.monotonicMillis
import com.harsh.peakbud.platform.currentTimeMillis
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.projection.CameraPose
import com.harsh.peakbud.core.terrain.TerrainEngine
import com.harsh.peakbud.data.online.*
import com.harsh.peakbud.data.peaks.*
import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.data.settings.*
import com.harsh.peakbud.data.terrain.*
import com.harsh.peakbud.data.download.RegionDownloader
import com.harsh.peakbud.data.download.PausedDownloads
import com.harsh.peakbud.data.download.PendingDownload
import com.harsh.peakbud.data.download.ActiveDownload
import com.harsh.peakbud.data.download.ActiveDownloadRecord
import com.harsh.peakbud.device.*
import com.harsh.peakbud.telemetry.Telemetry
import com.harsh.peakbud.feature.camera.CameraAlignmentController
import com.harsh.peakbud.feature.camera.terrainSector
import com.harsh.peakbud.feature.photo.PhotoLabeler
import com.harsh.peakbud.feature.photo.PhotoTerrain
import com.harsh.peakbud.feature.photo.PhotoView
import com.harsh.peakbud.core.alignment.AlignmentHorizon
import com.harsh.peakbud.core.alignment.AlignmentProblem
import com.harsh.peakbud.platform.*
import okio.Buffer
import okio.BufferedSource
import okio.IOException
import okio.use
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock

data class PanoramaState(
    val scene: MountainScene? = null,
    val initialized: Boolean = false,
    val calculating: Boolean = false,
    val message: String? = null,
    val packs: List<RegionPack> = emptyList(),
    val catalog: List<CatalogRegion> = emptyList(),
    val downloadingRegionId: String? = null,
    val pendingDownloads: List<PendingDownload> = emptyList(),
    /** Catalogue areas whose download stopped part-way ([PausedDownloads]). */
    val pausedDownloads: Map<String, Boolean> = emptyMap(),
    val activePack: RegionPack? = null,
    val point: GeoPoint = DemoTerrain.VIEWPOINT,
    val groundOverrideM: Double? = null,
    val heading: Double = 350.0,
    /** Smoothed tilt of the phone's back (degrees above level), kept from the last reading where it pointed somewhere. */
    val pitch: Double = 0.0,
    val fov: Double = 100.0,
    val followingCompass: Boolean = false,
    val followingGps: Boolean = false,
    val gpsStatus: String? = null,
    val gpsFresh: Boolean = false,
    val gpsFix: PositionFix? = null,
    val compassSource: String? = null,
    val cameraPose: CameraPose? = null,
    val poseReliable: Boolean = false,
    val compassStatus: String? = null,
    /** What the running download is doing, in words; null while none runs. */
    val importing: String? = null,
    /** How much of it is here, in percent; null while that can't be said. */
    val importPercent: Int? = null,
    /** Cancel was tapped and the download is winding up. */
    val cancelling: Boolean = false,
    val preferences: Preferences = Preferences(),
    /** Manual label offset in degrees, set with Nudge labels. */
    val labelTrim: Double = 0.0,
    /** Human-readable name of where the phone is, from the geocoder; null offline or before the first fix. */
    val placeName: String? = null,
    /** A small download centred on the phone's position, when catalogue terrain covers it. */
    val nearby: CatalogRegion? = null,
    /** Which area to download first from here (see [AreaRecommendation]); null until planned. */
    val recommendation: AreaRecommendation.Result? = null,
    /** Null until DataStore has been read, so the first-run tutorial never flashes for returning users. */
    val tutorialSeen: Boolean? = null,
    /** Peak chosen with "Show on Home" or "Find in camera": always labelled, ringed, and guided to on the camera. */
    val focusedPeakId: String? = null,
    /** 1° tiles (like N30E079.hgt) the current view reads, from the terrain pool; the coverage map marks them in use. */
    val viewTiles: Set<String> = emptySet(),
    /** How far the view reaches in every direction ([com.harsh.peakbud.data.regions.ViewTerrain.rangeM]); null until known. */
    val viewRangeM: Double? = null,
    /** The area GPS just switched away from, so Home can offer Undo; cleared by Undo, dismissing, or a manual pick. */
    val switchedFrom: RegionPack? = null,
    /** Why there is no view from [point] in the active area; shown once, inside the skyline, with ways out. */
    val spotProblem: SpotProblem? = null,
    /** One-time hints already used up (see [Hint]); null until DataStore has been read, so none flash for returning users. */
    val hintsSeen: Set<String>? = null,
    /** Distant terrain that may be seen from here but is not on the phone, offered once per area on Home (see [ViewReach]). */
    val farOffer: FarViewPlan? = null,
    /** A download the system cut short (app closed, or background time ran out), offered again with Retry. */
    val interrupted: InterruptedDownload? = null,
    /** Location access was refused: Home says so, with a way to the app's system settings, until it is granted or closed. */
    val locationBlocked: Boolean = false,
    /** A short confirmation (a download started or finished) that the screen shows briefly and then clears ([Toast.SHOWN_MS]). */
    val toast: Toast? = null,
    /** What an online view is still loading; null when it has everything, and outside online mode. */
    val onlineProgress: OnlineView.Progress? = null,
    /** How the online view's peak names are coming along; null outside online mode and before a view loads. */
    val onlineNames: OnlineView.Names? = null,
    /** The online view could not start for want of a connection; it keeps trying, and Home offers Retry and Go offline. */
    val onlineUnreachable: Boolean = false,
    /** What the spot chosen with "Choose spot" is called, while the view is from there. */
    val spotName: String? = null,
) {
    val focusedPeak: PeakView? get() = focusedPeakId?.let { id -> scene?.peaks?.firstOrNull { it.peak.id == id } }
    /** Fictional terrain is shown only while demo mode is switched on in Settings. */
    val isDemo: Boolean get() = activePack == null && preferences.demoMode
    /** Terrain is streamed for wherever [point] is, instead of read from a downloaded area. */
    /** Whether [region]'s own download stopped part-way and can be resumed. */
    fun isPaused(region: CatalogRegion): Boolean = region.id in pausedDownloads && region.tiles.any { tile -> pendingDownloads.any { it.address == tile.url } }
    val isOnline: Boolean get() = activePack == null && preferences.onlineMode && !preferences.demoMode
    /** Nothing to show: no region selected, and neither demo nor online mode is on. */
    val noRegion: Boolean get() = activePack == null && !preferences.demoMode && !preferences.onlineMode
}

enum class SpotProblem {
    /** The viewpoint is outside the active area's observer box and standing area ([RegionPack.canStand]). */
    OUTSIDE_AREA,
    /** The area has no terrain sample at the viewpoint. */
    NO_DATA,
}

/** A passing message: shown for [SHOWN_MS], then cleared with [PanoramaViewModel.clearToast]. [id] tells repeats of the same text apart. */
data class Toast(val text: String, val id: Long, /** Something finished (a check), rather than started. */ val done: Boolean = false) {
    companion object {
        const val SHOWN_MS = 3_500L
        /** Messages ([PanoramaState.message]) stay a little longer: they explain something that went wrong. */
        const val MESSAGE_SHOWN_MS = 6_000L
        /** "Switched to …" keeps its Undo up long enough to reach for it. */
        const val UNDO_SHOWN_MS = 8_000L
    }
}

/** [download] stopped before it finished; the bar at the top says why and offers to carry on. */
data class InterruptedDownload(val download: ActiveDownload, val reason: StopReason)
enum class StopReason { /** In an earlier run of the app. */ CLOSED, /** The system withdrew the app's time in the background. */ BACKGROUND, CONNECTION, OTHER }

/** Downloads running in this process, across view models (a second window gets its own), so one never sees another's as interrupted. */
private object RunningDownloads { var count = 0 }

/** How long online mode waits before trying again after finding no connection. */
private const val ONLINE_RETRY_MS = 15_000L
/** Waits before asking for missing peak names or terrain again. */
private val MISSING_RETRIES_MS = listOf(20_000L, 60_000L, 180_000L)

private class SpotException(val problem: SpotProblem) : IllegalArgumentException(problem.name)

class PanoramaViewModel(
    private val platform: PlatformServices = AppGraph.services,
    private val database: PeakDatabase = AppGraph.database,
    private val settings: AppSettings = AppGraph.settings,
) : ViewModel() {
    private val strings = TrailStrings.Default
    private val mutable = MutableStateFlow(PanoramaState())
    val state: StateFlow<PanoramaState> = mutable.asStateFlow()
    private val store = RegionStore(platform.storageDir.resolve("regions"))
    private val downloader = RegionDownloader(platform.storageDir.resolve("downloads"))
    /** Areas published after this build (new treks), checked against the pack format before they are offered. */
    private val published = RemoteCatalog(platform.storageDir.resolve("published"), platform.catalogUrl,
        validate = { manifest -> store.parse(manifest, platform.storageDir.resolve("published")) })

    /** A catalogue area's file: generated for Around-me packs, then published areas, then those bundled with the app. */
    private fun catalogAsset(path: String): BufferedSource =
        Vicinity.generatedAsset(path)?.let { Buffer().write(it) } ?: published.openAsset(path) ?: platform.openAsset(path)
    private var calculation: Job? = null
    /** The area that was open when Demo mode was switched on; it comes back when Demo mode is switched off. */
    private var areaBeforeDemo: RegionPack? = null
    /** The area that was open when online mode was switched on; it comes back when online mode is switched off. */
    private var areaBeforeOnline: RegionPack? = null
    private val online by lazy {
        OnlineView(TerrariumTiles(platform.cacheDir.resolve("online-terrain")), OnlinePeaks(platform.cacheDir.resolve("online-peaks")),
            { relief }, log = { Telemetry.log(it) })
    }
    private val onlinePeakSearch by lazy { OnlinePeakSearch() }
    /** Camera alignment state lives here, apart from the raw sensor pose in [state]. */
    val alignment = CameraAlignmentController(viewModelScope, log = { Telemetry.log(it) })
    private var importJob: Job? = null
    /** What the running download is, on disk, so the next launch can offer it again if the app is killed mid-way. */
    private val activeRecord = ActiveDownloadRecord(platform.storageDir.resolve("active-download.json"))
    private val pausedRecord = PausedDownloads(platform.storageDir.resolve("paused-downloads.json"))
    /** The running download's background allowance, which also shows its progress in a notification on Android. */
    private var work: BackgroundWork? = null
    /** Set by [cancelImport]: a download cancelled by the person is forgotten, one cancelled by the app closing is not. */
    private var userCancelled = false
    /** The interrupted download Retry is starting again, while it runs. */
    private var retrying: ActiveDownload? = null
    private var lastGpsPoint: GeoPoint? = null
    private var gpsAccuracyM = 0.0
    private var yawTrim = 0.0
    private var lastSmoothedHeading: Double? = null
    private var lastFixElapsedMs: Long? = null
    private var declinationKey: Triple<GeoPoint, Int, Long>? = null
    private var declination = 0.0
    private var namedPoint: GeoPoint? = null
    private var namingJob: Job? = null
    /** Packs whose terrain or peaks the current view uses, so deleting any of them recalculates it. */
    @kotlin.concurrent.Volatile private var viewKeys = emptySet<String>()
    /** Starting location following on its own: once at launch and on a later grant, never per screen rebuild. */
    private val locationStart = LocationStart()
    /** A spot to look at online once online mode is on ([lookOnline]). */
    private class OnlineSpot(val point: GeoPoint, val groundM: Double?, val summit: Boolean, val name: String?)
    private var onlineSpot: OnlineSpot? = null
    /** Keys of the areas opened this session, most recent last; deleting the open area falls back to these. */
    private val recentAreas = mutableListOf<String>()
    private fun rememberOpened(pack: RegionPack) { recentAreas.remove(pack.key); recentAreas.add(pack.key) }

    init {
        viewModelScope.launch {
            launch {
                settings.tutorialSeen.catch { emit(true) }.collect { seen -> mutable.update { it.copy(tutorialSeen = seen) } }
            }
            launch {
                settings.hintsSeen.catch { emit(setOf(Hint.DRAG_SKYLINE, Hint.MAP_SELECT)) }.collect { seen -> mutable.update { it.copy(hintsSeen = seen) } }
            }
            settings.preferences.catch { e -> Telemetry.error("settings read", e); mutable.update { it.copy(message = strings(Str.settings_read_failed)) }; emit(Preferences()) }
                .collect { value ->
                    val previous = mutable.value.preferences
                    if (!mutable.value.initialized || previous.shareDiagnostics != value.shareDiagnostics) Telemetry.setEnabled(value.shareDiagnostics)
                    Telemetry.key("demo_mode", value.demoMode.toString())
                    mutable.update { it.copy(preferences = value) }
                    // Switching Demo mode on shows the made-up landscape from its own viewpoint (the phone's real position
                    // lies outside it), setting any open area aside without forgetting it; switching it off brings that
                    // area back. Picking an area while in Demo mode switches Demo mode off (see selectRegion).
                    if (!previous.demoMode && value.demoMode) {
                        (mutable.value.activePack ?: areaBeforeOnline)?.let { areaBeforeDemo = it }
                        areaBeforeOnline = null
                        locationStart.spotChosen = false
                        calculation?.cancel()
                        alignment.reset()
                        mutable.update { it.copy(activePack = null, point = DemoTerrain.VIEWPOINT, heading = 350.0, groundOverrideM = null, followingGps = false, spotName = null,
                            followingCompass = false, cameraPose = null, gpsStatus = null, message = null, focusedPeakId = null, switchedFrom = null, farOffer = null) }
                    }
                    // At launch the first read arrives before the saved area is known; the launch block below handles that.
                    // Online mode stays chosen under Demo mode, so leaving Demo mode comes back to it.
                    val leftDemo = previous.demoMode && !value.demoMode
                    if (value.onlineMode && !value.demoMode && (!previous.onlineMode || leftDemo) && mutable.value.initialized) enterOnline()
                    val restore = when {
                        value.onlineMode -> null
                        leftDemo -> areaBeforeDemo.also { areaBeforeDemo = null }
                        previous.onlineMode && !value.demoMode -> areaBeforeOnline.also { areaBeforeOnline = null }
                        else -> null
                    }
                    // A spot chosen online means nothing offline: look from the phone's own position again.
                    if (previous.onlineMode && !value.onlineMode && !value.demoMode && mutable.value.let { it.activePack == null && !it.followingGps }) {
                        mutable.update { it.copy(point = it.gpsFix?.point ?: DemoTerrain.VIEWPOINT, groundOverrideM = null) }
                        if (platform.hasPermission(AppPermission.LOCATION)) startGps()
                    }
                    if (restore != null) openArea(restore, follow = mutable.value.followingGps)
                    else if (previous.phoneHeightM != value.phoneHeightM || previous.demoMode != value.demoMode || previous.onlineMode != value.onlineMode) recalculate()
                    // A new view distance online: the view on screen stays while the new one loads.
                    else if (previous.onlineRangeKm != value.onlineRangeKm && mutable.value.let { it.initialized && it.isOnline }) {
                        calculation?.cancel()
                        recalculateOnline(mutable.value, keepScene = true)
                    }
                    if (leftDemo && !value.onlineMode && mutable.value.followAfterDemo(restore != null, locationStart.spotChosen) &&
                        platform.hasPermission(AppPermission.LOCATION)) startGps()
                }
        }
        viewModelScope.launch {
            val packs = withContext(Dispatchers.IO) { store.cleanupInterruptedInstalls(); store.installed() }
            val bundled = withContext(Dispatchers.IO) { RegionCatalog.load(platform::openAsset) }
            mutable.update { it.copy(packs = packs, catalog = RegionCatalog.merge(bundled, withContext(Dispatchers.IO) { published.regions() })) }
            // Newly published areas appear once fetched; offline, the last fetched copy serves.
            launch {
                val changed = withContext(Dispatchers.IO) {
                    runCatching { published.sync() }.onFailure { if (it !is IOException) Telemetry.error("published catalogue", it) }.getOrDefault(false)
                }
                if (changed) mutable.update { it.copy(catalog = RegionCatalog.merge(bundled, published.regions())) }
            }
            refreshDownloads()
            mutable.update { it.copy(pausedDownloads = pausedRecord.read()) }
            offerInterruptedDownload(packs)
            clearLeftovers()
            val selected = runCatching { settings.selectedRegion.first() }.getOrNull()
            val saved = packs.firstOrNull { it.key == selected && it.kind == PackKind.AREA }
            // Opened in Demo mode: keep the saved area for when Demo mode is switched off.
            // Settings may still be on their way; opening an area switches online mode off, so be sure of it first.
            val preferences = runCatching { settings.preferences.first() }.getOrDefault(mutable.value.preferences)
            if (preferences.demoMode) { areaBeforeDemo = saved; recalculate() }
            else if (preferences.onlineMode) { areaBeforeOnline = saved; mutable.update { it.copy(preferences = preferences) }; recalculate() }
            else selectRegion(saved)
            mutable.update { it.copy(initialized = true) }
        }
    }

    /** Online mode was switched on: set the open area aside and look from the phone's position, or the spot already chosen. */
    private fun enterOnline() {
        val input = mutable.value
        areaBeforeOnline = input.activePack ?: areaBeforeDemo
        areaBeforeDemo = null
        calculation?.cancel()
        alignment.reset()
        val chosen = onlineSpot
        onlineSpot = null
        if (chosen != null) {
            mutable.update { it.copy(activePack = null, message = null, focusedPeakId = null, switchedFrom = null, farOffer = null) }
            standAt(chosen.point, chosen.groundM, chosen.summit, chosen.name)
            return
        }
        val here = input.gpsFix?.point
        mutable.update { it.copy(activePack = null, point = if (it.followingGps && here != null) here else it.point,
            spotName = (input.spotName ?: input.activePack?.name).takeIf { !input.followingGps }, message = null, focusedPeakId = null, switchedFrom = null, farOffer = null) }
        if (!input.followingGps && input.point == DemoTerrain.VIEWPOINT) {
            if (platform.hasPermission(AppPermission.LOCATION)) startGps() else locationDenied()
        }
    }

    /**
     * The view in online mode: each stage of [OnlineView.load] is worked out and shown, replacing the coarser one before.
     * [again]: only what was missing from the view on screen is asked for.
     */
    private fun recalculateOnline(input: PanoramaState, keepScene: Boolean = false, again: Boolean = false) {
        // No spot yet (the state starts at the demo viewpoint): wait for a fix or a chosen spot rather than load Nepal.
        if (input.point == DemoTerrain.VIEWPOINT) {
            mutable.update { it.copy(calculating = false, scene = null, message = null, spotProblem = null, viewTiles = emptySet(), viewRangeM = null, onlineProgress = null,
                onlineNames = null, onlineUnreachable = false) }
            return
        }
        calculation = viewModelScope.launch {
            mutable.update { it.copy(calculating = true, scene = it.scene.takeIf { keepScene }, message = null, spotProblem = null, viewTiles = emptySet(),
                viewRangeM = it.viewRangeM.takeIf { keepScene }, onlineProgress = null, onlineNames = null, onlineUnreachable = false) }
            val load = currentCoroutineContext()
            var retries = 0
            while (true) try {
                val complete = online.load(input.point, input.preferences.phoneHeightM, input.groundOverrideM,
                    progress = { value -> viewModelScope.launch { if (load.isActive) mutable.update { it.copy(onlineProgress = value) } } },
                    naming = { value -> viewModelScope.launch { if (load.isActive) mutable.update { it.copy(onlineNames = value) } } },
                    maxM = input.preferences.onlineRangeKm.takeIf { it > 0 }?.let { it * 1_000.0 } ?: Double.POSITIVE_INFINITY,
                    again = again || retries > 0) { stage ->
                    val context = currentCoroutineContext()
                    val scene = onlineScene(stage, input.point, input.preferences.phoneHeightM, if (input.followingGps) gpsAccuracyM else 0.0)
                    withContext(Dispatchers.Main) {
                        context.ensureActive()
                        mutable.update { it.copy(scene = scene, viewRangeM = stage.settings.radiusM, onlineUnreachable = false,
                            message = if (stage.final && stage.missingTiles > 0 && retries == 0) strings(Str.online_partial) else it.message) }
                    }
                }
                mutable.update { it.copy(calculating = false, onlineProgress = null) }
                // Names or terrain still missing: ask again now and then, with growing waits, behind the Retry button.
                if (complete || retries >= MISSING_RETRIES_MS.size) break
                delay(MISSING_RETRIES_MS[retries++])
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                ensureActive()
                if (error !is IOException) Telemetry.error("online view", error)
                val unreachable = error is OnlineUnavailableException
                mutable.update { it.copy(calculating = false, onlineProgress = null, onlineNames = null, onlineUnreachable = unreachable,
                    message = if (unreachable) it.message else strings(Str.couldn_t_work_out_the_view_from_here_please_try_again)) }
                // Without a connection, keep trying quietly: nothing else would once the person stands still.
                if (!unreachable) break
                delay(ONLINE_RETRY_MS)
            }
        }
    }

    /** Retry in online mode: starts over without a view; with one, keeps it on screen while the missing names are asked for. */
    fun retryOnline() {
        val input = mutable.value
        if (!input.isOnline) return
        if (input.scene == null) { recalculate(); return }
        calculation?.cancel()
        recalculateOnline(input, keepScene = true, again = true)
    }

    /** Leaves online mode; the area that was open before comes back. */
    fun goOffline() = updatePreferences(mutable.value.preferences.copy(onlineMode = false))
    fun goOnline() = updatePreferences(mutable.value.preferences.copy(onlineMode = true, demoMode = false))
    /** Looks from [point] online, switching to online mode first: the way in for a spot no download covers. */
    fun lookOnline(point: GeoPoint, groundHeight: Double?, summit: Boolean, name: String?) {
        if (mutable.value.isOnline) { standAt(point, groundHeight, summit, name); return }
        onlineSpot = OnlineSpot(point, groundHeight, summit, name)
        goOnline()
    }

    fun recalculate() {
        alignment.reset()
        calculation?.cancel()
        val input = mutable.value
        if (input.isOnline) { recalculateOnline(input); return }
        if (input.onlineProgress != null || input.onlineNames != null || input.onlineUnreachable)
            mutable.update { it.copy(onlineProgress = null, onlineNames = null, onlineUnreachable = false) }
        if (input.noRegion) { mutable.update { it.copy(calculating = false, scene = null, message = null, spotProblem = null, viewTiles = emptySet(), viewRangeM = null) }; return }
        calculation = viewModelScope.launch {
            mutable.update { it.copy(calculating = true, scene = null, message = null, spotProblem = null) }
            try {
                // HGT is a bounded file-backed reader. Keep mixed file/CPU work off Main.
                val calculationStarted = monotonicMillis()
                val scene = withContext(Dispatchers.IO) {
                    val context = currentCoroutineContext()
                    calculateScene(input.activePack, input.point, input, { input.groundOverrideM }, if (input.followingGps) gpsAccuracyM else 0.0,
                        onView = { view ->
                            viewKeys = view?.packs.orEmpty().map { it.key }.toSet()
                            val tiles = view?.tiles.orEmpty()
                            val range = view?.rangeM
                            viewModelScope.launch { if (context.isActive) mutable.update { s -> s.copy(viewTiles = tiles, viewRangeM = range) } }
                            Telemetry.log("terrain verified in ${monotonicMillis() - calculationStarted} ms, ${view?.packs?.size ?: 0} packs, view ${((view?.radiusM ?: 0.0) / 1000).toInt()} km")
                        },
                        // Publish partial scenes so nearby labels appear while distant peaks are still being checked.
                        onProgress = { partial ->
                            // Serialize the cancellation check and publication with viewpoint/region changes
                            // on Main. An IO callback must not restore an old scene after recalculate clears it.
                            viewModelScope.launch {
                                if (context.isActive) {
                                    if (mutable.value.scene == null) Telemetry.log("first peaks ready in ${monotonicMillis() - calculationStarted} ms: ${partial.peaks.size} so far")
                                    mutable.update { s -> s.copy(scene = partial) }
                                }
                            }
                        })
                }
                ensureActive()
                Telemetry.log("terrain calculated ${scene.peaks.size} candidates in ${monotonicMillis() - calculationStarted} ms")
                mutable.update { it.copy(scene = scene, calculating = false) }
                input.activePack?.let { pack -> offerFarView(pack, input.point); addPeakNames(pack, mutable.value.packs.filter { it.key in viewKeys }) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                ensureActive() // A cancelled observer/region must not publish a stale failure.
                // Outside-area and no-data cases are expected (require/error); anything else is a bug worth reporting.
                if (error is IllegalArgumentException || error is IllegalStateException) Telemetry.log("view not calculated: ${error.message}")
                else Telemetry.error("calculate view", error)
                // A spot problem is explained once, inside the skyline; only unexpected failures use the banner.
                val problem = (error as? SpotException)?.problem
                mutable.update { it.copy(calculating = false, scene = null, viewTiles = emptySet(), viewRangeM = null, spotProblem = problem,
                    message = if (problem != null) null else strings(Str.couldn_t_work_out_the_view_from_here_please_try_again)) }
            }
        }
    }

    /**
     * What can be seen from [point] in [pack] (the demo landscape when null), with terrain other installed packs hold.
     * [ground] may replace the terrain's height at the point. Runs on the caller's (IO) thread; used for Home's view and
     * for photos.
     */
    private suspend fun calculateScene(pack: RegionPack?, point: GeoPoint, input: PanoramaState, ground: (Double) -> Double?, accuracyM: Double,
                                       onView: (ViewTerrain?) -> Unit = {}, onProgress: (MountainScene) -> Unit = {}): MountainScene {
        val context = currentCoroutineContext()
        if (pack != null && !pack.canStand(point)) throw SpotException(SpotProblem.OUTSIDE_AREA)
        // The active area plus any tiles other installed packs hold around it, each verified before use.
        val view = pack?.let { store.viewTerrain(it, point, input.packs) { context.ensureActive() } }
        onView(view)
        val terrain: Terrain = view?.terrain ?: DemoTerrain()
        return terrain.use {
            val sample = it.sample(point) as? TerrainSample.Valid ?: throw SpotException(SpotProblem.NO_DATA)
            val observer = Observer(point, ground(sample.heightM) ?: sample.heightM, input.preferences.phoneHeightM, it.datum, accuracyM,
                if (pack == null) 0.0 else 10.0)
            val peaks = if (view == null) DemoTerrain.peaks else {
                view.packs.forEach { source -> cachePeaks(source) }
                val keys = view.packs.map { source -> source.key }
                val box = Geography.viewingBounds(point, view.radiusM)
                val local = distinctPeaks(database.peaks().candidatesIn(keys, box.south, box.west, box.north, box.east), keys)
                // Major summits from the bundled world list name distant peaks the packs' own lists miss;
                // only where terrain is on the phone, as the engine can judge no others.
                val world = worldPeaks?.within(box).orEmpty().filter { peak ->
                    HgtTerrain.tileName(kotlin.math.floor(peak.point.latitude).toInt(), kotlin.math.floor(peak.point.longitude).toInt()) in view.tiles
                }
                mergePeaks(withoutRespelled(local), world)
            }
            // The area's own radius is fully covered; borrowed terrain extends the view only where it reaches.
            val radius = view?.radiusM ?: 50_000.0
            TerrainEngine().calculate(observer, it, peaks, CalculationSettings(radius, coverageM = pack?.radiusM ?: radius),
                onProgress = onProgress) { context.ensureActive() }
        }
    }

    /** One stage of an online view worked out for an eye at [point]. */
    private suspend fun onlineScene(stage: OnlineView.Stage, point: GeoPoint, phoneHeightM: Double, accuracyM: Double): MountainScene {
        val context = currentCoroutineContext()
        return TerrainEngine(TerrainEngine.ONLINE_OWN_RIDGE_M).calculate(Observer(point, stage.groundM, phoneHeightM, stage.terrain.datum, accuracyM, 10.0),
            stage.terrain, stage.peaks, stage.settings) { context.ensureActive() }
    }

    /**
     * Peak names on a photo already on the phone; its view is worked out beside Home's, which stays where it is. A
     * downloaded area is used where the photo was taken in one (without a connection that is all there is); anywhere
     * else, and always in online mode, the view comes from the internet and nothing has to be downloaded first.
     */
    val photos = PhotoLabeler(viewModelScope, object : PhotoTerrain {
        private fun area(point: GeoPoint) = mutable.value.let { SpotSearch.standingArea(point, it.packs, it.activePack) }
        override fun online(point: GeoPoint) = mutable.value.isOnline || area(point) == null
        override suspend fun placeName(point: GeoPoint) = platform.placeName(point)
        override suspend fun view(point: GeoPoint, again: Boolean, ground: (Double) -> Double?, naming: (OnlineView.Names) -> Unit, show: suspend (PhotoView) -> Unit) {
            val input = mutable.value
            val pack = area(point)
            if (pack != null && !input.isOnline) { downloaded(pack, point, input, ground, show); return }
            var retries = 0
            try {
                // As on Home, what is missing is asked for again now and then.
                while (!online.load(point, input.preferences.phoneHeightM, null, progress = {}, naming = naming, raise = ground, again = again || retries > 0) { stage ->
                        val scene = onlineScene(stage, point, input.preferences.phoneHeightM, 0.0)
                        show(PhotoView(scene, final = stage.final) { heading, halfWidth, checkpoint ->
                            AlignmentHorizon.sector(scene.observer, stage.terrain, heading, halfWidth, stage.settings.radiusM, .2, checkpoint = checkpoint)
                        })
                    } && retries < MISSING_RETRIES_MS.size) delay(MISSING_RETRIES_MS[retries++])
            } catch (unavailable: OnlineUnavailableException) {
                if (pack == null) throw unavailable
                naming(OnlineView.Names.LOADED)
                downloaded(pack, point, input, ground, show)
            }
        }
        private suspend fun downloaded(pack: RegionPack, point: GeoPoint, input: PanoramaState, ground: (Double) -> Double?, show: suspend (PhotoView) -> Unit) {
            val scene = withContext(Dispatchers.IO) { calculateScene(pack, point, input, ground, 0.0) }
            // The area's name says where the photo was taken only around the spots it is named for, not everywhere it has terrain.
            show(PhotoView(scene, pack.name.takeIf { pack.observerBounds.contains(point) }) { heading, halfWidth, checkpoint ->
                terrainSector(CameraAlignmentController.Target(pack, point, scene.observer.groundHeightM, scene.observer.phoneHeightM, 60.0), heading, halfWidth, checkpoint)
            })
        }
        override fun declination(point: GeoPoint, altitudeM: Double, epochMs: Long) =
            platform.magneticDeclination(point.latitude, point.longitude, altitudeM, epochMs.takeIf { it > 0 } ?: currentTimeMillis())
    })

    /** Loads a pack's peak catalogue into the database once; later views read it from there. */
    private suspend fun cachePeaks(pack: RegionPack, again: Boolean = false) {
        if (!again && database.peaks().region(pack.key) != null) return
        val records = store.peaks(pack)
        database.peaks().replace(pack.key,
            records.map { p -> PeakRecord(pack.key, p.id, p.name, p.point.latitude, p.point.longitude, p.publishedHeightM, p.source) },
            RegionRecord(pack.key, pack.id, pack.name, pack.version))
    }

    /** "Align with camera": predict the skyline from the downloaded terrain and match camera frames against it. */
    fun startAlignment(hfovDeg: Double?) {
        val input = mutable.value
        val pack = input.activePack
        val blocker = input.alignmentBlocker(hfovDeg)
        Telemetry.event("align_start", "blocked" to (blocker?.name?.lowercase() ?: "no"))
        val target = if (pack != null && hfovDeg != null) CameraAlignmentController.Target(pack, input.point,
            input.groundOverrideM ?: input.scene?.observer?.groundHeightM, input.preferences.phoneHeightM, hfovDeg) else null
        alignment.start(target, input.cameraPose, blocker)
    }
    fun resetAlignment() = alignment.reset()
    /** Called when the tutorial is finished or skipped; persisted so it shows only once. */
    fun markTutorialSeen() {
        if (mutable.value.tutorialSeen == true) return
        mutable.update { it.copy(tutorialSeen = true) }
        Telemetry.event("tutorial_closed")
        viewModelScope.launch { runCatching { settings.markTutorialSeen() }.onFailure { Telemetry.error("tutorial seen write", it) } }
    }
    /** A one-time hint was acted on (dragged the skyline, selected a map tile); persisted so it never shows again. */
    fun markHintSeen(hint: String) {
        val seen = mutable.value.hintsSeen ?: return
        if (hint in seen) return
        mutable.update { it.copy(hintsSeen = seen + hint) }
        viewModelScope.launch { runCatching { settings.markHintSeen(hint) }.onFailure { Telemetry.error("hint seen write", it) } }
    }
    /** Warm the terrain prediction for the current direction while the Camera tab is open. */
    fun prefetchAlignment(hfovDeg: Double?) {
        val input = mutable.value
        val pack = input.activePack ?: return
        val pose = input.cameraPose ?: return
        if (hfovDeg == null || hfovDeg !in 20.0..120.0 || !pack.canStand(input.point)) return
        alignment.prefetch(CameraAlignmentController.Target(pack, input.point, input.groundOverrideM ?: input.scene?.observer?.groundHeightM,
            input.preferences.phoneHeightM, hfovDeg), pose.heading)
    }

    fun manualViewpoint(point: GeoPoint, groundHeight: Double?, name: String? = null) {
        alignment.reset()
        locationStart.spotChosen = true
        mutable.update { it.copy(point = point, groundOverrideM = groundHeight, followingGps = false, gpsStatus = null, spotName = name) }
        recalculate()
    }
    /** What "Choose spot" found on the phone for a query: typed coordinates, or peaks and areas by name. */
    data class SpotMatches(val coordinates: SpotSearch.Coordinates? = null, val peaks: List<SpotSearch.PeakHit> = emptyList(),
                           val areas: List<SpotSearch.AreaHit> = emptyList()) {
        val isEmpty: Boolean get() = coordinates == null && peaks.isEmpty() && areas.isEmpty()
    }

    /** Folded peak names of the installed packs (by pack key set) and of the world list, built on the first search. */
    private var spotIndex: Pair<Set<String>, List<SpotSearch.Entry>>? = null
    private val spotIndexLock = kotlinx.coroutines.sync.Mutex()
    private val worldEntries: List<SpotSearch.Entry> by lazy { worldPeaks?.all?.map { SpotSearch.Entry(it, null) }.orEmpty() }

    private suspend fun spotEntries(packs: List<RegionPack>): List<SpotSearch.Entry> = spotIndexLock.withLock {
        val keys = packs.map { it.key }.toSet()
        spotIndex?.takeIf { it.first == keys }?.let { return@withLock it.second }
        // A pack's peaks reach the database the first time a view uses it; search needs those not opened yet too.
        packs.forEach { pack ->
            try { cachePeaks(pack) } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Telemetry.error("search peak cache", error) }
        }
        val local = database.peaks().allIn(keys.toList()).map { SpotSearch.Entry(it.toPeak(), it.packKey) }
        (local + worldEntries).also { spotIndex = keys to it }
    }

    /**
     * Peaks and areas on the phone matching [query], or the coordinates it spells. Never leaves the phone and is never
     * logged: what people search for says where they are or plan to go.
     */
    suspend fun searchSpots(query: String): SpotMatches {
        val input = mutable.value
        // A failure here must never escape: it runs in the dialog's effect, where it would stop the whole UI.
        val coordinates = try { SpotSearch.parseCoordinates(query) } catch (error: Exception) { Telemetry.error("search coordinates", error); null }
        coordinates?.let { return SpotMatches(coordinates = it) }
        // Online mode uses no names from the phone: peaks are looked up live (searchOnlinePeaks), and areas are for downloading.
        if (input.isOnline) return SpotMatches()
        return withContext(Dispatchers.IO) { SpotMatches(peaks = searchPeaks(query), areas = SpotSearch.areas(query, input.packs, input.catalog)) }
    }

    /**
     * Peaks matching [query] in the phone's own lists (downloaded areas and the world list), in either mode: "Download an
     * area" prepares for offline use even while online mode is on. Never leaves the phone and is never logged.
     */
    suspend fun searchPeaks(query: String): List<SpotSearch.PeakHit> = withContext(Dispatchers.IO) {
        // One letter finds no peaks, so the index needn't be built for it.
        if (SpotSearch.fold(query).length < SpotSearch.PEAK_MIN_LENGTH) return@withContext emptyList()
        val input = mutable.value
        val entries = try { spotEntries(input.packs) } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Telemetry.error("search peaks", error); worldEntries }
        SpotSearch.peaks(query, entries, input.packs, input.point)
    }

    /** What a shortened map link stands for, asked of Google when the person taps; null offline or on any failure. Not logged. */
    suspend fun resolveLink(link: MapLinks.Found.Short): MapLinks.Found? = withContext(Dispatchers.IO) {
        try { MapLinks.resolve(link, com.harsh.peakbud.platform.platformHttp()) }
        catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
    }

    /** Towns, villages and trailheads from the platform geocoder (Google on Android, Apple on iOS); null offline or on any failure. */
    suspend fun searchPlaces(query: String): List<AreaPlace>? = try { platform.searchPlaces(query) }
        catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }

    /** OpenStreetMap peaks by name, for "Choose spot" in online mode; null offline or on any failure. */
    suspend fun searchOnlinePeaks(query: String): List<AreaPlace>? = try {
        withContext(Dispatchers.IO) { val context = currentCoroutineContext(); onlinePeakSearch.find(query) { context.ensureActive() } }
    } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }

    /**
     * Stand at [point] from "Choose spot": in the active area when it covers the spot, otherwise in a downloaded area that
     * does (opening it). False when no downloaded area does, and nothing changes.
     */
    fun standAt(point: GeoPoint, groundHeight: Double?, summit: Boolean = false, name: String? = null): Boolean {
        val input = mutable.value
        if (input.isOnline) {
            manualViewpoint(point, groundHeight, name)
            if (summit) viewModelScope.launch {
                val top = try { online.summitNear(point) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { return@launch }
                if (top != point && mutable.value.let { it.isOnline && it.point == point && !it.followingGps }) manualViewpoint(top, null, name)
            }
            return true
        }
        val pack = SpotSearch.standingArea(point, input.packs, input.activePack) ?: return false
        if (pack.key != input.activePack?.key || input.isDemo) selectRegion(pack)
        manualViewpoint(point, groundHeight, name)
        // A peak's listed point can sit on a slope below its top: move up to the high point nearby, unless the
        // spot changed meanwhile.
        if (summit) viewModelScope.launch {
            val top = try {
                withContext(Dispatchers.IO) {
                    store.viewTerrain(pack, point, mutable.value.packs, maxRadiusM = SpotSearch.SUMMIT_SEARCH_M * 2).terrain.use { SpotSearch.summitNear(it, point) }
                }
            } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) { Telemetry.error("summit search", error); return@launch }
            if (top != point && mutable.value.point == point && !mutable.value.followingGps && pack.canStand(top)) manualViewpoint(top, null, name)
        }
        return true
    }

    /**
     * "My current location" from "Choose spot": the view moves to the last fix at once and follows from there, in either
     * mode. False when no downloaded area covers it, and nothing changes.
     */
    fun standAtMyLocation(): Boolean {
        val input = mutable.value
        val here = input.gpsFix?.point ?: return false
        if (!input.isOnline) {
            val pack = SpotSearch.standingArea(here, input.packs, input.activePack) ?: return false
            if (pack.key != input.activePack?.key) openArea(pack, follow = true)
        }
        startGps()
        lastGpsPoint = here
        mutable.update { it.copy(point = here, groundOverrideM = null) }
        recalculate()
        return true
    }

    /** Download a catalogue area found by "Choose spot", then stand at [point] in it when it covers it. */
    fun downloadAndStand(region: CatalogRegion, point: GeoPoint) {
        if (importJob?.isCompleted == false) return
        downloadRegion(region)
        val job = importJob ?: return
        // Stand there only if nothing else was chosen while it downloaded (another spot, area or "Use my location").
        val chosenAt = mutable.value.let { it.point to it.followingGps }
        viewModelScope.launch {
            job.join()
            val pack = mutable.value.activePack ?: return@launch
            val unchanged = mutable.value.let { it.followingGps == chosenAt.second && (it.followingGps || it.point == chosenAt.first || it.activePack?.id == region.id) }
            if (pack.id == region.id && pack.canStand(point) && unchanged) manualViewpoint(point, null)
        }
    }

    /** A finished download opens, unless online mode was switched on meanwhile: then it waits for when that is switched off. */
    private fun openDownloaded(pack: RegionPack) { if (mutable.value.isOnline) areaBeforeOnline = pack else selectRegion(pack) }

    fun selectRegion(pack: RegionPack?) = openArea(pack, follow = false)
    /**
     * Opens [pack]. With [follow], the view follows the current fix when [pack] covers it, and with no pack location
     * following is kept on (an area that covers a later fix is then switched to, see [AutoSwitch]).
     */
    private fun openArea(pack: RegionPack?, follow: Boolean) {
        // Choosing a real area is choosing to leave the made-up one.
        if (pack != null && mutable.value.preferences.let { it.demoMode || it.onlineMode }) {
            if (mutable.value.preferences.demoMode) areaBeforeDemo = null
            if (mutable.value.preferences.onlineMode) areaBeforeOnline = null
            updatePreferences(mutable.value.preferences.copy(demoMode = false, onlineMode = false))
        }
        calculation?.cancel()
        alignment.reset()
        yawTrim = 0.0
        lastSmoothedHeading = null
        val here = standingPoint(pack, mutable.value.let { if (follow) it.copy(followingGps = true) else it })
        // Asked to follow but nowhere to stand yet (no area, or no fix yet): following stays on for the next fix.
        val following = here != null || follow && mutable.value.followingGps && (pack == null || mutable.value.gpsFix == null)
        lastGpsPoint = here
        pack?.let(::rememberOpened)
        Telemetry.event("region_open", "region" to (pack?.id ?: "demo"))
        Telemetry.key("region", pack?.id ?: "none")
        mutable.update { it.copy(activePack = pack, point = here ?: pack?.viewpoint ?: DemoTerrain.VIEWPOINT,
            heading = pack?.headingDeg ?: 350.0, groundOverrideM = null, followingGps = following, followingCompass = false,
            gpsStatus = if (following) it.gpsStatus else null, gpsFresh = following && it.gpsFresh,
            cameraPose = null, compassStatus = null, message = null, labelTrim = 0.0, focusedPeakId = null, switchedFrom = null, spotName = null,
            farOffer = it.farOffer?.takeIf { offer -> offer.area.key == pack?.key }) }
        recalculate()
        viewModelScope.launch { runCatching { settings.selectRegion(pack?.key) } }
    }
    /** GPS moved the phone into another downloaded area: use it without leaving GPS or compass following. */
    private fun switchArea(pack: RegionPack, point: GeoPoint) {
        val previous = mutable.value.activePack
        calculation?.cancel()
        alignment.reset()
        yawTrim = 0.0
        lastGpsPoint = point
        rememberOpened(pack)
        Telemetry.event("region_auto_switch", "region" to pack.id)
        Telemetry.key("region", pack.id)
        mutable.update { it.copy(activePack = pack, point = point, groundOverrideM = null, cameraPose = null, labelTrim = 0.0,
            focusedPeakId = null, switchedFrom = previous ?: pack, farOffer = null) }
        recalculate()
        viewModelScope.launch { runCatching { settings.selectRegion(pack.key) } }
    }
    /** Undo an automatic switch: go back. Following continues only if the old area still covers the fix, so it does not switch again straight away. */
    fun undoAutoSwitch() { mutable.value.switchedFrom?.takeIf { it.key != mutable.value.activePack?.key }?.let(::selectRegion) ?: dismissAutoSwitch() }
    fun dismissAutoSwitch() { mutable.update { it.copy(switchedFrom = null) } }
    fun focus(peakId: String?) { mutable.update { it.copy(focusedPeakId = peakId) } }
    fun pan(degrees: Double) {
        mutable.update { it.copy(heading = Geography.wrap360(it.heading + degrees), followingCompass = false) }
    }
    fun setFov(value: Double) { mutable.update { it.copy(fov = value.coerceIn(35.0, 120.0)) } }
    fun zoomBy(factor: Float) {
        if (factor.isFinite() && factor > 0f) mutable.update { it.copy(fov = (it.fov / factor).coerceIn(35.0, 120.0)) }
    }
    fun toggleCompass() { alignment.reset(); lastSmoothedHeading = null; mutable.update { it.copy(followingCompass = !it.followingCompass, cameraPose = null, compassStatus = null) } }
    fun trimCompass(degrees: Double) {
        Telemetry.log("label nudge $degrees")
        alignment.reset()
        yawTrim = Geography.wrap180(yawTrim + degrees)
        lastSmoothedHeading = lastSmoothedHeading?.let { Geography.wrap360(it + degrees) }
        mutable.update { it.copy(labelTrim = yawTrim, heading = Geography.wrap360(it.heading + degrees), cameraPose = it.cameraPose?.let { p -> p.copy(heading = Geography.wrap360(p.heading + degrees)) }) }
    }
    fun resetTrim() {
        alignment.reset()
        val old = yawTrim; yawTrim = 0.0
        lastSmoothedHeading = lastSmoothedHeading?.let { Geography.wrap360(it - old) }
        mutable.update { it.copy(labelTrim = 0.0, heading = Geography.wrap360(it.heading - old), cameraPose = it.cameraPose?.let { p -> p.copy(heading = Geography.wrap360(p.heading - old)) }) }
    }
    fun pose(value: DevicePose) {
        if (!mutable.value.followingCompass) return
        if (!value.available) {
            alignment.reset()
            mutable.update { it.copy(followingCompass = false, cameraPose = null, compassStatus = value.message, poseReliable = false) }
            return
        }
        val input = mutable.value
        val ground = input.scene?.observer?.groundHeightM ?: 0.0
        val referencePoint = input.gpsFix?.point ?: input.point
        val key = Triple(referencePoint, (ground / 100).toInt(), currentTimeMillis() / 86_400_000)
        if (declinationKey != key) {
            declination = platform.magneticDeclination(referencePoint.latitude, referencePoint.longitude, ground, currentTimeMillis())
            declinationKey = key
        }
        val raw = Geography.wrap360(value.magneticHeading + (if (value.trueNorth || input.isDemo && input.gpsFix == null) 0.0 else declination) + yawTrim)
        val previous = lastSmoothedHeading
        val heading = if (previous == null) raw else Geography.wrap360(previous + Geography.wrap180(raw - previous) * 0.18)
        lastSmoothedHeading = heading
        // Lying flat, a phone reports 0° tilt; keep the last real tilt instead of easing through every angle to 0.
        mutable.update { it.copy(heading = heading, pitch = if (value.cameraUsable && value.pitch.isFinite()) it.pitch + (value.pitch - it.pitch) * 0.15 else it.pitch,
            compassStatus = value.message, poseReliable = value.reliable, compassSource = value.source,
            cameraPose = if (value.cameraUsable) CameraPose(raw, value.pitch, value.roll) else null) }
    }
    fun startCameraTracking() {
        alignment.reset()
        lastSmoothedHeading = null
        mutable.update { it.copy(followingCompass = true, cameraPose = null) }
    }
    /** Follow location from the next fix ("Use my location", or access just granted). */
    fun startGps() {
        if (mutable.value.isDemo) return  // demo mode never uses the real location
        alignment.reset()
        locationStart.spotChosen = false
        lastGpsPoint = null
        lastFixElapsedMs = null
        mutable.update { it.copy(followingGps = true, gpsFresh = false, gpsStatus = strings(Str.finding_your_location), locationBlocked = false, spotName = null) }
    }
    fun locationDenied() { alignment.reset(); mutable.update { it.copy(followingGps = false, locationBlocked = true) } }
    fun dismissLocationNotice() { mutable.update { it.copy(locationBlocked = false) } }
    /**
     * The app has loaded: follow location if access is granted. Only the first call per ViewModel acts, so a rebuilt
     * screen keeps the person's choice (a chosen spot, location off). True when access should be asked for.
     */
    fun startLocationAtLaunch(granted: Boolean): Boolean {
        val action = locationStart.launch(granted)
        act(action)
        return action == LocationStart.Action.ASK
    }
    /** Location access checked again on returning to the app, so a grant in system Settings is picked up. */
    fun locationChecked(granted: Boolean) {
        if (granted) dismissLocationNotice()
        act(locationStart.checked(granted, mutable.value.followingGps))
    }
    /** The answer to asking for location access. */
    fun locationAnswered(granted: Boolean) = act(locationStart.answered(granted, mutable.value.followingGps))
    private fun act(action: LocationStart.Action) {
        when (action) {
            LocationStart.Action.START -> startGps()
            LocationStart.Action.DENIED -> locationDenied()
            else -> Unit
        }
    }
    fun refreshFixAge() {
        val elapsed = lastFixElapsedMs ?: return
        val age = (monotonicMillis() - elapsed) / 1000
        if (age > 30) {
            alignment.reset()
            mutable.update { it.copy(gpsFresh = false, gpsStatus = strings(Str.location_is_out_of_date_updating)) }
        }
    }
    fun gps(status: LocationStatus) {
        if (!mutable.value.followingGps) return
        when (status) {
            is LocationStatus.Message -> {
                if (status.searching && keepsFix(mutable.value.gpsFresh, lastFixElapsedMs, monotonicMillis())) return
                alignment.reset(); Telemetry.log("location: ${status.text}"); mutable.update { it.copy(gpsFresh = false, gpsStatus = status.text) } }
            is LocationStatus.Fix -> {
                val fix = status.value
                if (fix.ageSeconds > 30) { alignment.reset(); mutable.update { it.copy(gpsFresh = false, gpsStatus = strings(Str.location_is_out_of_date_updating)) }; return }
                if (fix.accuracyM > 50) alignment.reset()
                gpsAccuracyM = fix.accuracyM.toDouble()
                lastFixElapsedMs = monotonicMillis() - fix.ageSeconds * 1000
                mutable.update { it.copy(gpsFix = fix, gpsFresh = true, gpsStatus = if (it.preferences.useFeet) strings(Str.location_accurate_to_ft, (fix.accuracyM * 3.28084).toInt()) else strings(Str.location_accurate_to_m , fix.accuracyM.toInt())) }
                // Look the place name up again only after moving about half a kilometre.
                val named = namedPoint
                if (named == null || Geography.distance(named, fix.point) >= 500.0) {
                    namedPoint = fix.point
                    namingJob?.cancel()
                    namingJob = viewModelScope.launch {
                        val name = platform.placeName(fix.point)
                        if (name == null) namedPoint = null  // offline: try again with the next fix
                        mutable.update { it.copy(placeName = name ?: it.placeName) }
                    }
                }
                if (mutable.value.isDemo) return // Keep fictional terrain at its fictional viewpoint.
                if (!mutable.value.isOnline) AutoSwitch.choose(fix.point, fix.accuracyM.toDouble(), mutable.value.activePack, mutable.value.packs)?.let { next ->
                    switchArea(next, fix.point); return
                }
                val previous = lastGpsPoint
                if (previous == null || Geography.distance(previous, fix.point) >= maxOf(if (mutable.value.isOnline) 100.0 else 30.0, gpsAccuracyM)) {
                    lastGpsPoint = fix.point
                    alignment.reset()  // the prediction was made from the previous position
                    mutable.update { it.copy(point = fix.point, groundOverrideM = null) }
                    recalculate()
                }
            }
        }
    }
    fun updatePreferences(requested: Preferences) {
        val old = mutable.value.preferences
        // Going online leaves Demo mode; Demo mode only covers online mode, which is back when it is switched off.
        val value = if (requested.onlineMode && !old.onlineMode) requested.copy(demoMode = false) else requested
        if (old.onlineMode != value.onlineMode) Telemetry.event("online_mode", "enabled" to value.onlineMode)
        if (old.demoMode != value.demoMode) Telemetry.event("demo_mode", "enabled" to value.demoMode)
        if (old.useFeet != value.useFeet) Telemetry.event("units", "imperial" to value.useFeet)
        if (old.simpleMode != value.simpleMode) Telemetry.event("mode", "simple" to value.simpleMode)
        // Simple mode has no way to undo a manual label nudge, so entering it drops the nudge.
        if (!old.simpleMode && value.simpleMode && yawTrim != 0.0) resetTrim()
        if (old.shareDiagnostics && !value.shareDiagnostics) Telemetry.event("diagnostics_off")  // last event before collection stops
        viewModelScope.launch { runCatching { settings.update(value) }.onFailure { e -> Telemetry.error("settings write", e); mutable.update { s -> s.copy(message = strings(Str.settings_write_failed)) } } }
    }
    fun clearMessage() { mutable.update { it.copy(message = null) } }
    private var toastCount = 0L
    private fun toast(text: String, done: Boolean = false) { mutable.update { it.copy(toast = Toast(text, ++toastCount, done)) } }
    /** Clears the toast [id] once it has been shown; a newer one stays. */
    fun clearToast(id: Long) { mutable.update { if (it.toast?.id == id) it.copy(toast = null) else it } }

    /** What [name]'s download is doing, in words: fetching, or putting together what came. */
    private fun progressText(name: String, value: InstallProgress): String = when (value.stage) {
        InstallStage.DOWNLOAD, InstallStage.REUSE_TERRAIN, InstallStage.CHECK_TERRAIN -> strings(Str.download_notification_title, name)
        InstallStage.PREPARE, InstallStage.SAVE, InstallStage.CHECK_FILES -> strings(Str.progress_prepare, name)
    }
    /** Whether a download is running here or in another window of this process. */
    private val downloadBusy: Boolean get() = importJob?.isCompleted == false || RunningDownloads.count > 0

    private fun beginWork(name: String): BackgroundWork = platform.beginBackgroundWork(
        BackgroundWorkText(strings(Str.download_notification_title, name), strings(Str.download_notification_channel)))

    /** Progress of [name]'s download, on screen and in the download notification. Never goes back, whichever file is looked at. */
    private fun showProgress(name: String, value: InstallProgress) {
        if (userCancelled) return
        val text = progressText(name, value)
        val shown = mutable.value
        val percent = value.fraction?.let { maxOf((it * 100).toInt(), shown.importPercent ?: 0) }
        if (text == shown.importing && percent == shown.importPercent) return
        mutable.update { it.copy(importing = text, importPercent = percent) }
        work?.update(if (percent == null) text else strings(Str.progress_percent, text, percent))
    }

    /**
     * Runs a user-started download as [importJob], with background protection ([BackgroundWork]) and [record] kept on
     * disk until it ends, so a kill mid-way is offered again on the next launch. [block] returns on success and throws on
     * failure, which [failed] reports. [shownAs] is its name inside a sentence. One that stops stays in the bar at the top with its reason and Resume, and what
     * already arrived is kept.
     */
    private fun startDownload(record: ActiveDownload, shownAs: String = record.name, failed: (Exception) -> Unit, block: suspend () -> Unit) {
        userCancelled = false
        retrying = null
        val handle = beginWork(shownAs)
        work = handle
        RunningDownloads.count++
        // Atomic start: the finally below always runs, so the count and the background protection are always released.
        importJob = viewModelScope.launch(start = CoroutineStart.ATOMIC) {
            try {
                mutable.update { it.copy(importing = strings(Str.download_notification_title, shownAs), importPercent = null, cancelling = false, message = null, interrupted = null, toast = null) }
                val toasts = toastCount
                withContext(Dispatchers.IO) { runCatching { activeRecord.write(record) }.onFailure { Telemetry.error("record download", it) } }
                block()
                withContext(Dispatchers.IO) { activeRecord.clear() }
                setPaused(record, false)
                // A note from the download itself (no peak names, or how far the view now reaches) says more than "ready".
                if (mutable.value.message == null && toastCount == toasts) toast(strings(Str.download_ready_toast, record.name), done = true)
            } catch (cancelled: CancellationException) {
                // Cancelled by the person: stop the transfers too. Cancelled because the screen closed for good: keep it for the next launch.
                if (userCancelled) withContext(NonCancellable) {
                    withContext(Dispatchers.IO) { downloader.stopQueued(); activeRecord.clear() }
                    setPaused(record, true)
                }
                throw cancelled
            } catch (error: Exception) {
                failed(error)
                val reason = when { handle.interrupted -> StopReason.BACKGROUND; error is IOException -> StopReason.CONNECTION; else -> StopReason.OTHER }
                Telemetry.event("download_interrupted", "when" to reason.name.lowercase())
                // Nothing goes on arriving behind a bar that says it stopped.
                if (!handle.interrupted) withContext(Dispatchers.IO) { downloader.stopQueued() }
                setPaused(record, true)
                mutable.update { it.copy(importing = null, importPercent = null, downloadingRegionId = null, interrupted = InterruptedDownload(record, reason)) }
                refreshDownloads()
            } finally {
                RunningDownloads.count--
                handle.finish()
                if (work === handle) work = null
            }
        }
    }

    /** Remembers whether [download], a catalogue area, stopped part-way: its row then offers Resume, and no other area's does. */
    private suspend fun setPaused(download: ActiveDownload, paused: Boolean) {
        if (download is ActiveDownload.Region) setPaused(download.id, download.withFar.takeIf { paused })
    }
    private suspend fun setPaused(id: String, withFar: Boolean?) {
        val before = mutable.value.pausedDownloads
        val now = if (withFar == null) before - id else before + (id to withFar)
        if (now == before) return
        mutable.update { it.copy(pausedDownloads = now) }
        withContext(Dispatchers.IO) { runCatching { pausedRecord.write(now) }.onFailure { Telemetry.error("record paused downloads", it) } }
    }

    /** At launch: a download recorded as running but not running in this process was cut short; offer it again. */
    private suspend fun offerInterruptedDownload(packs: List<RegionPack>) {
        if (RunningDownloads.count > 0) return
        val left = withContext(Dispatchers.IO) {
            // Working folders of an install the process died in; the transfers themselves stay resumable.
            platform.storageDir.resolve("preparing").deleteRecursively()
            activeRecord.read().also { if (it == null || it.isInstalled(packs)) activeRecord.clear() }
        }?.takeUnless { it.isInstalled(packs) } ?: return
        Telemetry.event("download_interrupted", "when" to "closed")
        setPaused(left, true)
        mutable.update { it.copy(interrupted = InterruptedDownload(left, StopReason.CLOSED)) }
    }

    /** At launch: files of downloads nobody can resume any more (a cancelled far view, say) only take up space. */
    private suspend fun clearLeftovers() {
        val state = mutable.value
        // Not while something may still want them: a download running, a far view to resume, or an area the catalogue doesn't list.
        if (RunningDownloads.count > 0 || state.interrupted?.download is ActiveDownload.FarView) return
        val paused = state.pausedDownloads.keys.map { id -> state.catalog.firstOrNull { it.id == id } ?: return }
        val wanted = paused.flatMapTo(HashSet()) { region -> region.tiles.map { it.url } } + state.interrupted?.download?.partialAddresses().orEmpty()
        val left = state.pendingDownloads.map { it.address }.filter { it !in wanted }
        if (left.isEmpty()) return
        withContext(Dispatchers.IO) { left.forEach { runCatching { downloader.discard(it) } } }
        Telemetry.log("cleared ${left.size} files of abandoned downloads")
        refreshDownloads()
    }

    /** Retry on the interrupted notice: start it again; finished transfers are reused and partial ones resume. */
    fun retryInterrupted() {
        val gone = mutable.value.interrupted ?: return
        if (downloadBusy) return
        mutable.update { it.copy(interrupted = null) }
        retrying = gone.download
        when (val download = gone.download) {
            is ActiveDownload.Region -> {
                val region = mutable.value.catalog.firstOrNull { it.id == download.id } ?: mutable.value.nearby?.takeIf { it.id == download.id }
                if (region != null) downloadRegion(region, download.withFar) else forgetInterrupted(download, strings(Str.download_retry_unavailable, download.name))
            }
            is ActiveDownload.Area -> downloadArea(download.area)
            is ActiveDownload.FarView -> {
                val area = mutable.value.packs.firstOrNull { it.key == download.areaKey }
                if (area == null) { forgetInterrupted(download, null); return }
                viewModelScope.launch {
                    val plan = runCatching { planFarView(area) }.getOrElse { if (it is CancellationException) throw it; null }
                    if (plan != null) extendView(plan) else forgetInterrupted(download, null)
                }
            }
        }
    }

    /** Closing the interrupted notice: the download is dropped, with the partial transfers only it could use. */
    fun dismissInterrupted() {
        val gone = mutable.value.interrupted ?: return
        mutable.update { it.copy(interrupted = null) }
        forgetInterrupted(gone.download, null)
    }

    private fun forgetInterrupted(download: ActiveDownload, message: String?) {
        if (message != null) mutable.update { it.copy(message = message) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (!downloadBusy) { activeRecord.clear(); downloader.stopQueued() }
                download.partialAddresses().forEach { address -> runCatching { downloader.discard(address) } }
            }
            refreshDownloads()
        }
    }

    /**
     * Transfers that were already here before this download began and that another paused area ([except] aside)
     * downloads too. Areas share 1° tiles, so finishing one must leave these in place: removing them would drop the
     * other area's paused download. Call on the IO dispatcher, before installing.
     */
    private fun sharedTransfers(except: String?, own: List<String>): (String) -> Boolean {
        // Retrying a download: the transfers it left paused itself are its own to clear.
        val paused = downloader.pending().mapTo(HashSet()) { it.address } - own.toSet()
        val others = mutable.value.let { state -> state.catalog.filter { it.id != except && it.id in state.pausedDownloads } }.flatMapTo(HashSet()) { region -> region.tiles.map { it.url } }
        return { address -> address in paused && address in others }
    }

    /** Downloads [region], then, [withFar], the distant mountains in view from it. One that was paused carries on as it was asked for. */
    fun downloadRegion(region: CatalogRegion, withFar: Boolean = mutable.value.pausedDownloads[region.id] == true) {
        if (downloadBusy) return
        val trusted = mutable.value.catalog.firstOrNull { it.id == region.id } ?: mutable.value.nearby?.takeIf { it.id == region.id } ?: return
        val record = ActiveDownload.Region(trusted.id, trusted.name, withFar)
        val from = mutable.value.gpsFix?.point
        startDownload(record, failed = { error ->
            Telemetry.event("region_download_failed", "region" to trusted.id, "reason" to error::class.simpleName)
            // Network drops and full storage are normal on the trail; only unexpected failures become non-fatal reports.
            if (error !is IOException) Telemetry.error("download ${trusted.id}", error)
        }) {
            mutable.update { it.copy(downloadingRegionId = trusted.id) }
            Telemetry.event("region_download_start", "region" to trusted.id, "size_mb" to trusted.downloadBytes / 1_048_576)
            val pack = withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                // This area's own tiles are installed with it (another area that shares one reuses the installed copy), so its
                // leftovers are always cleared; only other areas' paused transfers are kept.
                val keep = sharedTransfers(trusted.id, trusted.tiles.map { it.url })
                CatalogInstaller(platform.storageDir.resolve("preparing"), store, downloader, ::catalogAsset).install(trusted, { context.ensureActive() }, keep) { progress -> showProgress(trusted.name, progress) }
            }
            Telemetry.event("region_download_complete", "region" to trusted.id)
            mutable.update { it.copy(packs = (it.packs + pack).sortedBy { p -> p.name }, importing = null, importPercent = null, downloadingRegionId = null) }
            refreshDownloads()
            openDownloaded(pack)
        }
        if (withFar) thenExtend(trusted.id, trusted.name) { pack -> trusted.trek?.let { planTrekFarView(pack, it) } ?: planFarView(pack, from) }
    }
    private var nearbyJob: Job? = null
    fun downloadArea(area: DownloadArea) {
        if (downloadBusy) return
        val record = ActiveDownload.Area(area)
        startDownload(record, failed = { if (it !is IOException) Telemetry.error("download area", it) }) {
            val result = withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                val keep = sharedTransfers(null, area.tiles.map(DownloadArea::tileUrl))
                AreaInstaller(platform.storageDir.resolve("preparing"), store, downloader)
                    .install(area, { context.ensureActive() }, keep) { progress -> showProgress(area.name, progress) }
            }
            val pack = result.pack
            mutable.update { it.copy(packs = (it.packs + pack).sortedBy { p -> p.name }, importing = null, importPercent = null) }
            refreshDownloads()
            openDownloaded(pack)
            val empty = withContext(Dispatchers.IO) { store.peaks(pack).isEmpty() }
            if (!result.peakNamesAvailable) mutable.update { it.copy(message = strings(Str.area_names_unavailable)) }
            else if (empty) mutable.update { it.copy(message = strings(Str.area_no_named_peaks)) }
        }
    }
    /** The bundled world list of major summits ([WorldPeaks]); null if it can't be read, and then only the packs' own lists name peaks. */
    private val worldPeaks: WorldPeaks? by lazy {
        runCatching { WorldPeaks.load(platform::openAsset) }.onFailure { Telemetry.error("world peaks", it) }.getOrNull()
    }
    /** The bundled worldwide relief table ([Relief]); null if it can't be read, and then far views fall back to a ring. */
    private val relief: Relief? by lazy {
        runCatching { Relief.load(platform::openAsset) }.onFailure { Telemetry.error("relief table", it) }.getOrNull()
    }

    /**
     * Distant tiles that may be seen from [from] (or, when [area] can't be stood in there, from its viewpoint) and that no
     * installed pack holds; null when nothing is missing. Works from the downloaded terrain around the spot and the
     * bundled relief table (see [ViewReach]); without the table, or without ground at the spot, every tile of a ring.
     */
    suspend fun planFarView(area: RegionPack, from: GeoPoint? = null): FarViewPlan? {
        val input = mutable.value
        val point = from?.takeIf { area.canStand(it) } ?: area.viewpoint
        return withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            val reach = relief?.let { table ->
                try {
                    store.viewTerrain(area, point, input.packs) { context.ensureActive() }.terrain.use { terrain ->
                        val ground = (terrain.sample(point) as? TerrainSample.Valid)?.heightM ?: return@use null
                        val started = monotonicMillis()
                        ViewReach.visibleTiles(point, ground + input.preferences.phoneHeightM, terrain, table) { context.ensureActive() }
                            .also { Telemetry.log("view reach ${(it.reachM / 1000).toInt()} km, ${it.tiles.size} tiles in ${monotonicMillis() - started} ms") }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { Telemetry.error("plan far view", error); null }
            }
            FarView.plan(area, input.packs, input.catalog, reach)
        }
    }

    /** Curated areas tried this session for OpenStreetMap names ([addPeakNames]). */
    private val namesTried = mutableSetOf<String>()
    /**
     * Curated areas list peaks from GeoNames, which knows few summits in ranges like the Himalaya (around Kedarnath it
     * names Kedarnath alone; OpenStreetMap names Kedarnath Dome, Kharchakund, Bhartekunta and dozens more). Once per
     * area, fetch OpenStreetMap's named peaks for it and save them beside it (RegionStore.saveExtraPeaks), retrying a
     * busy public service a couple of times; then the view is worked out again with the new names. Offline, or when the
     * service never answers, it is tried again the next time the app starts. Far views and the user's own areas fetch
     * their names while downloading; they are tried here too, for every far view the view uses, only when that found
     * none (the service was busy then).
     */
    private fun addPeakNames(pack: RegionPack, borrowed: List<RegionPack> = emptyList()) {
        if (mutable.value.isDemo) return
        borrowed.filter { it.kind == PackKind.FAR }.forEach { addPeakNames(it) }
        val curated = pack.kind == PackKind.AREA && !pack.id.startsWith("custom-")
        if (!namesTried.add(pack.key)) return
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                if (store.hasExtraPeaks(pack) || !curated && runCatching { store.peaks(pack).isNotEmpty() }.getOrDefault(true)) return@withContext false
                val context = currentCoroutineContext()
                // A far view spans hundreds of kilometres: the whole of its terrain, with more time for the service.
                val box = if (pack.kind == PackKind.FAR) pack.bounds else DownloadArea.searchAround(pack.observerBounds, pack.radiusM)
                val timeoutS = if (pack.kind == PackKind.FAR) 90 else 25
                val installer = AreaInstaller(platform.storageDir.resolve("preparing"), store, downloader)
                for (wait in listOf(0L, 30_000L, 120_000L)) {
                    delay(wait)
                    val (peaks, answered) = try { installer.namedPeaks(box, timeoutS) { context.ensureActive() } }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { Telemetry.error("peak names ${pack.id}", error); continue }
                    if (!answered) continue
                    // The area may have been deleted while the service took its time, or the phone may be full.
                    if (!pack.directory.isDirectory) { Telemetry.log("peak names came after ${pack.id} was deleted"); return@withContext false }
                    try { store.saveExtraPeaks(pack, peaks.toString()); cachePeaks(pack, again = true) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { if (pack.directory.isDirectory) Telemetry.error("save peak names ${pack.id}", error); return@withContext false }
                    Telemetry.log("added ${peaks.size} OpenStreetMap peak names to ${pack.id}")
                    return@withContext true
                }
                false
            }
            if (added && mutable.value.activePack != null) recalculate()
        }
    }

    private var farOfferJob: Job? = null
    /** Where the last offer was worked out: the area, the installed packs then, and the spot. */
    private var farOfferFrom: Triple<String, Set<String>, GeoPoint>? = null
    /**
     * Offer distant terrain on Home once a view is ready, unless it was dismissed for [pack]. Worked out again only after
     * moving a kilometre or installing or deleting something, since it traces sight lines out to the horizon.
     */
    private fun offerFarView(pack: RegionPack, point: GeoPoint) {
        val input = mutable.value
        // Offered in both modes: wherever mountains beyond the area may be in view, Home says so.
        if (pack.kind != PackKind.AREA || input.isDemo) { mutable.update { it.copy(farOffer = null) }; return }
        val seen = input.hintsSeen ?: return
        val snoozed = farSnoozed[pack.key]
        if (Hint.farView(pack.key) in seen || snoozed != null && Geography.distance(snoozed, point) < FAR_SNOOZE_M) {
            mutable.update { it.copy(farOffer = null) }; return
        }
        val packs = input.packs.map { it.key }.toSet()
        val last = farOfferFrom
        if (last != null && last.first == pack.key && last.second == packs && Geography.distance(last.third, point) < 1_000.0) return
        farOfferFrom = Triple(pack.key, packs, point)
        farOfferJob?.cancel()
        farOfferJob = viewModelScope.launch {
            val plan = runCatching { planFarView(pack, point) }.getOrElse { if (it is CancellationException) throw it; null }
            if (mutable.value.activePack?.key == pack.key) mutable.update { it.copy(farOffer = plan) }
        }
    }
    /** Where the Home offer was last closed this session, per area: it stays away until you are [FAR_SNOOZE_M] from there. */
    private val farSnoozed = mutableMapOf<String, GeoPoint>()
    /**
     * Closing the Home offer: not for this spot (it comes back [FAR_SNOOZE_M] away, or next time the app starts), and
     * after the third time not again for this area. "See farther" in Home's menu and Extend view distance still work.
     */
    fun dismissFarOffer() {
        val offer = mutable.value.farOffer ?: return
        mutable.update { it.copy(farOffer = null) }
        val key = offer.area.key
        farSnoozed[key] = mutable.value.point
        val seen = mutable.value.hintsSeen.orEmpty()
        val times = (1 until FAR_DISMISSALS).count { Hint.farViewClosed(key, it) in seen }
        markHintSeen(if (times + 1 >= FAR_DISMISSALS) Hint.farView(key) else Hint.farViewClosed(key, times + 1))
    }
    /**
     * "See farther" in Home's menu: works out the distant terrain that may be in view from here now, whatever was closed
     * before, and shows the offer, or says there is nothing more to add.
     */
    fun seeFarther() {
        val input = mutable.value
        val pack = input.activePack?.takeIf { it.kind == PackKind.AREA } ?: return
        if (input.isDemo || downloadBusy) return
        farOfferJob?.cancel()
        farOfferJob = viewModelScope.launch {
            val plan = runCatching { planFarView(pack, input.point) }.getOrElse { if (it is CancellationException) throw it; null }
            if (mutable.value.activePack?.key != pack.key) return@launch
            farSnoozed.remove(pack.key)
            mutable.update { if (plan != null) it.copy(farOffer = plan) else it.copy(message = strings(Str.far_view_nothing_more)) }
        }
    }
    /** "Extend view distance": a separate far-view pack that the active area's view borrows terrain and peaks from. */
    fun extendView(plan: FarViewPlan) {
        if (downloadBusy) return
        val name = strings(Str.far_download_inline)
        startDownload(ActiveDownload.FarView(plan.area.key, strings(Str.far_download)), name, failed = { error ->
            Telemetry.event("far_view_failed", "reason" to error::class.simpleName)
            if (error !is IOException) Telemetry.error("far view", error)
        }) {
            Telemetry.event("far_view_start", "tiles" to plan.tiles.size)
            val result = withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                AreaInstaller(platform.storageDir.resolve("preparing"), store, downloader)
                    .installFarView(plan, { context.ensureActive() }) { progress -> showProgress(name, progress) }
            }
            Telemetry.event("far_view_complete", "tiles" to plan.tiles.size)
            mutable.update { it.copy(packs = (it.packs + result.pack).sortedBy { p -> p.name }, importing = null, importPercent = null, farOffer = null,
                message = if (result.peakNamesAvailable) null else strings(Str.far_view_names_unavailable)) }
            if (result.peakNamesAvailable) toast(strings(Str.far_view_ready, wholeDistance(plan.reachM, mutable.value, strings)), done = true)
            refreshDownloads()
            if (mutable.value.activePack != null) recalculate()
        }
    }
    /** How a coverage-map selection would install: a new area, or a far view of the active one (see [Coverage.plan]). */
    fun coverageChoice(selection: Set<TileCell>, areaName: String): CoverageChoice = mutable.value.let { input ->
        Coverage.plan(selection, input.activePack, input.catalog, input.gpsFix?.point, areaName)
    }
    /** Plan an around-me download for the current position (cheap; reads bundled peak snapshots only). */
    fun planNearby() {
        val input = mutable.value
        val fix = input.gpsFix ?: return
        val point = fix.point
        if (input.catalog.isEmpty()) return
        nearbyJob?.cancel()
        nearbyJob = viewModelScope.launch {
            val (plan, recommendation) = withContext(Dispatchers.IO) {
                val plan = runCatching { Vicinity.plan(point, input.catalog, { catalogAsset(it).use { r -> r.readUtf8() } }, input.placeName) }
                    .onFailure { Telemetry.error("plan nearby", it) }.getOrNull()
                // The relief table loads lazily here, off the main thread, as for far views.
                val peaks = plan?.let { Vicinity.generatedAsset("${it.assetDirectory}/peaks.json") }
                    ?.let { runCatching { parseJsonArray(it.decodeToString()).size }.getOrNull() }
                // A good GPS altitude beats the relief table's valley floor for where the eye is.
                val ground = fix.seaLevelAltitudeM?.takeIf { fix.verticalAccuracyM?.let { a -> a <= 30f } == true }
                val context = currentCoroutineContext()
                val started = monotonicMillis()
                plan to runCatching {
                    AreaRecommendation.recommend(point, input.catalog, relief, plan, peaks, ground, input.preferences.phoneHeightM) { context.ensureActive() }
                }.onFailure { if (it is CancellationException) throw it; Telemetry.error("recommend area", it) }.getOrNull()
                    .also { Telemetry.log("area recommendation ${it?.let { r -> r::class.simpleName }} in ${monotonicMillis() - started} ms") }
            }
            mutable.update { it.copy(nearby = plan, recommendation = recommendation) }
        }
    }
    /**
     * "Download this view" (AreaRecommendation.Result.DistantView): the area around you, then, once it is installed, the
     * distant terrain in view, planned again from the downloaded ground (see [planFarView]) and installed as a far view.
     */
    fun downloadView(view: AreaRecommendation.Result.DistantView) {
        if (downloadBusy) return
        downloadRegion(view.plan, withFar = true)
    }
    /**
     * After the area download now running, its far view, planned by [plan] from the installed area. The background
     * protection is held across both, so the second part can start while the app is out of sight.
     */
    private fun thenExtend(id: String, name: String, plan: suspend (RegionPack) -> FarViewPlan?) {
        val job = importJob?.takeIf { it.isActive } ?: return
        val hold = beginWork(name)
        viewModelScope.launch(start = CoroutineStart.ATOMIC) {
            try {
                job.join()
                val pack = mutable.value.packs.lastOrNull { it.id == id && it.kind == PackKind.AREA } ?: return@launch
                val far = runCatching { plan(pack) }.getOrElse { if (it is CancellationException) throw it; null }
                // The estimate shown before the download uses the coarse world relief table only; traced over the
                // downloaded ground, nearer ridges often hide everything farther. Say so instead of skipping in silence.
                if (far == null) { mutable.update { it.copy(message = strings(Str.far_view_not_needed, pack.name)) }; return@launch }
                extendView(far)
                importJob?.join()
            } finally { hold.finish() }
        }
    }
    /**
     * The distant terrain a trek's stops may show (see [TrekPlanner.farEstimate]), from the bundled relief table alone so
     * it can be shown before anything is downloaded. Null when the table can't be read or nothing distant is missing.
     */
    suspend fun trekFarEstimate(region: CatalogRegion): TrekPlanner.FarEstimate? {
        val input = mutable.value
        return withContext(Dispatchers.IO) {
            val table = relief ?: return@withContext null
            val context = currentCoroutineContext()
            val started = monotonicMillis()
            runCatching { TrekPlanner.farEstimate(region, input.packs, table, input.preferences.phoneHeightM) { context.ensureActive() } }
                .onFailure { if (it is CancellationException) throw it; Telemetry.error("trek far estimate", it) }.getOrNull()
                .also { Telemetry.log("trek far estimate ${region.id} ${it?.tiles?.size} tiles in ${monotonicMillis() - started} ms") }
        }
    }

    /**
     * Distant tiles seen from any stop of [trek] that no installed pack holds, planned like [planFarView] from the
     * downloaded ground at each stop the trek area can be stood at; null when nothing is missing.
     */
    private suspend fun planTrekFarView(area: RegionPack, trek: Trek): FarViewPlan? {
        val input = mutable.value
        return withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            val table = relief
            val reach = table?.let {
                try {
                    TrekPlanner.merge(trek.stops.filter { area.canStand(it.point) }.mapNotNull { stop ->
                        store.viewTerrain(area, stop.point, input.packs) { context.ensureActive() }.terrain.use { terrain ->
                            val ground = (terrain.sample(stop.point) as? TerrainSample.Valid)?.heightM ?: return@use null
                            ViewReach.visibleTiles(stop.point, ground + input.preferences.phoneHeightM, terrain, table) { context.ensureActive() }
                        }
                    }).takeIf { r -> r.tiles.isNotEmpty() }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { Telemetry.error("plan trek far view", error); null }
            }
            FarView.plan(area, input.packs, input.catalog, reach)
        }
    }

    /**
     * Download a trek from anywhere: the area along its route, then, if [withFar], the distant terrain seen from its
     * stops as a far view of it (planned again from the downloaded ground, see [planTrekFarView]).
     */
    fun downloadTrek(region: CatalogRegion, withFar: Boolean) {
        if (region.trek == null) return
        if (downloadBusy) return
        Telemetry.event("trek_download_start", "region" to region.id, "far" to withFar)
        downloadRegion(region, withFar)
    }
    fun cancelImport() {
        val job = importJob ?: return
        userCancelled = true
        mutable.update { it.copy(importing = strings(Str.cancelling), importPercent = null, cancelling = true) }
        job.invokeOnCompletion {
            mutable.update { it.copy(importing = null, cancelling = false, downloadingRegionId = null) }
            viewModelScope.launch { refreshDownloads() }
        }
        job.cancel()
    }
    /**
     * Delete [pack]. With [withFarViews] (Simple mode, which lists only areas), the far views that extend it go too, since
     * there is no other way to see or delete them there.
     */
    fun deleteRegion(pack: RegionPack, withFarViews: Boolean = false) {
        if (withFarViews && pack.kind == PackKind.AREA) mutable.value.packs
            .filter { it.kind == PackKind.FAR && it.extends == pack.id }
            .forEach { deleteRegion(it) }
        Telemetry.event("region_delete", "region" to pack.id)
        // Deleting the open area: the area the phone stands in if there is one, so location keeps working.
        if (mutable.value.activePack?.key == pack.key) mutable.value.let { input ->
            val next = areaAfterDelete(pack, input.packs, input.gpsFix, input.followingGps, recentAreas)
            openArea(next.pack, next.follow)
        }
        recentAreas.remove(pack.key)
        namesTried -= pack.key  // downloaded again, its names are asked for again
        if (areaBeforeDemo?.key == pack.key) areaBeforeDemo = null
        if (areaBeforeOnline?.key == pack.key) areaBeforeOnline = null
        // Deleting a far view is a clear "not now": don't offer it straight back on Home.
        if (pack.kind == PackKind.FAR) mutable.value.packs.filter { it.kind == PackKind.AREA && it.id == pack.extends }
            .forEach { markHintSeen(Hint.farView(it.key)) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    store.delete(pack)
                    database.peaks().remove(pack.key)
                }
                mutable.update { it.copy(packs = it.packs.filterNot { p -> p.key == pack.key }) }
                // A neighbour or far-view pack may have lent the current view its terrain.
                if (pack.key in viewKeys && mutable.value.activePack != null) recalculate()
            } catch (error: Exception) { Telemetry.error("delete ${pack.id}", error); mutable.update { it.copy(message = strings(Str.region_delete_failed)) } }
        }
    }
    suspend fun attribution(pack: RegionPack): String = withContext(Dispatchers.IO) { store.attribution(pack).trimEnd() + "\n\n" + strings(Str.world_peaks_credit) }
    private suspend fun refreshDownloads() {
        val pending = withContext(Dispatchers.IO) { downloader.pending() }
        mutable.update { it.copy(pendingDownloads = pending) }
    }
    fun discardDownload(region: CatalogRegion) {
        if (downloadBusy) return
        importJob = viewModelScope.launch {
            mutable.update { it.copy(importing = strings(Str.removing_paused_download)) }
            try {
                // A tile another paused area shares stays for that one.
                val shared = mutable.value.let { state -> state.catalog.filter { it.id != region.id && it.id in state.pausedDownloads } }.flatMapTo(HashSet()) { other -> other.tiles.map { it.url } }
                withContext(Dispatchers.IO) { region.tiles.filter { it.url !in shared }.forEach { downloader.discard(it.url) } }
                setPaused(region.id, null)
                mutable.update { state -> state.copy(interrupted = state.interrupted?.takeUnless { (it.download as? ActiveDownload.Region)?.id == region.id }) }
                refreshDownloads()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Telemetry.error("discard ${region.id}", error); mutable.update { it.copy(message = strings(Str.download_discard_failed)) } }
            finally { mutable.update { it.copy(importing = null) } }
        }
    }
}

/**
 * Opening [pack] while the phone's location is followed and stands inside it keeps following: the view is from the
 * current fix (returned), so downloading or switching to the area you are in never turns location off. Otherwise null:
 * the pack's own viewpoint is used and location following stops.
 */
internal fun standingPoint(pack: RegionPack?, state: PanoramaState): GeoPoint? =
    state.gpsFix?.point?.takeIf { pack != null && state.followingGps && pack.canStand(it) }

/**
 * Whether the real location comes back when Demo mode ends: it does when Demo mode was switched off, and not when it was
 * left for somewhere else, a chosen spot (a map link's) or an area opened from it that doesn't hold the last fix.
 */
internal fun PanoramaState.followAfterDemo(areaRestored: Boolean, spotChosen: Boolean): Boolean =
    !spotChosen && (areaRestored || activePack == null || gpsFix?.point?.let(activePack::canStand) == true)

/** The camera screen and the matcher must refer to a current, tracked observer and pose. */
internal fun PanoramaState.alignmentBlocker(hfovDeg: Double?): AlignmentProblem? = when {
    activePack == null -> AlignmentProblem.NO_TERRAIN
    hfovDeg == null || hfovDeg !in 20.0..120.0 -> AlignmentProblem.NO_CAMERA
    !followingGps || !gpsFresh || gpsFix == null || gpsFix.accuracyM > 50 -> AlignmentProblem.ROUGH_LOCATION
    !followingCompass || cameraPose == null -> AlignmentProblem.HOLD_UPRIGHT
    !activePack.canStand(point) -> AlignmentProblem.NO_TERRAIN
    else -> null
}

/** How far from where Home's offer of distant terrain was closed it stays away (PanoramaViewModel.dismissFarOffer). */
private const val FAR_SNOOZE_M = 5_000.0
/** After this many closes Home no longer offers distant terrain for that area on its own. */
private const val FAR_DISMISSALS = 3
