package com.harsh.peakbud.ui.simple

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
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

/** One downloadable choice of a recommendation: what to call it, a detail line, and the area to download. */
internal data class RecommendedArea(val title: String, val detail: String, /** Its download stopped part-way. */ val paused: Boolean = false, val download: (PanoramaViewModel) -> Unit)

/** What the recommendation says: a heading, an optional line under it, and one or more areas (nearest first). */
internal data class RecommendationView(val heading: String, val body: String?, val areas: List<RecommendedArea>)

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
            RecommendationView(strings(Str.recommend_here_title, it.name), strings(Str.recommend_here_body), listOf(RecommendedArea(it.name, size(it), state.isPaused(it)) { m -> m.downloadRegion(it) }))
        }
        is AreaRecommendation.Result.AroundYou -> r.plan.takeUnless(::installed)?.let {
            val detail = listOfNotNull(r.peakCount?.takeIf { n -> n > 0 }?.let { n -> strings(Str.recommend_named_peaks, n) }, size(it)).joinToString(" · ")
            RecommendationView(strings(Str.recommend_around_title), strings(Str.recommend_around_body), listOf(RecommendedArea(strings(Str.simple_download_around_you), detail, state.isPaused(it)) { m -> m.downloadRegion(it) }))
        }
        is AreaRecommendation.Result.DistantView -> r.plan.takeUnless(::installed)?.let {
            val detail = listOfNotNull(r.peakCount?.takeIf { n -> n > 0 }?.let { n -> strings(Str.recommend_named_peaks, n) },
                storageSize(r.downloadBytes, strings)).joinToString(" · ")
            RecommendationView(strings(Str.recommend_view_title, roundedDistance(r.reachM, state, strings)), strings(Str.recommend_view_body),
                listOf(RecommendedArea(strings(Str.recommend_view_action), detail, state.isPaused(it)) { m -> m.downloadView(r) }))
        }
        is AreaRecommendation.Result.Nearest -> r.areas.filterNot { installed(it.region) }.takeIf { it.isNotEmpty() }?.let { list ->
            RecommendationView(strings(Str.recommend_nearest_title), strings(Str.recommend_nearest_body), list.map {
                RecommendedArea(it.region.name, listOf(roundedDistance(it.distanceM, state, strings), size(it.region)).joinToString(" · "), state.isPaused(it.region)) { m -> m.downloadRegion(it.region) }
            })
        }
    }
}

/**
 * The recommendation as rows: each area with one Download button, then "More areas" and, with [onOnline], "View online". Used on the main view (inside a
 * card, when there is nothing to show) and at the top of Settings › Hiking areas.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecommendationContent(view: RecommendationView, state: PanoramaState, model: PanoramaViewModel, onMore: () -> Unit, modifier: Modifier = Modifier,
                                   onTreks: (() -> Unit)? = null, onOnline: (() -> Unit)? = null) {
    val strings = rememberTrailStrings()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(SimpleSpace.xs)) {
        Text(view.heading, style = MaterialTheme.typography.titleMedium)
        view.body?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        view.areas.forEach { area ->
            Row(Modifier.fillMaxWidth().padding(top = SimpleSpace.xs), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(area.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(area.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                if (view.areas.size == 1) Button(enabled = state.importing == null, onClick = { area.download(model) }) { Text(strings(if (area.paused) Str.resume else Str.download_action)) }
                else FilledTonalButton(enabled = state.importing == null, onClick = { area.download(model) }) { Text(strings(if (area.paused) Str.resume else Str.download_action)) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SimpleSpace.md), itemVerticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onMore, contentPadding = PaddingValues(horizontal = SimpleSpace.none)) { Text(strings(Str.recommend_more_areas)) }
            // Going somewhere else: download a trek's whole route from here (TrekDialog).
            onTreks?.let { TextButton(onClick = it, contentPadding = PaddingValues(horizontal = SimpleSpace.none)) { Text(strings(Str.trek_question)) } }
            // The same mountains without a download.
            onOnline?.let { TextButton(onClick = it, contentPadding = PaddingValues(horizontal = SimpleSpace.none)) { Text(strings(Str.online_open)) } }
        }
        if (onOnline != null) Text(strings(Str.online_shares), Modifier.padding(bottom = SimpleSpace.md), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
