package com.harsh.peakbud.feature.photo

import androidx.compose.ui.graphics.ImageBitmap
import com.harsh.peakbud.core.alignment.BoundaryPoint
import com.harsh.peakbud.core.alignment.TerrainSkyline
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.HorizonSample
import com.harsh.peakbud.core.model.MountainScene
import com.harsh.peakbud.core.photo.PhotoAim
import com.harsh.peakbud.core.photo.PhotoAligner
import com.harsh.peakbud.core.photo.PhotoFacts
import com.harsh.peakbud.core.projection.CameraLens
import com.harsh.peakbud.core.projection.CameraPose
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.data.online.OnlineUnavailableException
import com.harsh.peakbud.data.online.OnlineView
import com.harsh.peakbud.feature.camera.foregroundCovered
import com.harsh.peakbud.platform.PhotoPlaceAccess
import com.harsh.peakbud.platform.PickedPhoto
import com.harsh.peakbud.platform.argbPixels
import com.harsh.peakbud.platform.localEpochMs
import com.harsh.peakbud.platform.monotonicMillis
import com.harsh.peakbud.telemetry.Telemetry
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okio.IOException

/** Where the names' first position came from, which the screen says so people know how far to trust it. */
enum class AimSource {
    /** The photo's skyline fits the terrain's in one place. */
    SKYLINE,
    /** The direction saved in the photo: usually a few degrees off. */
    DIRECTION,
    /** The photo doesn't say: facing the biggest group of peaks. */
    GUESS,
    /** Lined up by hand. */
    HAND,
}

enum class PhotoStep { OPENING, UNREADABLE, NEEDS_SPOT, /** Neither downloaded nor reachable. */ OFFLINE, WORKING, READY, FAILED }

/** One photo being labelled. Held in memory only: neither the photo nor where it was taken is stored or logged. */
data class PhotoLabelState(
    val step: PhotoStep = PhotoStep.OPENING,
    val photo: ImageBitmap? = null,
    val facts: PhotoFacts? = null,
    /** The photo came without a place, and the system may have taken it out: it can be asked for. */
    val placeHidden: Boolean = false,
    /** What was answered when it was asked for; null before that. */
    val placeAccess: PhotoPlaceAccess? = null,
    /** Where the photo was taken: from the photo, or chosen by hand. */
    val point: GeoPoint? = null,
    /** The view from that place is looked up on the internet; else it comes from a downloaded area. */
    val online: Boolean = false,
    /** What the place is called, once known. */
    val placeName: String? = null,
    val scene: MountainScene? = null,
    /** Peak names may still be on their way, or not have come, when they are fetched online. */
    val names: OnlineView.Names = OnlineView.Names.LOADED,
    val aim: PhotoAim? = null,
    val source: AimSource = AimSource.GUESS,
    /** Where the names were put before a hand moved them; [fit] beats it once found. */
    val first: Pair<PhotoAim, AimSource>? = null,
    val fit: SkylineFit? = null,
    /** Summits the photo shows something nearer in front of (only known after a skyline fit). */
    val covered: Set<String> = emptySet(),
    /** Names taken off by hand, the latest last: a house or tree the terrain knows nothing about can stand in front of a summit. */
    val removed: Set<String> = emptySet(),
) {
    val hidden: Set<String> get() = covered + removed

    /** The names back where the skyline fit, or else the first guess, puts them. */
    internal fun placed(): PhotoLabelState = when {
        fit != null -> copy(aim = fit.aim, source = AimSource.SKYLINE, covered = scene?.let(fit::covered).orEmpty())
        first != null -> copy(aim = first.first, source = first.second, covered = emptySet())
        else -> this
    }
}

/** The photo's outline [points] lined up with the terrain's [skyline]. Kept, so names that arrive later are checked against it too. */
class SkylineFit(val aim: PhotoAim, private val points: List<BoundaryPoint>, private val lens: CameraLens, private val skyline: TerrainSkyline) {
    /** The summits of [scene] that something in the photo stands in front of. */
    fun covered(scene: MountainScene): Set<String> = foregroundCovered(points, lens, aim.pose, skyline, scene.peaks)
}

/**
 * What can be seen from where a photo was taken. [areaName] is the downloaded area it was read from, if that says where
 * it is. [final]: its terrain is all there; only names may still come.
 */
class PhotoView(val scene: MountainScene, val areaName: String? = null, val final: Boolean = true,
                /** The far skyline from the same spot, as the live camera's matcher uses; null when there is none. */
                val skyline: (heading: Double, halfWidthDeg: Double, checkpoint: () -> Unit) -> List<HorizonSample>?)

