package com.harsh.peakbud.ui.system

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.model.Visibility
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.data.regions.CreditsText
import com.harsh.peakbud.data.regions.FarViewPlan
import com.harsh.peakbud.data.regions.PackKind
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.data.settings.HeightFilter
import com.harsh.peakbud.data.settings.LOWEST_PEAKS_M
import com.harsh.peakbud.data.settings.ONLINE_RANGES_KM
import com.harsh.peakbud.data.settings.Preferences
import com.harsh.peakbud.data.settings.ThemeMode
import com.harsh.peakbud.feature.map.downloadText
import com.harsh.peakbud.feature.panorama.*
import com.harsh.peakbud.platform.*
import com.harsh.peakbud.ui.simple.RecommendationView
import com.harsh.peakbud.ui.simple.filterLabel
import com.harsh.peakbud.ui.text.Str
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.text.rememberTrailStrings

/*
 * The app's pages as the system draws them ([NativePageSheet]): what each one shows and does. Every page here returns
 * false where the platform has no pages of its own (Android), and the caller then draws its Material one.
 */

/** What Settings can do besides changing a preference. Areas and credits are Basic's; Classic has its Regions tab for them. */
internal class SettingsActions(
    val update: (Preferences) -> Unit, val online: (Boolean) -> Unit, val tutorial: () -> Unit, val more: () -> Unit = {}, val report: () -> Unit = {}, val policy: () -> Unit = {},
    val credits: () -> Unit = {}, val areas: () -> Unit = {}, val use: (RegionPack) -> Unit = {}, val delete: (RegionPack) -> Unit = {}, val cancelDownload: () -> Unit = {},
    val download: () -> Unit = {},
)

/** Settings: Basic has its areas, which peaks to show and the credits; Classic the demo, more settings and about. */
internal fun NativePageBuilder.settings(state: PanoramaState, recommended: RecommendationView?, version: String?, strings: TrailStrings, does: SettingsActions) {
    val prefs = state.preferences
    val basic = prefs.simpleMode
    section { choice("mode", strings(Str.mode), listOf(true to strings(Str.mode_basic), false to strings(Str.mode_classic)), basic) { does.update(prefs.copy(simpleMode = it)) } }
    section {
        if (basic) choice("peaks", strings(Str.simple_peaks_to_show), HeightFilter.entries.map { it to filterLabel(it, prefs.useFeet, strings) }, prefs.heightFilter) { does.update(prefs.copy(heightFilter = it)) }
        val online = prefs.onlineMode && !prefs.demoMode
        switch("online", strings(Str.online_view), online) { does.online(it) }
        if (online) slider("range", strings(Str.online_range_title),
            ONLINE_RANGES_KM.map { it to if (it == 0) strings(Str.online_range_max_long) else wholeDistance(it * 1_000.0, state, strings) },
            ONLINE_RANGES_KM.indexOf(prefs.onlineRangeKm).coerceAtLeast(0)) { does.update(prefs.copy(onlineRangeKm = it)) }
        if (!basic) slider("lowest", strings(Str.lowest_peak), LOWEST_PEAKS_M.map { it to lowestPeakText(it, prefs, strings) },
            LOWEST_PEAKS_M.indexOf(prefs.lowestPeakM).coerceAtLeast(0)) { does.update(prefs.copy(lowestPeakM = it)) }
    }
    // Also while online: areas are what to take where there is no signal.
    if (basic) section(strings(Str.simple_hiking_areas)) {
        download(state, strings, does.cancelDownload)
        recommended?.takeUnless { it.flat }?.areas?.firstOrNull()?.let { area ->
            item("recommended", area.title, area.detail, button = strings(if (area.paused) Str.resume else Str.download_action), enabled = state.importing == null, onButton = does.download)
        }
        state.packs.filter { it.kind == PackKind.AREA }.forEach { pack ->
            val active = pack.key == state.activePack?.key
            item("area ${pack.key}", pack.name, strings(if (active) Str.in_use else Str.simple_tap_to_use), on = active, delete = strings(Str.delete, pack.name),
                enabled = state.importing == null, onTap = { does.use(pack) }, onDelete = { does.delete(pack) })
        }
        link("areas", strings(Str.simple_browse_areas), onTap = does.areas)
    }
    section(strings(Str.display)) {
        choice("appearance", strings(Str.appearance), ThemeMode.entries.map { it to strings(when (it) { ThemeMode.SYSTEM -> Str.theme_system; ThemeMode.LIGHT -> Str.theme_light; ThemeMode.DARK -> Str.theme_dark }) },
            prefs.themeMode) { does.update(prefs.copy(themeMode = it)) }
        switch("feet", strings(Str.feet_and_miles), prefs.useFeet) { does.update(prefs.copy(useFeet = it)) }
        switch("scale", strings(Str.true_heights), prefs.trueScale) { does.update(prefs.copy(trueScale = it)) }
        if (!basic) link("more", strings(Str.simple_more), onTap = does.more)
    }
    val privacy: NativeRows.() -> Unit = {
        action("policy", strings(Str.privacy_policy), onTap = does.policy)
        switch("diagnostics", strings(Str.send_crash_reports_and_usage), prefs.shareDiagnostics) { does.update(prefs.copy(shareDiagnostics = it)) }
    }
    if (basic) {
        section(strings(Str.simple_help_privacy), footer = strings(Str.helps_fix_problems_your_location_is_never_sent)) {
            action("tutorial", strings(Str.tutorial), onTap = does.tutorial)
            privacy()
        }
        // Licences ask for credit; it lives here, never on the main view.
        section { link("credits", strings(Str.map_credits), onTap = does.credits) }
        return
    }
    section(strings(Str.help)) {
        action("tutorial", strings(Str.tutorial), onTap = does.tutorial)
        switch("demo", strings(Str.demo_mode), prefs.demoMode) { does.update(prefs.copy(demoMode = it)) }
    }
    section(strings(Str.privacy), footer = strings(Str.helps_fix_problems_your_location_is_never_sent), rows = privacy)
    section(strings(Str.about), footer = strings(Str.peak_visibility_is_worked_out_from_maps_clouds_trees_location_errors_and_nea)) {
        text("developer", strings(Str.developed_by), detail = version?.let { strings(Str.app_version, it) })
        action("report", strings(Str.report_an_issue), onTap = does.report)
    }
}

