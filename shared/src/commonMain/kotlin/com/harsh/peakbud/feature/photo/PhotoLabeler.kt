package com.harsh.peakbud.feature.photo

import androidx.compose.ui.graphics.ImageBitmap
import com.harsh.peakbud.core.alignment.TerrainSkyline
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.HorizonSample
import com.harsh.peakbud.core.model.MountainScene
import com.harsh.peakbud.core.photo.PhotoAim
import com.harsh.peakbud.core.photo.PhotoAligner
import com.harsh.peakbud.core.photo.PhotoFacts
import com.harsh.peakbud.core.projection.CameraPose
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.data.online.OnlineUnavailableException
import com.harsh.peakbud.data.online.OnlineView
import com.harsh.peakbud.feature.camera.foregroundCovered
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
    /** Where the photo was taken: from the photo, or chosen by hand. */
    val point: GeoPoint? = null,
    /** The downloaded area the view comes from; null when it comes from the internet. */
    val areaName: String? = null,
    val scene: MountainScene? = null,
    /** Peak names may still be on their way, or not have come, when they are fetched online. */
    val names: OnlineView.Names = OnlineView.Names.LOADED,
    val aim: PhotoAim? = null,
    val source: AimSource = AimSource.GUESS,
    /** Summits the photo shows something nearer in front of (only known after a skyline fit). */
    val covered: Set<String> = emptySet(),
    /** Names taken off by hand: a house or tree the terrain knows nothing about can stand in front of a summit. */
    val removed: Set<String> = emptySet(),
) {
    val hidden: Set<String> get() = covered + removed
}

/** What can be seen from where a photo was taken. [areaName] is the downloaded area it was read from, if any. */
class PhotoView(val scene: MountainScene, val areaName: String? = null,
                /** The far skyline from the same spot, as the live camera's matcher uses; null when there is none. */
                val skyline: (heading: Double, halfWidthDeg: Double, checkpoint: () -> Unit) -> List<HorizonSample>?)