/** What labelling needs from the app: the view from anywhere, and magnetic north. */
interface PhotoTerrain {
    /**
     * Works out the view from [point], handing [show] each better version of it, and [naming] how its peak names are
     * coming along; [again] when one is on screen and only what was missing is wanted. [ground] may lift the viewpoint off the terrain height it is given. Throws
     * [OnlineUnavailableException] when the place is neither on the phone nor reachable.
     */
    suspend fun view(point: GeoPoint, again: Boolean, ground: (Double) -> Double?, naming: (OnlineView.Names) -> Unit, show: suspend (PhotoView) -> Unit)
    fun declination(point: GeoPoint, altitudeM: Double, epochMs: Long): Double
    /** Whether [view] from [point] would ask the internet. */
    fun online(point: GeoPoint): Boolean = false
    /** A short name for [point], looked up online; null when there is none. */
    suspend fun placeName(point: GeoPoint): String? = null
}

/** Puts peak names on a photo already on the phone: read it, find its view, line the names up, then leave the rest to the hand. */
class PhotoLabeler(private val scope: CoroutineScope, private val terrain: PhotoTerrain) {
    private val mutable = MutableStateFlow<PhotoLabelState?>(null)
    /** Null while no photo is open. */
    val state: StateFlow<PhotoLabelState?> = mutable.asStateFlow()
    private var job: Job? = null
    private var source: (suspend () -> PickedPhoto?)? = null

    fun open(load: suspend () -> PickedPhoto?) {
        job?.cancel()
        source = load
        mutable.value = PhotoLabelState()
        job = scope.launch {
            val picked = withContext(Dispatchers.IO) { load() }
            if (picked == null) { mutable.value = PhotoLabelState(PhotoStep.UNREADABLE); return@launch }
            val facts = PhotoFacts.from(picked.tags)
            // Which tags photos carry, never what they say.
            Telemetry.event("photo_label_open", "location" to (facts.point != null).toString(), "direction" to (facts.direction != null).toString(),
                "lens" to (facts.focal35Mm != null).toString())
            mutable.value = PhotoLabelState(PhotoStep.WORKING, picked.image, facts, placeHidden = picked.placeHidden && facts.point == null, point = facts.point)
            work()
        }
    }

    fun close() { job?.cancel(); source = null; mutable.value = null }

    /** Whether photo places may be read was answered: read the same photo again if so, else say it was refused. */
    fun placeAccess(answer: PhotoPlaceAccess) {
        val load = source
        if (answer != PhotoPlaceAccess.ALLOWED) mutable.update { it?.copy(placeAccess = answer) }
        // Allowed later in the system's settings, a place chosen by hand meanwhile stays.
        else if (load != null && mutable.value?.placeHidden == true && mutable.value?.point == null) open(load)
    }

    /** The photo was taken at [point] (it doesn't say, or says wrong). */
    fun place(point: GeoPoint) {
        if (mutable.value?.photo == null) return
        mutable.update { it?.copy(point = point, placeName = null, scene = null, aim = null, first = null, fit = null, covered = emptySet(), removed = emptySet(),
            source = AimSource.GUESS, names = OnlineView.Names.LOADED, step = PhotoStep.WORKING) }
        restart()
    }

    /** Ask again for a view, or for names, that couldn't be loaded; what is on screen stays as it was lined up. */
    fun retry() = restart()

    fun adjust(change: (PhotoAim) -> PhotoAim) = mutable.update { s ->
        // Hidden summits were judged from the fitted position, so they come back once the names are moved.
        s?.aim?.let { s.copy(aim = change(it), source = AimSource.HAND, covered = emptySet()) } ?: s
    }

    /** Puts the names back where they were before they were moved by hand. */
    fun reset() = mutable.update { it?.placed() }

    fun remove(peakId: String) = mutable.update { it?.copy(removed = it.removed + peakId) }
    /** Brings back the name removed last. */
    fun undoRemove() = mutable.update { s -> s?.removed?.lastOrNull()?.let { s.copy(removed = s.removed - it) } ?: s }

    private fun restart() { job?.cancel(); job = scope.launch { work() } }