/** Classic's rarely needed settings, on a page of their own. */
internal fun NativePageBuilder.moreSettings(prefs: Preferences, strings: TrailStrings, update: (Preferences) -> Unit) {
    section {
        switch("maybe", strings(Str.show_maybe_visible_peaks), prefs.showUncertain) { update(prefs.copy(showUncertain = it)) }
        switch("tilt", strings(Str.follow_phone_tilt), prefs.followTilt) { update(prefs.copy(followTilt = it)) }
    }
    section {
        slider("height", strings(Str.phone_height), PHONE_HEIGHTS_M.map { it to strings(Str.phone_height_value, it) }, nearestPhoneHeight(prefs.phoneHeightM)) { update(prefs.copy(phoneHeightM = it)) }
    }
}

/** Half a metre to three, in steps of ten centimetres. */
internal val PHONE_HEIGHTS_M = (5..30).map { it / 10.0 }
internal fun nearestPhoneHeight(metres: Double) = PHONE_HEIGHTS_M.indices.minBy { kotlin.math.abs(PHONE_HEIGHTS_M[it] - metres) }

private fun NativeRows.download(state: PanoramaState, strings: TrailStrings, cancel: () -> Unit) {
    if (state.importing != null) progress("download", downloadText(state, strings), state.importPercent?.let { it / 100f }, strings(Str.cancel), buttonEnabled = !state.cancelling, onButton = cancel)
}

