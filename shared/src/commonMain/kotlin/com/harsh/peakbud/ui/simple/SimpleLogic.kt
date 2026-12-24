package com.harsh.peakbud.ui.simple

import com.harsh.peakbud.core.model.MountainScene
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.projection.peaksAbove
import com.harsh.peakbud.core.projection.toLabel
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.data.settings.HeightFilter
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import kotlin.math.abs
import kotlin.math.roundToInt

/** The peaks the Simple UI shows (list, labels, "You're looking at"): visible ones passing [filter], from where you stand. */
fun simpleUiPeaks(scene: MountainScene?, filter: HeightFilter): List<PeakView> =
    scene?.let { peaksAbove(it.peaks, it.observer.groundHeightM, filter.minAboveM) }.orEmpty()

/** [simpleUiPeaks] in label priority, the focused peak first if it is one of them. */
fun simpleUiLabels(scene: MountainScene?, filter: HeightFilter, focusedId: String?): List<PeakView> =
    simpleUiPeaks(scene, filter).toLabel(showUncertain = false, focusedId = focusedId)

/** A whole height with thousands separators, in metres or feet: "3,089 m", "10,135 ft". */
fun groupedHeight(metres: Double, feet: Boolean, strings: TrailStrings): String =
    if (feet) strings(Str.simple_height_ft, (metres * 3.28084).roundToInt()) else strings(Str.simple_height_m, metres.roundToInt())

/** "Gornergrat · 3,089 m", "You · 3,089 m" without a place name, the bare place name without a height, or null. */
fun whereAmI(place: String?, standingM: Double?, feet: Boolean, strings: TrailStrings): String? {
    val height = standingM?.takeIf { it.isFinite() }?.let { groupedHeight(it, feet, strings) }
    return when {
        height != null -> strings(Str.place_with_height, place ?: strings(Str.simple_you), height)
        else -> place
    }
}

/** The threshold of [HeightFilter.MUCH_HIGHER] as shown: "500 m", or "1,600 ft" (to the nearest 100 ft). */
fun muchHigherLabel(feet: Boolean, strings: TrailStrings): String {
    val m = HeightFilter.MUCH_HIGHER.minAboveM!!
    return if (feet) strings(Str.simple_height_ft, ((m * 3.28084) / 100).roundToInt() * 100) else strings(Str.simple_height_m, m.roundToInt())
}

/** Segment label for [filter]. */
fun filterLabel(filter: HeightFilter, feet: Boolean, strings: TrailStrings): String = when (filter) {
    HeightFilter.ALL_VISIBLE -> strings(Str.simple_filter_all)
    HeightFilter.HIGHER -> strings(Str.simple_filter_higher)
    HeightFilter.MUCH_HIGHER -> strings(Str.simple_filter_much_higher, muchHigherLabel(feet, strings))
}

/** Why the list is empty under [filter], or null when the filter is not what emptied it. */
fun emptyFilterHint(filter: HeightFilter, feet: Boolean, strings: TrailStrings): String? = when (filter) {
    HeightFilter.ALL_VISIBLE -> null
    HeightFilter.HIGHER -> strings(Str.simple_none_higher)
    HeightFilter.MUCH_HIGHER -> strings(Str.simple_none_much_higher, muchHigherLabel(feet, strings))
}

/** A signed height difference for a peak label: "+1,436 m", "−210 m" (feet when [feet]). */
fun heightDifference(differenceM: Double, feet: Boolean, strings: TrailStrings): String {
    val value = (if (feet) differenceM * 3.28084 else differenceM).roundToInt()
    return strings(if (feet) Str.simple_diff_ft else Str.simple_diff_m, if (value > 0) "+" else if (value < 0) "−" else "", abs(value))
}

/** The peak sheet's line about you: "1,436 m above you", "210 m below you", or "About your height" within 10 m. */
fun relativeToYou(differenceM: Double, feet: Boolean, strings: TrailStrings): String = when {
    abs(differenceM) < 10 -> strings(Str.simple_level_with_you)
    differenceM > 0 -> strings(Str.simple_above_you, groupedHeight(differenceM, feet, strings))
    else -> strings(Str.simple_below_you, groupedHeight(-differenceM, feet, strings))
}

/** The "your height" line's label: a short place (first part of the name) and your height, e.g. "Zermatt · 3,109 m". */
fun eyeLineLabel(place: String?, standingM: Double?, feet: Boolean, strings: TrailStrings): String? =
    whereAmI(place?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() }, standingM, feet, strings)

