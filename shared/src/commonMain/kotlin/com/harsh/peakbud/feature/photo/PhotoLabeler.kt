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
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.feature.camera.foregroundCovered
import com.harsh.peakbud.platform.PickedPhoto
import com.harsh.peakbud.platform.argbPixels
import com.harsh.peakbud.platform.localEpochMs
import com.harsh.peakbud.platform.monotonicMillis
import com.harsh.peakbud.telemetry.Telemetry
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
import kotlinx.coroutines.withContext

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

enum class PhotoStep { OPENING, UNREADABLE, NEEDS_SPOT, NEEDS_TERRAIN, WORKING, READY, FAILED }

/** One photo being labelled. Held in memory only: neither the photo nor where it was taken is stored or logged. */
data class PhotoLabelState(
    val step: PhotoStep = PhotoStep.OPENING,
    val photo: ImageBitmap? = null,
    val facts: PhotoFacts? = null,
    /** The photo came without a place, and the system may have taken it out: it can be asked for. */
    val placeHidden: Boolean = false,
    /** Where the photo was taken: from the photo, or chosen by hand. */
    val point: GeoPoint? = null,
    val pack: RegionPack? = null,
    val scene: MountainScene? = null,
    val aim: PhotoAim? = null,
    val source: AimSource = AimSource.GUESS,
    /** Summits the photo shows something nearer in front of (only known after a skyline fit). */
    val covered: Set<String> = emptySet(),
    /** Names taken off by hand: a house or tree the terrain knows nothing about can stand in front of a summit. */
    val removed: Set<String> = emptySet(),
) {
    val hidden: Set<String> get() = covered + removed
}

/** What labelling needs from the app: areas, terrain and magnetic north. */
interface PhotoTerrain {
    /** A downloaded area to look from at [point], or null. */
    fun areaAt(point: GeoPoint): RegionPack?
    /** Peaks and skyline from [point]; [ground] may lift the viewpoint off the terrain height it is given. */
    suspend fun sceneAt(pack: RegionPack, point: GeoPoint, ground: (Double) -> Double?): MountainScene
    /** The far skyline from [scene]'s viewpoint, as the live camera's matcher uses. */
    suspend fun skyline(pack: RegionPack, scene: MountainScene, heading: Double, halfWidthDeg: Double, checkpoint: () -> Unit): List<HorizonSample>?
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
        mutable.update { it?.copy(point = point, scene = null, aim = null, covered = emptySet(), removed = emptySet(), step = PhotoStep.WORKING) }
        restart()
    }

    /** An area was added: if the photo was waiting for one, try again. */
    fun areasChanged() { if (mutable.value?.step == PhotoStep.NEEDS_TERRAIN) restart() }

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
        val pack = terrain.areaAt(point) ?: run { mutable.update { it?.copy(step = PhotoStep.NEEDS_TERRAIN) }; return }
        mutable.update { it?.copy(step = PhotoStep.WORKING, pack = pack) }
        try {
            val began = monotonicMillis()
            val scene = terrain.sceneAt(pack, point, facts::raisedGroundM)
            val focal = facts.focal35Mm ?: PhotoAim.DEFAULT_FOCAL
            val width = photo.width.toDouble(); val height = photo.height.toDouble()
            val hfov = PhotoAim.lensFor(focal, width, height).fieldOfView(photo.width, photo.height).first
            val heading = facts.direction?.let { facts.trueHeading(terrain.declination(point, scene.observer.heightM, epochMs(facts) ?: 0L)) }
            val facing = heading ?: PhotoAim.guessHeading(scene.peaks, hfov)
            val rise = scene.horizon.minByOrNull { kotlin.math.abs(com.harsh.peakbud.core.geo.Geography.wrap180(it.bearingDeg - facing)) }?.elevationDeg ?: 0.0
            val first = PhotoAim(CameraPose(facing, PhotoAim.guessPitch(rise, focal, width, height), 0.0), focal)
            // Names go up at once; the skyline search then corrects them unless they were moved meanwhile.
            mutable.update { it?.copy(step = PhotoStep.READY, scene = scene, aim = first, source = if (heading != null) AimSource.DIRECTION else AimSource.GUESS) }
            // Without the lens the outline's size means nothing, and a wrong fit would look sure of itself.
            if (facts.focal35Mm == null) return
            val fitted = withContext(Dispatchers.IO) { fit(photo, pack, scene, facts.focal35Mm, heading, hfov) }
            Telemetry.event("photo_label_fit", "found" to (fitted != null).toString(), "direction" to (heading != null).toString())
            Telemetry.log("photo labelled in ${monotonicMillis() - began} ms")
            if (fitted != null) mutable.update { s ->
                if (s == null || s.source == AimSource.HAND) s else s.copy(aim = fitted.first, source = AimSource.SKYLINE, covered = fitted.second)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            Telemetry.error("label photo", error)
            mutable.update { it?.copy(step = if (it.scene != null) PhotoStep.READY else PhotoStep.FAILED) }
        }
    }

    private suspend fun fit(photo: ImageBitmap, pack: RegionPack, scene: MountainScene, focal: Double, heading: Double?, hfov: Double): Pair<PhotoAim, Set<String>>? {
        val context = currentCoroutineContext()
        val scale = PhotoAligner.SEARCH_SIDE.toDouble() / max(photo.width, photo.height)
        val width = (photo.width * scale).roundToInt().coerceAtLeast(1); val height = (photo.height * scale).roundToInt().coerceAtLeast(1)
        if (width < 64 || height < 64) return null
        val samples = terrain.skyline(pack, scene, heading ?: 180.0, if (heading == null) 180.0 else (hfov / 2 + 25).coerceAtMost(180.0)) { context.ensureActive() } ?: return null
        val skyline = TerrainSkyline(samples)
        val match = PhotoAligner.align(width, height, argbPixels(photo, width, height), focal, heading, skyline) { context.ensureActive() } ?: return null
        val lens = match.aim.lens(width.toDouble(), height.toDouble())
        return match.aim to foregroundCovered(match.points, lens, match.aim.pose, skyline, scene.peaks)
    }

    companion object {
        /** The photo's own date and time, as an instant that reads the same when formatted on this phone. */
        fun epochMs(facts: PhotoFacts?): Long? = facts?.taken?.let { localEpochMs(it.year, it.month, it.day, it.hour, it.minute) }
    }
}