/** Settings and, on top of it, what its rows open. [onCredits] and the rest after it are Basic's. */
@Composable
internal fun NativeSettings(state: PanoramaState, model: PanoramaViewModel, recommended: RecommendationView?, onClose: () -> Unit, onTutorial: () -> Unit,
                            onCredits: () -> Unit = {}, onAreas: () -> Unit = {}, onUse: (RegionPack) -> Unit = {}, onDelete: (RegionPack) -> Unit = {}): Boolean {
    if (LocalNativeUi.current == null) return false
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    var more by rememberSaveable { mutableStateOf(false) }
    val does = SettingsActions(update = model::updatePreferences, online = { if (it) model.goOnline() else model.goOffline() }, tutorial = onTutorial, more = { more = true },
        report = { platform.openEmail(strings(Str.support_email), strings(Str.support_subject)) }, policy = { platform.openWebPage(strings(Str.privacy_policy_url)) }, credits = onCredits, areas = onAreas, use = onUse, delete = onDelete,
        cancelDownload = model::cancelImport, download = { recommended?.areas?.firstOrNull()?.download?.invoke(model) })
    NativePageSheet(strings(Str.settings), onClose, done = true) { settings(state, recommended, platform.appVersion, strings, does) }
    if (more) NativePageSheet(strings(Str.simple_more), onClose = { more = false }) { moreSettings(state.preferences, strings, model::updatePreferences) }
    return true
}

/** Map and peak credits: the readable ones first, the full record (file URLs, hashes) on request where there is one ([record]). */
@Composable
internal fun NativeCredits(text: String, record: Boolean, onClose: () -> Unit): Boolean {
    if (LocalNativeUi.current == null) return false
    val strings = rememberTrailStrings()
    var full by remember(text) { mutableStateOf(false) }
    return NativePageSheet(strings(Str.map_and_peak_credits), onClose) {
        section { body("credits", if (full || !record) text else CreditsText.readable(text)) }
        if (record) section { action("record", strings(if (full) Str.credits_show_summary else Str.credits_show_full_record)) { full = !full } }
    }
}

/** Browse the catalogue: [regions] are what [query] finds, the closest first. */
@Composable
internal fun NativeAreas(state: PanoramaState, regions: List<CatalogRegion>, installed: (CatalogRegion) -> RegionPack?, query: String, onQuery: (String) -> Unit,
                         onClose: () -> Unit, onUse: (RegionPack) -> Unit, onDownload: (CatalogRegion) -> Unit, onCancel: () -> Unit): Boolean {
    if (LocalNativeUi.current == null) return false
    val strings = rememberTrailStrings()
    return NativePageSheet(strings(Str.simple_browse_areas), onClose, search = NativeSearch(strings(Str.search_keywords), query).also { it.onQuery = onQuery }) {
        section { download(state, strings, onCancel) }
        section {
            if (regions.isEmpty()) text("none", strings(Str.no_hiking_areas_match, query))
            regions.forEach { region ->
                val pack = installed(region)
                val detail = if (region.trek != null) trekSubtitle(region, strings) else listOf(region.country, storageSize(region.downloadBytes, strings)).joinToString(" · ")
                val downloading = state.downloadingRegionId == region.id
                val button = when {
                    downloading -> null
                    pack != null -> strings(if (pack.key == state.activePack?.key) Str.in_use else Str.use)
                    else -> strings(if (state.isPaused(region)) Str.resume else Str.download_action)
                }
                item(region.id, region.name, detail, busy = downloading, enabled = pack != null || state.importing == null,
                    button = button, buttonLabel = button?.let { "$it, ${region.name}" }, onButton = { if (pack != null) onUse(pack) else onDownload(region) })
            }
        }
    }
}

/** What Classic says about [peak], and the ways on from it. */
@Composable
internal fun NativePeak(peak: PeakView, state: PanoramaState, onClose: () -> Unit, onHome: (() -> Unit)?, onCamera: (() -> Unit)?, onMaps: () -> Unit, onStop: (() -> Unit)?): Boolean {
    if (LocalNativeUi.current == null) return false
    val strings = rememberTrailStrings()
    return NativePageSheet(peak.peak.name, onClose, brief = true) {
        section {
            text("height", peak.peak.publishedHeightM?.let { height(it, state, strings) }
                ?: peak.geometryHeightM?.let { strings(Str.approximate_height, height(it, state, strings)) } ?: strings(Str.height_unknown), strong = true,
                detail = listOf(strings(Str.away, distance(peak.distanceM, state, strings)), strings(Str.bearing_with_cardinal, peak.bearingDeg.toInt(), cardinal(peak.bearingDeg, strings))).joinToString(" · "))
            // In view needs no explaining; anything else says why.
            if (peak.visibility != Visibility.TERRAIN_VISIBLE) body("reason", peakReason(peak, strings))
        }
        section {
            onHome?.let { action("home", strings(Str.show_on_home), onTap = it) }
            onCamera?.let { action("camera", strings(Str.find_in_camera), onTap = it) }
            action("maps", strings(Str.open_in_maps), onTap = onMaps)
            // The focused peak stays ringed until it is let go here.
            onStop?.let { action("stop", strings(Str.stop_showing), onTap = it) }
        }
        section {
            if (peak.visibility == Visibility.TERRAIN_VISIBLE) body("reason", peakReason(peak, strings))
            peak.elevationDeg?.let { body("angle", angleText(it, strings)) }
            body("source", strings(Str.nsource, coordinate(peak.peak.point.latitude), coordinate(peak.peak.point.longitude), peak.peak.source))
            peak.geometryHeightM?.let { body("ground", strings(Str.the_map_puts_the_ground_here_at_the_official_summit_height_may_differ, height(it, state, strings))) }
        }
    }
}