/** Simple UI labels: the name with the height difference to you as the secondary detail ("Dom  +1,436 m"). */
fun withHeightDifference(candidates: List<com.harsh.peakbud.ui.theme.PinCandidate<PeakView>>, state: PanoramaState,
                         strings: TrailStrings): List<com.harsh.peakbud.ui.theme.PinCandidate<PeakView>> {
    val standing = state.scene?.observer?.groundHeightM
    return candidates.map { c ->
        val summit = c.item.peak.publishedHeightM ?: c.item.geometryHeightM
        c.copy(height = if (standing != null && summit != null) heightDifference(summit - standing, state.preferences.useFeet, strings) else null, heightEstimated = false)
    }
}

/** The eye-line label for [state] ("You · 3,109 m"; no place name, by the user's choice), or null when your height is unknown. */
fun eyeLineLabel(state: PanoramaState, strings: TrailStrings): String? =
    if (state.isDemo) null else state.scene?.observer?.groundHeightM?.let { eyeLineLabel(null, it, state.preferences.useFeet, strings) }

/** What the Simple UI's one notice is about, most important first. */
internal enum class SimpleNotice { MESSAGE, ONLINE, INTERRUPTED, LOCATION, EMPTY, SWITCHED, FARTHER, FILTER }

/**
 * The one notice worth showing now, or null. [nothing]: there is no view from here (the camera says so itself);
 * [onlineProblem]: something is missing from the online view; [filtered]: the height filter hid every peak.
 */
internal fun simpleNotice(state: PanoramaState, camera: Boolean, nothing: Boolean, onlineProblem: Boolean, filtered: Boolean): SimpleNotice? = when {
    state.message != null -> SimpleNotice.MESSAGE
    onlineProblem -> SimpleNotice.ONLINE
    !state.isOnline && state.interrupted != null -> SimpleNotice.INTERRUPTED
    state.locationBlocked -> SimpleNotice.LOCATION
    nothing && !camera -> SimpleNotice.EMPTY
    state.switchedFrom != null -> SimpleNotice.SWITCHED
    !camera && state.scene != null && state.importing == null && state.farOffer != null -> SimpleNotice.FARTHER
    filtered -> SimpleNotice.FILTER
    else -> null
}

/** What the view waits for before it can move to where you are; [searching] while a fix may still come. */
internal data class Locating(val text: String, val searching: Boolean)

/** How far the last fix may be from the view's spot and still be "here": refreshing it then needs no sign. */
private const val HERE_M = 500.0

/** The sign that location is being looked for while the view shows somewhere else (or nothing); null once it is here. */
internal fun locating(state: PanoramaState, strings: TrailStrings): Locating? {
    if (!state.followingGps || state.gpsFresh || state.isDemo) return null
    if (state.gpsFix?.let { Geography.distance(it.point, state.point) <= HERE_M } == true) return null
    val finding = strings(Str.finding_your_location)
    val text = state.gpsStatus ?: finding
    return if (text in listOf(finding, strings(Str.finding_your_location_open_sky_helps), strings(Str.location_is_out_of_date_updating))) Locating(finding, true) else Locating(text, false)
}

/**
 * The Skyline's zoom as a camera-style factor. 1× is the phone camera's horizontal field of view as shown on screen
 * (so Skyline at 1× spans the same width as Camera); [DEFAULT_REFERENCE_FOV] until the camera has reported one.
 */
object SimpleZoom {
    /** The skyline's own default field of view; the reference until the camera reports its own. */
    const val DEFAULT_REFERENCE_FOV = 100.0
    /** The skyline's field-of-view limits (PanoramaViewModel.setFov / zoomBy). */
    const val MIN_FOV = 35.0
    const val MAX_FOV = 120.0
    val STOPS = listOf(.5, 1.0, 2.0)

    fun factor(fovDeg: Double, referenceFovDeg: Double): Double = referenceFovDeg / fovDeg
    fun fovFor(factor: Double, referenceFovDeg: Double): Double = (referenceFovDeg / factor).coerceIn(MIN_FOV, MAX_FOV)

    /** "0.5×", "0.7×", "1×", "1.5×" below 2×; whole numbers from 2× ("2×", "3×"). */
    fun label(factor: Double): String {
        if (factor >= 1.95) return "${kotlin.math.round(factor).toInt()}×"
        val tenths = kotlin.math.round(factor * 10).toInt()
        return if (tenths % 10 == 0) "${tenths / 10}×" else "${tenths / 10}.${tenths % 10}×"
    }

    /**
     * The field of view a tap on the chip goes to: the next preset stop above the current zoom (stops clamped to what
     * the skyline can show), wrapping to the smallest after the largest.
     */
    fun nextStopFov(fovDeg: Double, referenceFovDeg: Double): Double {
        val current = factor(fovDeg, referenceFovDeg)
        val reachable = STOPS.map { factor(fovFor(it, referenceFovDeg), referenceFovDeg) }.distinctBy { kotlin.math.round(it * 100) }
        val next = reachable.firstOrNull { it > current * 1.04 } ?: reachable.first()
        return fovFor(next, referenceFovDeg)
    }
}
