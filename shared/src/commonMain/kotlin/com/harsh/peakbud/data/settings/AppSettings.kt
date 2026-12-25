package com.harsh.peakbud.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import kotlinx.coroutines.flow.map
import androidx.datastore.preferences.core.Preferences as StoredPreferences

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * The Simple UI's peak filter by summit height relative to where you stand: every visible peak, only those higher than
 * you, or only those at least [minAboveM] above you. Null [minAboveM] means no height limit.
 */
enum class HeightFilter(val minAboveM: Double?) { ALL_VISIBLE(null), HIGHER(0.0), MUCH_HIGHER(500.0) }

data class Preferences(val useFeet: Boolean = false, val showUncertain: Boolean = true, val phoneHeightM: Double = 1.6, val demoMode: Boolean = false, val shareDiagnostics: Boolean = true, val themeMode: ThemeMode = ThemeMode.SYSTEM,
                       /** Home moves up and down as the raised phone tilts, while it follows the phone's direction. */
                       val followTilt: Boolean = true,
                       /**
                        * Simple mode: only the peaks that are in view, with the detail and tools of Classic tucked away. Called
                        * "Basic" on screen. Everyone starts in it (see AppSettings.SIMPLE); the choice is at the top of Settings.
                        */
                       val simpleMode: Boolean = false,
                       /** Simple UI: which visible peaks to show by height (Nearby peaks sheet). */
                       val heightFilter: HeightFilter = HeightFilter.HIGHER,
                       /** Home draws heights at their true angles (same scale as across), instead of stretching them to fit. */
                       val trueScale: Boolean = false,
                       /** Online mode: the view from anywhere, with terrain streamed over the internet instead of a downloaded area. */
                       val onlineMode: Boolean = false,
                       /** How far the online view looks, in km, one of [ONLINE_RANGES_KM]; 0 for as far as can be seen. */
                       val onlineRangeKm: Int = 0,
                       /** Classic leaves out peaks lower than this, one of [LOWEST_PEAKS_M]; 0 shows them all. */
                       val lowestPeakM: Int = 0)

/** The heights Classic can start naming peaks from, in metres; 0 is no limit. */
val LOWEST_PEAKS_M = (0..8_000 step 500).toList()

/**
 * The online view distances to choose from, shortest first; the last (0) is as far as can be seen. None is shorter than
 * the ground always read at full detail (OnlineDetail.NEAR_M).
 */
val ONLINE_RANGES_KM = listOf(30, 50, 75, 100, 150, 200, 0)

/** How long someone uses Basic, app open and in front of them, before it offers Classic: once, ever. */
const val CLASSIC_OFFER_MINUTES = 22

/** Hints that teach a gesture and go away for good once the user has done it. */
object Hint {
    /** "drag to look around" in the Home skyline caption. */
    const val DRAG_SKYLINE = "drag-skyline"
    /** The coverage map's "tap tiles to select" hint. */
    const val MAP_SELECT = "map-select"
    /** Basic's offer to try Classic: made, or not needed because they have been there. */
    const val TRY_CLASSIC = "try-classic"
    /** Home's offer of distant terrain for one area, dismissed with "not now". */
    fun farView(areaKey: String) = "far-offer:$areaKey"
    /** The [n]th time Home's offer of distant terrain was closed for one area (see PanoramaViewModel.dismissFarOffer). */
    fun farViewClosed(areaKey: String, n: Int) = "far-offer-closed-$n:$areaKey"
}