    private suspend fun work() {
        val start = mutable.value ?: return
        val photo = start.photo ?: return; val facts = start.facts ?: return
        val point = start.point ?: run { mutable.update { it?.copy(step = PhotoStep.NEEDS_SPOT) }; return }
        val again = start.scene != null
        val online = terrain.online(point)
        mutable.update { it?.copy(online = online, step = if (it.scene == null) PhotoStep.WORKING else it.step) }
        val load = currentCoroutineContext()
        /** Changes the photo's state, unless another photo or place has taken over since. */
        fun publish(change: (PhotoLabelState) -> PhotoLabelState) = mutable.update { if (it == null || !load.isActive || it.photo !== photo) it else change(it) }
        try {
            val began = monotonicMillis()
            val focal = facts.focal35Mm ?: PhotoAim.DEFAULT_FOCAL
            val width = photo.width.toDouble(); val height = photo.height.toDouble()
            val hfov = PhotoAim.lensFor(focal, width, height).fieldOfView(photo.width, photo.height).first
            coroutineScope {
                if (online && start.placeName == null) launch {
                    val name = try { terrain.placeName(point) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                    if (name != null) publish { it.copy(placeName = name) }
                }
                var fitting: Job? = null
                terrain.view(point, again, facts::raisedGroundM, naming = { names -> publish { it.copy(names = names) } }) { latest ->
                    val scene = latest.scene
                    val heading = facts.direction?.let { facts.trueHeading(terrain.declination(point, scene.observer.heightM, epochMs(facts) ?: 0L)) }
                    val first = firstAim(scene, heading, hfov, focal, width, height)
                    val from = if (heading != null) AimSource.DIRECTION else AimSource.GUESS
                    // Names go up at once. A better version of the view may place them better, unless they are lined up already;
                    // names that were missing before don't move the ones on screen.
                    publish { s ->
                        val stays = again && s.first != null && s.scene?.peaks?.isNotEmpty() == true
                        val next = s.copy(step = PhotoStep.READY, scene = scene, placeName = latest.areaName ?: s.placeName, first = if (stays) s.first else first to from)
                        if (s.aim != null && s.source == AimSource.HAND) next else next.placed()
                    }
                    // The outline needs the terrain alone, so it doesn't wait for names that may take long or never come.
                    // Without the lens its size means nothing, and a wrong fit would look sure of itself.
                    if (latest.final && facts.focal35Mm != null && fitting == null && mutable.value?.fit == null) fitting = launch {
                        val fitted = try { withContext(Dispatchers.IO) { fit(photo, latest, facts.focal35Mm, heading, hfov) } }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (error: Exception) { Telemetry.error("fit photo", error); null }
                        Telemetry.event("photo_label_fit", "found" to (fitted != null).toString(), "direction" to (heading != null).toString())
                        Telemetry.log("photo labelled in ${monotonicMillis() - began} ms, ${if (online) "online" else "downloaded"}")
                        if (fitted != null) publish { s -> s.copy(fit = fitted).let { if (s.source == AimSource.HAND) it else it.placed() } }
                    }
                }
                check(mutable.value?.scene != null) { "No view from the photo's place" }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            if (error !is IOException) Telemetry.error("label photo", error)
            val step = if (error is OnlineUnavailableException) PhotoStep.OFFLINE else PhotoStep.FAILED
            publish { it.copy(step = if (it.scene != null) PhotoStep.READY else step,
                names = if (it.names != OnlineView.Names.LOADING) it.names
                    else if (it.scene?.peaks.isNullOrEmpty()) OnlineView.Names.MISSING else OnlineView.Names.SOME_MISSING) }
        }
    }

    private fun firstAim(scene: MountainScene, heading: Double?, hfov: Double, focal: Double, width: Double, height: Double): PhotoAim {
        val facing = heading ?: PhotoAim.guessHeading(scene.peaks, hfov)
        val rise = scene.horizon.minByOrNull { abs(Geography.wrap180(it.bearingDeg - facing)) }?.elevationDeg ?: 0.0
        return PhotoAim(CameraPose(facing, PhotoAim.guessPitch(rise, focal, width, height), 0.0), focal)
    }

    private suspend fun fit(photo: ImageBitmap, view: PhotoView, focal: Double, heading: Double?, hfov: Double): SkylineFit? {
        val context = currentCoroutineContext()
        val scale = PhotoAligner.SEARCH_SIDE.toDouble() / max(photo.width, photo.height)
        val width = (photo.width * scale).roundToInt().coerceAtLeast(1); val height = (photo.height * scale).roundToInt().coerceAtLeast(1)
        if (width < 64 || height < 64) return null
        val samples = view.skyline(heading ?: 180.0, if (heading == null) 180.0 else (hfov / 2 + 25).coerceAtMost(180.0)) { context.ensureActive() } ?: return null
        val skyline = TerrainSkyline(samples)
        val match = PhotoAligner.align(width, height, argbPixels(photo, width, height), focal, heading, skyline) { context.ensureActive() } ?: return null
        return SkylineFit(match.aim, match.points, match.aim.lens(width.toDouble(), height.toDouble()), skyline)
    }

    companion object {
        /** The photo's own date and time, as an instant that reads the same when formatted on this phone. */
        fun epochMs(facts: PhotoFacts?): Long? = facts?.taken?.let { localEpochMs(it.year, it.month, it.day, it.hour, it.minute) }
    }
}
