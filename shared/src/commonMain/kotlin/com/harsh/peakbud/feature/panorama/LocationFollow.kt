package com.harsh.peakbud.feature.panorama

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.harsh.peakbud.data.regions.AutoSwitch
import com.harsh.peakbud.data.regions.PackKind
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.device.PositionFix
import com.harsh.peakbud.platform.AppPermission
import com.harsh.peakbud.platform.LocalPlatformServices
import com.harsh.peakbud.platform.rememberPermissionRequest

/**
 * When location following starts on its own. It is decided once per [PanoramaViewModel], not per screen: rotating,
 * switching Simple and Full or any other rebuild of the screen must not turn following back on or drop a chosen spot.
 * Following starts at launch, and again when location access is granted later (in system Settings) unless a spot
 * was chosen meanwhile.
 */
internal class LocationStart {
    enum class Action { NONE, START, ASK, DENIED }

    private var launched = false
    /** Whether location access was granted when last checked; null before launch. */
    private var granted: Boolean? = null
    /** A spot was chosen by hand: access granted later must not take the view away from it. */
    var spotChosen = false

    /** The app finished loading: follow location if allowed, else ask once. Later calls (new compositions) do nothing. */
    fun launch(granted: Boolean): Action {
        if (launched) return Action.NONE
        launched = true
        this.granted = granted
        return if (granted) Action.START else Action.ASK
    }

    /**
     * Back in the app (or the access answer arrived): access granted since the last check starts following, access
     * taken away while following stops it.
     */
    fun checked(granted: Boolean, following: Boolean): Action {
        val was = this.granted
        this.granted = granted
        if (!launched || was == null || was == granted) return Action.NONE
        return when {
            granted && !spotChosen && !following -> Action.START
            granted -> Action.NONE
            following -> Action.DENIED
            else -> Action.NONE
        }
    }

    /** The answer to a permission request. Granted after the resume check already started following: nothing to do. */
    fun answered(granted: Boolean, following: Boolean): Action {
        val was = this.granted
        this.granted = granted
        return when {
            !granted -> Action.DENIED
            was == true && following -> Action.NONE
            else -> Action.START
        }
    }
}

/**
 * What to open after deleting the open area. With a fix inside another downloaded area (good enough to switch areas
 * on, see [AutoSwitch]), that area, following the fix. With a fix outside every remaining area while following,
 * no area but still following (a later fix inside one opens it). Otherwise (no fix yet, or not following) the most
 * recently opened area still installed, or none, following as before.
 */
internal data class AfterDelete(val pack: RegionPack?, val follow: Boolean)

internal fun areaAfterDelete(deleted: RegionPack, packs: List<RegionPack>, fix: PositionFix?, following: Boolean, recent: List<String>): AfterDelete {
    val remaining = packs.filter { it.kind == PackKind.AREA && it.key != deleted.key }
    fix?.let { AutoSwitch.choose(it.point, it.accuracyM.toDouble(), null, remaining) }?.let { return AfterDelete(it, follow = true) }
    // A fix outside every remaining area: nothing here to show, a later fix inside one opens it.
    if (following && fix != null) return AfterDelete(null, follow = true)
    // No fix yet (or location off): the last area still installed, rather than an empty Home; following goes on.
    val previous = recent.asReversed().firstNotNullOfOrNull { key -> remaining.firstOrNull { it.key == key } }
    return AfterDelete(previous, follow = following)
}

/** Most fixes come every couple of seconds; one no older than this still places the view. */
internal const val FRESH_FIX_MS = 30_000L

/**
 * Whether a "finding your location" note (sent whenever updates restart) leaves the current fix in place: it does while
 * that fix is fresh, so entering Camera or rotating doesn't throw away a good position.
 */
internal fun keepsFix(gpsFresh: Boolean, lastFixElapsedMs: Long?, nowMs: Long): Boolean =
    gpsFresh && lastFixElapsedMs != null && nowMs - lastFixElapsedMs <= FRESH_FIX_MS

/**
 * Location access for Classic and Simple: starts following once at launch (asking for access if needed), checks
 * access again on every return to the app so a grant in system Settings is picked up, and returns "Use my location".
 */
@Composable
internal fun rememberUseMyLocation(model: PanoramaViewModel, initialized: Boolean): () -> Unit {
    val platform = LocalPlatformServices.current
    fun hasLocation() = platform.hasPermission(AppPermission.LOCATION)
    val request = rememberPermissionRequest(AppPermission.LOCATION) { granted -> model.locationAnswered(granted) }
    LaunchedEffect(initialized) {
        if (initialized && model.startLocationAtLaunch(hasLocation())) request()
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) model.locationChecked(hasLocation()) }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return { if (!model.state.value.isDemo) { if (!hasLocation()) request() else model.startGps() } }
}