/** Home's "Location details". */
@Composable
internal fun NativeLocationDetails(state: PanoramaState, onLocate: () -> Unit, onClose: () -> Unit): Boolean {
    if (LocalNativeUi.current == null) return false
    val strings = rememberTrailStrings()
    val platform = LocalPlatformServices.current
    return NativePageSheet(strings(Str.location_details), onClose, brief = true) {
        section {
            body("status", locationStatus(state, strings))
            state.compassStatus?.let { body("compass", it) }
            locationLines(state, strings).forEachIndexed { index, line -> body("line $index", line) }
        }
        section {
            if (!state.followingGps && !state.isDemo) action("locate", strings(Str.use_my_location), onTap = onLocate)
            if (state.gpsStatus == strings(Str.location_is_off_turn_it_on_in_android_settings)) action("settings", strings(Str.open_location_settings), onTap = platform::openLocationSettings)
        }
    }
}

/** A trek before it is downloaded: its stops, and the distant mountains as an option once [working] is done. */
@Composable
internal fun NativeTrek(region: CatalogRegion, state: PanoramaState, working: Boolean, far: String?, withFar: Boolean, onFar: (Boolean) -> Unit, download: String,
                        onDownload: () -> Unit, onClose: () -> Unit): Boolean {
    if (LocalNativeUi.current == null) return false
    val strings = rememberTrailStrings()
    val trek = region.trek ?: return true
    return NativePageSheet(region.name, onClose) {
        section { body("about", strings(Str.trek_dialog_body, trek.area)) }
        section {
            trek.stops.forEachIndexed { index, stop -> text("stop $index", stop.name, com.harsh.peakbud.ui.simple.groupedHeight(stop.elevationM, state.preferences.useFeet, strings), strong = stop == trek.highest) }
        }
        section(footer = far) {
            if (working) progress("far", strings(Str.trek_far_working), null)
            else if (far != null) switch("far", strings(Str.trek_far_title), withFar, onChange = onFar)
        }
        section { action("download", download, enabled = state.importing == null && !working, strong = true, onTap = onDownload) }
    }
}

/** What may be seen from [area] that isn't on this phone. */
@Composable
internal fun NativeExtendView(area: RegionPack, plan: FarViewPlan?, working: Boolean, reach: String?, onClose: () -> Unit, onDownload: (FarViewPlan) -> Unit): Boolean {
    if (LocalNativeUi.current == null) return false
    val strings = rememberTrailStrings()
    return NativePageSheet(strings(Str.extend_view), onClose, brief = true) {
        if (working) section { progress("working", strings(Str.extend_view_working, area.name), null) }
        else if (plan == null) section { body("nothing", strings(Str.extend_view_nothing_missing, area.name)) }
        else {
            section(footer = strings(Str.extend_view_clear_days)) {
                body("intro", strings(Str.extend_view_intro, area.name, reach.orEmpty()))
                text("size", strings(if (plan.exactSize) Str.extend_view_size else Str.extend_view_size_estimate, storageSize(plan.downloadBytes, strings), storageSize(plan.installedBytes, strings)), strong = true)
            }
            section { action("download", strings(Str.extend_view_action), strong = true) { onDownload(plan) } }
        }
    }
}
