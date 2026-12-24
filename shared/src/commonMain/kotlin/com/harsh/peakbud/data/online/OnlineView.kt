package com.harsh.peakbud.data.online

import com.harsh.peakbud.core.model.CalculationSettings
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Peak
import com.harsh.peakbud.core.model.TerrainSample
import com.harsh.peakbud.core.geo.Horizon
import com.harsh.peakbud.data.regions.ViewReach
import com.harsh.peakbud.data.regions.ViewReachResult
import com.harsh.peakbud.data.terrain.LruCache
import com.harsh.peakbud.data.terrain.Relief
import com.harsh.peakbud.feature.panorama.SpotSearch
import com.harsh.peakbud.platform.Lock
import com.harsh.peakbud.platform.monotonicMillis
import com.harsh.peakbud.platform.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.IOException

/** The online view could not start: the ground under the spot is neither cached nor reachable. */
class OnlineUnavailableException(cause: Throwable?) : IOException("Terrain service unreachable", cause)

/**
 * The view from any spot on Earth with nothing downloaded: terrain streams in as Terrarium tiles ([TerrariumTiles]),
 * peak names come live from OpenStreetMap ([OnlinePeaks]). The app's own peak lists are never used here.
 *
 * [load] hands out the view in stages, each a complete input for the terrain engine:
 * 1. as soon as the ground nearby and a coarse layer over the whole view are in (a few seconds), the full panorama
 *    with distant ground read coarsely;
 * 2. when the distant detail is in, the same view read finely ([Stage.final]);
 * 3. whenever names arrive only after that, once more with them.
 * An earlier stage still being worked out is cancelled when a later one is ready.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class OnlineView(
    private val tiles: TerrariumTiles,
    private val names: OnlinePeaks?,
    private val relief: () -> Relief?,
    private val log: (String) -> Unit = {},
) {
    /** One version of the view. [peaks] are the candidates to judge; [final] means its terrain is complete; names may still follow in another final stage. */
    class Stage(val terrain: OnlineTerrain, val groundM: Double, val peaks: List<Peak>, val settings: CalculationSettings,
                val final: Boolean, val missingTiles: Int)

    /** How the peak names of a view are coming along. */
    enum class Names { LOADING, LOADED, /** Nearby or distant names could not be fetched. */ SOME_MISSING, MISSING }

    enum class Phase { GROUND, NEARBY, DISTANT }
    data class Progress(val phase: Phase, val done: Int, val total: Int)

    private var loads = 0
    private val lock = Lock()
    /** The names last found from a spot, so asking again for the missing ones doesn't take these away meanwhile. */
    private val found = LruCache<GeoPoint, List<Peak>>(4)
    private val noNames = OnlinePeaks.Found(emptyList(), complete = true)

    /**
     * Loads the view from [point] for an eye [phoneHeightM] above the ground (or above [groundOverrideM]), looking no
     * farther than [maxM]. [raise] may lift the eye off the terrain height it is given (a photo from a drone). Goes on
     * calling [compute] with each stage in turn, and [naming] as peak names come in or fail to. Throws [OnlineUnavailableException] when not even the ground at the spot can be had.
     * [again]: this view is on screen already and only what was missing from it is asked for, so its names stay in and
     * the coarse stage is left out. Returns whether everything, terrain and names, is in.
     */
    suspend fun load(point: GeoPoint, phoneHeightM: Double, groundOverrideM: Double?, progress: (Progress) -> Unit,
                     naming: (Names) -> Unit = {}, maxM: Double = Double.POSITIVE_INFINITY,
                     raise: (Double) -> Double? = { null }, again: Boolean = false, compute: suspend (Stage) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val started = monotonicMillis()
        coroutineScope {
            naming(if (names == null) Names.LOADED else Names.LOADING)
            fun fetchNames(fetch: suspend OnlinePeaks.() -> OnlinePeaks.Found) = async {
                if (names == null) noNames else try { names.fetch() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { OnlinePeaks.Found(emptyList(), complete = false) }
            }
            val asked = OnlinePeaks.Load()
            val nearNames = fetchNames { near(point, asked) }
            // 1. The ground under the spot: its eye height decides how far the view may reach.
            progress(Progress(Phase.GROUND, 0, 1))
            val groundKey = OnlinePlan.keyAt(point, OnlineDetail.NEAR_ZOOM)
            val groundTile = try { tiles.getAll(listOf(groundKey), required = true) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { nearNames.cancel(); throw OnlineUnavailableException(error) }
            val groundM = groundOverrideM ?: (OnlineTerrain(OnlineDetail(point), groundTile).sample(point) as? TerrainSample.Valid)?.heightM?.let { raise(it) ?: it } ?: 0.0
            val eyeM = groundM + phoneHeightM
            // The ground nearby is needed whatever the plan says, so it loads while that is worked out.
            val nearKeys = OnlinePlan.nearTiles(point)
            val nearJob = async { tiles.getAll(nearKeys) { _, done -> progress(Progress(Phase.NEARBY, done, nearKeys.size)) } }
            // 2. What may be seen from there, from the bundled relief table alone (nothing else is on the phone).
            val visible = VisibleGround()
            val reach = relief()?.let { table ->
                runCatching { reachFrom(point, eyeM, table, visible, maxM) }
                    .getOrElse { if (it is CancellationException) throw it; log("online reach failed: ${it.message}"); null }
            }
            val plan = OnlinePlan.plan(point, reach, visible.takeIf { reach != null }, fallbackRadiusM = minOf(maxM, FALLBACK_RADIUS_M))
            log("online plan: ${plan.near.size} near, ${plan.base.size} base (z${plan.detail.baseZoom}), ${plan.far.size} far, " +
                "reach ${(plan.radiusM / 1000).toInt()} km, planned in ${monotonicMillis() - started} ms")
            val farArea = if (reach == null) null else FarNames.of(visible)
            val farNames = fetchNames { if (farArea == null) noNames else far(farArea, asked) }
            // 3. The ground nearby and the coarse layer over everything.
            val first = plan.near + plan.base
            val loaded = HashMap<Long, ShortArray>(groundTile)
            val base = async { tiles.getAll(plan.base) }
            loaded += nearJob.await()
            loaded += base.await()
            val firstMissing = first.count { it !in loaded }
            log("online nearby ready in ${monotonicMillis() - started} ms, ${loaded.size} tiles, missing $firstMissing")
            /** The names in so far; the same peak can be both near and far. */
            val before = if (again) lock.withLock { found[point] }.orEmpty() else emptyList()
            fun namesNow(): List<Peak> = (listOf(nearNames, farNames).filter { it.isCompleted }.flatMap { it.getCompleted().peaks } + before).distinctBy { it.id }
                .also { peaks -> lock.withLock { found[point] = peaks } }
            val settings = CalculationSettings(plan.radiusM, coverageM = plan.detail.nearM)
            // 4. The distant detail, while the first version of the view is worked out.
            val farJob = async { tiles.getAll(plan.far) { _, done -> progress(Progress(Phase.DISTANT, done, plan.far.size)) } }
            val firstStage = if (plan.far.isEmpty() || again) null else launch {
                compute(Stage(OnlineTerrain(plan.detail, HashMap(loaded)), groundM, namesNow(), settings, final = false, firstMissing))
            }
            loaded += farJob.await()
            firstStage?.cancelAndJoin()
            val missing = plan.all.count { it !in loaded }
            log("online view loaded in ${monotonicMillis() - started} ms: ${loaded.size} tiles, missing $missing, ${tiles.receivedBytes / 1024} kB fetched this session")
            // 5. The fine view at once, and again when names that weren't in yet arrive. Waiting for them would leave a
            // spot whose tiles are all cached blank for as long as the name service takes.
            var shown = namesNow()
            compute(Stage(OnlineTerrain(plan.detail, loaded), groundM, shown, settings, final = true, missing))
            for (job in listOf(nearNames, farNames)) {
                job.await()
                val known = namesNow()
                if (known.size == shown.size) continue
                shown = known
                compute(Stage(OnlineTerrain(plan.detail, loaded), groundM, known, settings, final = true, missing))
            }
            val complete = nearNames.await().complete && farNames.await().complete
            log("online names: ${nearNames.await().peaks.size} near, ${farNames.await().peaks.size} far (${farArea?.tiles?.size ?: 0} tiles), complete $complete, in ${monotonicMillis() - started} ms")
            naming(when { complete -> Names.LOADED; shown.isEmpty() -> Names.MISSING; else -> Names.SOME_MISSING })
            if (loads++ % 10 == 0) runCatching { tiles.trim() }
            complete && missing == 0
        }
    }

    /** The high point near [point] (a listed peak's coordinates can sit on a slope below its top); see [SpotSearch.summitNear]. */
    suspend fun summitNear(point: GeoPoint): GeoPoint = withContext(Dispatchers.IO) {
        val keys = OnlinePlan.boxTiles(point, SpotSearch.SUMMIT_SEARCH_M * 2, OnlineDetail.NEAR_ZOOM)
        SpotSearch.summitNear(OnlineTerrain(OnlineDetail(point), tiles.getAll(keys, required = true)), point)
    }
}

/** How far the view reaches without a relief table to work it out from. */
private const val FALLBACK_RADIUS_M = 120_000.0

/** More parts than cores, so a crowded side of the view doesn't hold up the rest. */
private const val REACH_PARTS = 16

/** [ViewReach.visibleTiles] with the circle shared out over the processor's cores: it is most of the wait for the first view. */
internal suspend fun reachFrom(point: GeoPoint, eyeM: Double, table: Relief, visible: VisibleGround,
                               maxM: Double = Double.POSITIVE_INFINITY): ViewReachResult = withContext(Dispatchers.Default) {
    (0 until ViewReach.AZIMUTHS).chunked(ViewReach.AZIMUTHS / REACH_PARTS).map { part ->
        async {
            val seen = VisibleGround()
            val context = currentCoroutineContext()
            ViewReach.visibleTiles(point, eyeM, null, table, onVisibleAt = seen::add, maxM = minOf(maxM, Horizon.limitM(eyeM)), azimuths = part.first()..part.last()) { context.ensureActive() } to seen
        }
    }.awaitAll().let { parts ->
        val nearest = HashMap<String, Double>()
        for ((result, seen) in parts) {
            visible.addAll(seen)
            for ((name, distance) in result.tiles) nearest[name] = minOf(distance, nearest[name] ?: distance)
        }
        ViewReachResult(nearest, parts.maxOf { it.first.reachM })
    }
}