/** [store] must be the process-wide instance for its file (DataStore forbids two). See AppGraph. */
class AppSettings(private val store: DataStore<StoredPreferences>) {
    val preferences = store.data.map { Preferences(it[FEET] ?: false, it[UNCERTAIN] ?: true, it[HEIGHT]?.takeIf { h -> h.isFinite() && h in .5..3.0 } ?: 1.6, it[DEMO] ?: false, it[DIAGNOSTICS] ?: true, runCatching { ThemeMode.valueOf(it[THEME] ?: "SYSTEM") }.getOrDefault(ThemeMode.SYSTEM), it[FOLLOW_TILT] ?: true,
        it[SIMPLE] ?: true,
        runCatching { HeightFilter.valueOf(it[HEIGHT_FILTER] ?: "HIGHER") }.getOrDefault(HeightFilter.HIGHER),
        it[TRUE_SCALE] ?: false, it[ONLINE] ?: false,
        it[ONLINE_RANGE]?.takeIf { km -> km in ONLINE_RANGES_KM } ?: 0,
        it[LOWEST_PEAK]?.takeIf { m -> m in LOWEST_PEAKS_M } ?: 0) }
    val selectedRegion = store.data.map { it[REGION] }
    /** Whether the first-run tutorial was finished or skipped. Its own key, so preference updates never reset it. */
    val tutorialSeen = store.data.map { it[TUTORIAL_SEEN] ?: false }
    suspend fun markTutorialSeen() { store.edit { it[TUTORIAL_SEEN] = true } }
    /** One-time hints already dismissed by use (see [Hint]); its own key, like [tutorialSeen]. */
    val hintsSeen = store.data.map { it[HINTS_SEEN].orEmpty() }
    suspend fun markHintSeen(hint: String) { store.edit { it[HINTS_SEEN] = it[HINTS_SEEN].orEmpty() + hint } }
    /** Basic has been used for [CLASSIC_OFFER_MINUTES], over any number of launches, and Classic is still new to them. */
    val classicOfferDue = store.data.map { (it[BASIC_MINUTES] ?: 0) >= CLASSIC_OFFER_MINUTES && Hint.TRY_CLASSIC !in it[HINTS_SEEN].orEmpty() }
    suspend fun addBasicMinute() { store.edit { it[BASIC_MINUTES] = ((it[BASIC_MINUTES] ?: 0) + 1).coerceAtMost(CLASSIC_OFFER_MINUTES) } }
    suspend fun selectRegion(key: String?) { store.edit { if (key == null) it.remove(REGION) else it[REGION] = key } }
    suspend fun update(value: Preferences) {
        store.edit {
            it[FEET] = value.useFeet; it[UNCERTAIN] = value.showUncertain; it[HEIGHT] = value.phoneHeightM; it[DEMO] = value.demoMode; it[DIAGNOSTICS] = value.shareDiagnostics; it[THEME] = value.themeMode.name; it[FOLLOW_TILT] = value.followTilt; it[SIMPLE] = value.simpleMode; it[HEIGHT_FILTER] = value.heightFilter.name; it[TRUE_SCALE] = value.trueScale; it[ONLINE] = value.onlineMode; it[ONLINE_RANGE] = value.onlineRangeKm; it[LOWEST_PEAK] = value.lowestPeakM
            if (!value.simpleMode) it[HINTS_SEEN] = it[HINTS_SEEN].orEmpty() + Hint.TRY_CLASSIC
        }
    }
    companion object {
        /** File name inside the platform's DataStore directory; Android keeps the name its earlier versions used. */
        const val FILE_NAME = "peakbud.preferences_pb"
        private val THEME = stringPreferencesKey("appearance")
        private val FEET = booleanPreferencesKey("feet")
        private val UNCERTAIN = booleanPreferencesKey("uncertain")
        private val HEIGHT = doublePreferencesKey("phone-height")
        private val REGION = stringPreferencesKey("selected-region")
        private val DEMO = booleanPreferencesKey("demo-mode")
        private val DIAGNOSTICS = booleanPreferencesKey("share-diagnostics")
        private val FOLLOW_TILT = booleanPreferencesKey("follow-tilt")
        /**
         * Not the earlier "simple-mode": that was saved as off along with any other setting, chosen or not, so it says
         * nothing about what the person wants. Everyone starts in Simple once; what they pick from then on is kept.
         */
        private val SIMPLE = booleanPreferencesKey("simple-interface")
        private val HEIGHT_FILTER = stringPreferencesKey("height-filter")
        private val TRUE_SCALE = booleanPreferencesKey("true-scale")
        private val ONLINE = booleanPreferencesKey("online-mode")
        private val ONLINE_RANGE = intPreferencesKey("online-range-km")
        private val LOWEST_PEAK = intPreferencesKey("lowest-peak-m")
        private val TUTORIAL_SEEN = booleanPreferencesKey("tutorial-seen")
        private val BASIC_MINUTES = intPreferencesKey("basic-minutes")
        private val HINTS_SEEN = stringSetPreferencesKey("hints-seen")
    }
}