/** What labelling needs from the app: the view from anywhere, and magnetic north. */
interface PhotoTerrain {
    /**
     * Works out the view from [point], handing [show] each better version of it, and [naming] how its peak names are
     * coming along. [ground] may lift the viewpoint off the terrain height it is given. Throws
     * [OnlineUnavailableException] when the place is neither on the phone nor reachable.
     */
    suspend fun view(point: GeoPoint, ground: (Double) -> Double?, naming: (OnlineView.Names) -> Unit, show: suspend (PhotoView) -> Unit)
    fun declination(point: GeoPoint, altitudeM: Double, epochMs: Long): Double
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
            mutable.value = PhotoLabelState(PhotoStep.WORKING, picked.image, facts, picked.placeHidden && facts.point == null, facts.point)
            work()
        }
    }

    fun close() { job?.cancel(); source = null; mutable.value = null }

    /** Whether photo places may be read was answered: read the same photo again if so, else ask for the place by hand. */
    fun placeAccess(allowed: Boolean) {
        val load = source
        if (allowed && load != null) open(load) else mutable.update { it?.copy(placeHidden = false) }
    }

    /** The photo was taken at [point] (it doesn't say, or says wrong). */
    fun place(point: GeoPoint) {
        if (mutable.value?.photo == null) return
        mutable.update { it?.copy(point = point, scene = null, aim = null, covered = emptySet(), removed = emptySet(), source = AimSource.GUESS, step = PhotoStep.WORKING) }
        restart()
    }

    /** Ask again for a view, or for names, that couldn't be loaded; what is on screen stays as it was lined up. */
    fun retry() = restart()

    fun adjust(change: (PhotoAim) -> PhotoAim) = mutable.update { s ->
        // Hidden summits were judged from the fitted position, so they come back once the names are moved.
        s?.aim?.let { s.copy(aim = change(it), source = AimSource.HAND, covered = emptySet()) } ?: s
    }

    fun remove(peakId: String) = mutable.update { it?.copy(removed = it.removed + peakId) }

    private fun restart() { job?.cancel(); job = scope.launch { work() } }

    private suspend fun work() {
        val start = mutable.value ?: return
        val photo = start.photo ?: return; val facts = start.facts ?: return
        val point = start.point ?: run { mutable.update { it?.copy(step = PhotoStep.NEEDS_SPOT) }; return }
        mutable.update { it?.copy(step = if (it.scene == null) PhotoStep.WORKING else it.step) }
        val load = currentCoroutineContext()
        /** Changes the photo's state, unless another photo or place has taken over since. */
        fun publish(change: (PhotoLabelState) -> PhotoLabelState) = mutable.update { if (it == null || !load.isActive || it.photo !== photo) it else change(it) }
        try {
            val began = monotonicMillis()
            val focal = facts.focal35Mm ?: PhotoAim.DEFAULT_FOCAL
            val width = photo.width.toDouble(); val height = photo.height.toDouble()
            val hfov = PhotoAim.lensFor(focal, width, height).fieldOfView(photo.width, photo.height).first
            var heading: Double? = null
            var view: PhotoView? = null
            terrain.view(point, facts::raisedGroundM, naming = { names -> publish { it.copy(names = names) } }) { latest ->
                val scene = latest.scene
                heading = facts.direction?.let { facts.trueHeading(terrain.declination(point, scene.observer.heightM, epochMs(facts) ?: 0L)) }
                val first = firstAim(scene, heading, hfov, focal, width, height)
                val from = if (heading != null) AimSource.DIRECTION else AimSource.GUESS
                view = latest
                // Names go up at once. A better version of the view may place them better, unless they are lined up already.
                publish { s ->
                    val lined = s.aim != null && (s.source == AimSource.HAND || s.source == AimSource.SKYLINE)
                    s.copy(step = PhotoStep.READY, scene = scene, areaName = latest.areaName, aim = if (lined) s.aim else first, source = if (lined) s.source else from)
                }
            }
            val seen = view ?: error("No view from the photo's place")
            // Without the lens the outline's size means nothing, and a wrong fit would look sure of itself.
            if (facts.focal35Mm == null || mutable.value?.source == AimSource.HAND) return
            val fitted = withContext(Dispatchers.IO) { fit(photo, seen, facts.focal35Mm, heading, hfov) }
            Telemetry.event("photo_label_fit", "found" to (fitted != null).toString(), "direction" to (heading != null).toString())
            Telemetry.log("photo labelled in ${monotonicMillis() - began} ms, ${if (seen.areaName == null) "online" else "downloaded"}")
            if (fitted != null) publish { s ->
                if (s.source == AimSource.HAND) s else s.copy(aim = fitted.first, source = AimSource.SKYLINE, covered = fitted.second)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            if (error !is IOException) Telemetry.error("label photo", error)
            val step = if (error is OnlineUnavailableException) PhotoStep.OFFLINE else PhotoStep.FAILED
            publish { it.copy(step = if (it.scene != null) PhotoStep.READY else step,
                names = if (it.names == OnlineView.Names.LOADING) OnlineView.Names.MISSING else it.names) }
        }
    }

    private fun firstAim(scene: MountainScene, heading: Double?, hfov: Double, focal: Double, width: Double, height: Double): PhotoAim {
        val facing = heading ?: PhotoAim.guessHeading(scene.peaks, hfov)
        val rise = scene.horizon.minByOrNull { abs(Geography.wrap180(it.bearingDeg - facing)) }?.elevationDeg ?: 0.0
        return PhotoAim(CameraPose(facing, PhotoAim.guessPitch(rise, focal, width, height), 0.0), focal)
    }

    private suspend fun fit(photo: ImageBitmap, view: PhotoView, focal: Double, heading: Double?, hfov: Double): Pair<PhotoAim, Set<String>>? {
        val context = currentCoroutineContext()
        val scale = PhotoAligner.SEARCH_SIDE.toDouble() / max(photo.width, photo.height)
        val width = (photo.width * scale).roundToInt().coerceAtLeast(1); val height = (photo.height * scale).roundToInt().coerceAtLeast(1)
        if (width < 64 || height < 64) return null
        val samples = view.skyline(heading ?: 180.0, if (heading == null) 180.0 else (hfov / 2 + 25).coerceAtMost(180.0)) { context.ensureActive() } ?: return null
        val skyline = TerrainSkyline(samples)
        val match = PhotoAligner.align(width, height, argbPixels(photo, width, height), focal, heading, skyline) { context.ensureActive() } ?: return null
        val lens = match.aim.lens(width.toDouble(), height.toDouble())
        return match.aim to foregroundCovered(match.points, lens, match.aim.pose, skyline, view.scene.peaks)
    }

    companion object {
        /** The photo's own date and time, as an instant that reads the same when formatted on this phone. */
        fun epochMs(facts: PhotoFacts?): Long? = facts?.taken?.let { localEpochMs(it.year, it.month, it.day, it.hour, it.minute) }
    }
}
