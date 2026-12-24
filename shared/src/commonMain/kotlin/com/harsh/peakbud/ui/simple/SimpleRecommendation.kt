package com.harsh.peakbud.ui.simple

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.data.regions.AreaRecommendation
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.PanoramaViewModel
import com.harsh.peakbud.feature.panorama.roundedDistance
import com.harsh.peakbud.feature.panorama.storageSize
import com.harsh.peakbud.ui.simple.theme.SimpleSpace
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.text.rememberTrailStrings

/** One downloadable choice of a recommendation: what to call it, a detail line, its download size, whether its download stopped part-way, and the area to download. */
internal data class RecommendedArea(val title: String, val detail: String, val size: String, val paused: Boolean, val download: (PanoramaViewModel) -> Unit)

/** The areas worth downloading from here; [flat] when there are no mountains to see, so they are only the nearest ones. */
internal data class RecommendationView(val areas: List<RecommendedArea>, val flat: Boolean = false)

/**
 * The recommendation to show for [state], or null when there is nothing to recommend: no location yet, or the user
 * already stands in a downloaded area. Areas already downloaded are left out.
 */
internal fun recommendationView(state: PanoramaState, strings: TrailStrings): RecommendationView? {
    val here = state.gpsFix?.point ?: return null
    if (state.packs.any { it.canStand(here) }) return null
    fun installed(region: CatalogRegion) = state.packs.any { it.id == region.id }
    fun size(region: CatalogRegion) = storageSize(region.downloadBytes, strings)
    return when (val r = state.recommendation) {
        null, AreaRecommendation.Result.Unknown -> null
        is AreaRecommendation.Result.Catalogue -> r.region.takeUnless(::installed)?.let {
            RecommendationView(listOf(RecommendedArea(it.name, size(it), size(it), state.isPaused(it)) { m -> m.downloadRegion(it) }))
        }
        is AreaRecommendation.Result.AroundYou -> r.plan.takeUnless(::installed)?.let {
            val detail = listOfNotNull(r.peakCount?.takeIf { n -> n > 0 }?.let { n -> strings(Str.recommend_named_peaks, n) }, size(it)).joinToString(" · ")
            RecommendationView(listOf(RecommendedArea(strings(Str.simple_download_around_you), detail, size(it), state.isPaused(it)) { m -> m.downloadRegion(it) }))
        }
        is AreaRecommendation.Result.DistantView -> r.plan.takeUnless(::installed)?.let {
            val detail = listOfNotNull(r.peakCount?.takeIf { n -> n > 0 }?.let { n -> strings(Str.recommend_named_peaks, n) },
                storageSize(r.downloadBytes, strings)).joinToString(" · ")
            RecommendationView(listOf(RecommendedArea(strings(Str.recommend_view_action), detail, storageSize(r.downloadBytes, strings), state.isPaused(it)) { m -> m.downloadView(r) }))
        }
        is AreaRecommendation.Result.Nearest -> r.areas.filterNot { installed(it.region) }.takeIf { it.isNotEmpty() }?.let { list ->
            RecommendationView(list.map {
                RecommendedArea(it.region.name, listOf(roundedDistance(it.distanceM, state, strings), size(it.region)).joinToString(" · "), size(it.region), state.isPaused(it.region)) { m -> m.downloadRegion(it.region) }
            }, flat = true)
        }
    }
}

/**
 * The empty main view, shared by Simple and Classic: one thing to do, and one alternative. With mountains to see, look
 * at them now online, or download them first ([view]'s area) for places without signal. Where there are none
 * ([RecommendationView.flat]), pick a hiking area. Without a location ([view] null) the download is a list. Set [scrolls]
 * where the card's height is limited (larger text, landscape), unless it already sits in something that scrolls.
 */
@Composable
internal fun EmptyViewCard(view: RecommendationView?, state: PanoramaState, model: PanoramaViewModel, onAreas: () -> Unit, modifier: Modifier = Modifier, scrolls: Boolean = false) {
    val strings = rememberTrailStrings()
    val flat = view?.flat == true
    val area = view?.areas?.firstOrNull()
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
        Column(Modifier.padding(SimpleSpace.lg), verticalArrangement = Arrangement.spacedBy(SimpleSpace.xs)) {
            // The words scroll, the buttons always show.
            Column(if (scrolls) Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()) else Modifier, verticalArrangement = Arrangement.spacedBy(SimpleSpace.xs)) {
                Text(strings(if (flat) Str.recommend_nearest_title else Str.simple_no_area_title), style = MaterialTheme.typography.titleMedium)
                Text(strings(if (flat) Str.empty_flat_body else Str.empty_online_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(SimpleSpace.xs))
            val first = @Composable { place: Modifier -> Button(onClick = if (flat) onAreas else model::goOnline, place) { Text(strings(if (flat) Str.simple_browse_areas else Str.empty_see_now)) } }
            val second = @Composable { place: Modifier -> TextButton(enabled = flat || state.importing == null, onClick = { if (flat) model.goOnline() else if (area != null) area.download(model) else onAreas() }, modifier = place) {
                Text(when {
                    flat -> strings(Str.online_open)
                    area?.paused == true -> strings(Str.resume) + " · " + area.size
                    area != null -> strings(Str.empty_download_first, area.size.replace(' ', '\u00A0')) // The number stays with its unit.
                    else -> strings(Str.simple_choose_area)
                }, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            } }
            // Landscape has little height: side by side.
            if (androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.let { it.width > it.height }) Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(SimpleSpace.sm)) { first(Modifier.weight(1f)); second(Modifier.weight(1f)) }
            else { first(Modifier.fillMaxWidth()); second(Modifier.fillMaxWidth()) }
        }
    }
}

/** Settings › Hiking areas: the one area worth downloading from here, as a row. Nothing when there is no single one. */
@Composable
internal fun RecommendedAreaRow(view: RecommendationView, state: PanoramaState, model: PanoramaViewModel, modifier: Modifier = Modifier) {
    val area = view.areas.firstOrNull().takeUnless { view.flat } ?: return
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(area.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(area.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Button(enabled = state.importing == null, onClick = { area.download(model) }) { Text(rememberTrailStrings()(if (area.paused) Str.resume else Str.download_action)) }
    }
}
