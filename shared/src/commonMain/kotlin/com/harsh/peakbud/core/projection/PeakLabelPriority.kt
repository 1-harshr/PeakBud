package com.harsh.peakbud.core.projection

import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.model.Visibility

/**
 * Taller summits first, so a distant giant wins over a nearby hill that merely looks higher in the frame.
 * Then clearly visible before uncertain, then how high it appears, then nearer first.
 */
fun Iterable<PeakView>.inLabelPriority(): List<PeakView> = sortedWith(
    compareByDescending<PeakView> { it.peak.publishedHeightM ?: it.geometryHeightM ?: Double.NEGATIVE_INFINITY }
        .thenBy { it.visibility != Visibility.TERRAIN_VISIBLE }
        .thenByDescending { it.elevationDeg ?: -90.0 }
        .thenBy { it.distanceM }
)

/**
 * Peaks to label, most important first: the focused peak always leads (even when hidden, so it can be found), then the
 * visible ones and, if wanted, the uncertain ones.
 */
fun Iterable<PeakView>.toLabel(showUncertain: Boolean, focusedId: String?): List<PeakView> {
    val focused = firstOrNull { it.peak.id == focusedId && it.elevationDeg != null }
    val rest = filter { it.peak.id != focusedId && (it.visibility == Visibility.TERRAIN_VISIBLE || showUncertain && it.visibility == Visibility.UNCERTAIN) }
    return listOfNotNull(focused) + rest.inLabelPriority()
}

/**
 * The peaks Simple mode shows: the ones relevant to a casual user. For now that means peaks the terrain says are in view
 * ([Visibility.TERRAIN_VISIBLE]) whose summit appears at or above eye level ([PeakView.elevationDeg] >= 0°, the engine's
 * angle from the observer with curvature and refraction, so a slightly higher summit far away that sinks below the
 * horizon is left out). On a summit or ridge top few peaks rise above you, so when fewer than [MIN_SIMPLE_PEAKS] qualify
 * the [FALLBACK_SIMPLE_PEAKS] highest visible peaks (by summit height) are shown instead, keeping the main landmarks.
 *
 * This definition is a product choice and open to change; Home labels, the Peaks list and Camera labels all use it.
 */
fun simplePeaks(peaks: Iterable<PeakView>): List<PeakView> {
    val visible = peaks.filter { it.visibility == Visibility.TERRAIN_VISIBLE }
    val aboveEyeLevel = visible.filter { (it.elevationDeg ?: return@filter false) >= 0.0 }
    if (aboveEyeLevel.size >= MIN_SIMPLE_PEAKS) return aboveEyeLevel
    return visible.sortedByDescending { it.peak.publishedHeightM ?: it.geometryHeightM ?: Double.NEGATIVE_INFINITY }.take(FALLBACK_SIMPLE_PEAKS)
}
const val MIN_SIMPLE_PEAKS = 3
const val FALLBACK_SIMPLE_PEAKS = 5

/**
 * Peaks to label in either mode. Simple mode labels only [simplePeaks] (a focused peak only if it is one of them); Full
 * mode is [toLabel] with the user's own choices.
 */
fun Iterable<PeakView>.toLabel(showUncertain: Boolean, focusedId: String?, simple: Boolean): List<PeakView> =
    if (simple) simplePeaks(this).toLabel(showUncertain = false, focusedId) else toLabel(showUncertain, focusedId)

/** Simple mode's Peaks list: [simplePeaks], nearest first. */
fun Iterable<PeakView>.simplePeakList(): List<PeakView> = simplePeaks(this).sortedBy { it.distanceM }

/**
 * Visible peaks ([Visibility.TERRAIN_VISIBLE]) whose summit (published height, else the map's) is more than [minAboveM]
 * above [observerHeightM]; every visible peak when [minAboveM] is null. Peaks with no known height pass only then.
 * Used by the Simple UI's height filter; unlike [simplePeaks] there is no fallback, so the UI can say why it is empty.
 */
fun peaksAbove(peaks: Iterable<PeakView>, observerHeightM: Double, minAboveM: Double?): List<PeakView> =
    peaks.filter { p ->
        p.visibility == Visibility.TERRAIN_VISIBLE && (minAboveM == null ||
            (p.peak.publishedHeightM ?: p.geometryHeightM)?.let { it - observerHeightM > minAboveM } == true)
    }

/** Classic's own height limit: the peaks at least [lowestM] high (published height, else the map's), all of them when it is 0. The [focusedId] peak always stays. */
fun List<PeakView>.fromHeight(lowestM: Int, focusedId: String?): List<PeakView> =
    if (lowestM <= 0) this else filter { it.peak.id == focusedId || (it.peak.publishedHeightM ?: it.geometryHeightM ?: return@filter false) >= lowestM }
