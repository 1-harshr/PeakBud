package com.harsh.peakbud.ui.system

import com.harsh.peakbud.core.model.GeoPoint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.data.settings.HeightFilter
import com.harsh.peakbud.data.settings.Preferences
import com.harsh.peakbud.data.settings.ThemeMode
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.platform.*
import com.harsh.peakbud.resources.*
import com.harsh.peakbud.ui.text.TrailStrings
import okio.Path.Companion.toPath
import org.junit.Assert.*
import org.junit.Test

class SystemPagesTest {
    private val strings = TrailStrings.Default
    private var saved: Preferences? = null
    private val opened = mutableListOf<String>()
    private val pack = RegionPack("/regions/a".toPath(), "a", "Poon Hill", "1", GeoBounds(28.0, 83.0, 29.0, 84.0), GeoBounds(28.0, 83.0, 29.0, 84.0), 30_000.0,
        GeoPoint(28.5, 83.5), 0.0, "test", emptyList())

    private fun page(prefs: Preferences, state: PanoramaState = PanoramaState()): NativePage {
        val does = SettingsActions(update = { saved = it }, online = { opened += "online $it" }, tutorial = { opened += "tutorial" }, more = { opened += "more" }, report = { opened += "report" }, policy = { opened += "policy" },
            credits = { opened += "credits" }, areas = { opened += "areas" }, use = { opened += "use ${it.id}" }, delete = { opened += "delete ${it.id}" })
        return nativePage("Settings", {}) { settings(state.copy(preferences = prefs), null, "1.0", strings, does) }
    }
    private val NativePage.ids get() = sections.flatMap { it.rows }.map { it.id }
    private fun NativePage.row(id: String) = sections.flatMap { it.rows }.single { it.id == id }

    @Test fun eachModeHasItsOwnRows() {
        assertEquals(listOf("mode", "peaks", "online", "areas", "appearance", "feet", "scale", "tutorial", "policy", "diagnostics", "credits"), page(Preferences(simpleMode = true)).ids)
        assertEquals(listOf("mode", "online", "lowest", "appearance", "feet", "scale", "more", "tutorial", "demo", "policy", "diagnostics", "developer", "report"), page(Preferences(simpleMode = false)).ids)
    }

    @Test fun thePrivacyPolicyOpensInBothModes() {
        for (simple in listOf(true, false)) page(Preferences(simpleMode = simple)).actions.getValue("policy").onTap()
        assertEquals(listOf("policy", "policy"), opened)
    }

    @Test fun viewDistanceShowsOnlyOnline() {
        assertFalse("range" in page(Preferences(simpleMode = true)).ids)
        val online = page(Preferences(simpleMode = true, onlineMode = true, onlineRangeKm = 75))
        assertEquals(2, online.row("range").selected)
        online.actions.getValue("range").onChoose(0)
        assertEquals(30, saved?.onlineRangeKm)
        assertFalse(page(Preferences(simpleMode = false, onlineMode = true, demoMode = true)).row("online").on)
    }

    @Test fun peaksCanBeHiddenBelowAHeight() {
        val page = page(Preferences(simpleMode = false, lowestPeakM = 5_000))
        assertEquals("5,000 m", page.row("lowest").options[page.row("lowest").selected])
        page.actions.getValue("lowest").onChoose(0)
        assertEquals(0, saved?.lowestPeakM)
        assertEquals("16,400 ft", page(Preferences(simpleMode = false, useFeet = true)).row("lowest").options[10])
    }

    @Test fun rowsChangeTheirOwnSettingOnly() {
        val prefs = Preferences(simpleMode = true, useFeet = true)
        val page = page(prefs)
        page.actions.getValue("mode").onChoose(1); assertEquals(prefs.copy(simpleMode = false), saved)
        page.actions.getValue("peaks").onChoose(HeightFilter.ALL_VISIBLE.ordinal); assertEquals(prefs.copy(heightFilter = HeightFilter.ALL_VISIBLE), saved)
        page.actions.getValue("appearance").onChoose(ThemeMode.DARK.ordinal); assertEquals(prefs.copy(themeMode = ThemeMode.DARK), saved)
        page.actions.getValue("feet").onSwitch(false); assertEquals(prefs.copy(useFeet = false), saved)
        page.actions.getValue("scale").onSwitch(!prefs.trueScale); assertEquals(prefs.copy(trueScale = !prefs.trueScale), saved)
        page.actions.getValue("diagnostics").onSwitch(!prefs.shareDiagnostics); assertEquals(prefs.copy(shareDiagnostics = !prefs.shareDiagnostics), saved)
        page.actions.getValue("credits").onTap(); page.actions.getValue("online").onSwitch(true)
        assertEquals(listOf("credits", "online true"), opened)
    }

    @Test fun areasCanBeUsedAndDeletedButNotDuringADownload() {
        val page = page(Preferences(simpleMode = true), PanoramaState(packs = listOf(pack)))
        val id = page.ids.single { it.startsWith("area ") }
        assertTrue(page.row(id).enabled)
        page.actions.getValue(id).onTap(); page.actions.getValue(id).onDelete()
        assertEquals(listOf("use a", "delete a"), opened)
        val busy = page(Preferences(simpleMode = true), PanoramaState(packs = listOf(pack), importing = "Poon Hill", importPercent = 40))
        assertFalse(busy.row(id).enabled)
        assertEquals(.4f, busy.row("download").progress!!, .001f)
    }

    @Test fun pagesThatLookTheSameAreEqual() {
        assertEquals(page(Preferences()), page(Preferences()))
        assertNotEquals(page(Preferences()), page(Preferences(useFeet = !Preferences().useFeet)))
    }

    @Test fun standingHeightFindsItsStep() {
        assertEquals(.5, PHONE_HEIGHTS_M.first(), 0.0); assertEquals(3.0, PHONE_HEIGHTS_M.last(), 0.0)
        assertEquals(1.6, PHONE_HEIGHTS_M[nearestPhoneHeight(1.6000000238418579)], 0.0)
    }

    @Test fun theTabBarAccentIsDarkEnoughForGlassOverRidges() {
        val glass = Color(0xFFB4BCC8)
        for (accent in listOf(com.harsh.peakbud.ui.simple.theme.SlateLightColors.primary, com.harsh.peakbud.ui.theme.TrailLightColors.primary)) {
            assertTrue((glass.luminance() + .05f) / (readableOnGlass(accent).luminance() + .05f) >= 4.5f)
        }
        assertEquals(Color.Black, readableOnGlass(Color.Black))
    }

    @Test fun everyFloatingButtonHasASymbol() {
        val icons = listOf(Res.drawable.ic_settings, Res.drawable.ic_search, Res.drawable.ic_share, Res.drawable.ic_fullscreen, Res.drawable.ic_fullscreen_exit, Res.drawable.ic_explore,
            Res.drawable.ic_my_location, Res.drawable.ic_landscape, Res.drawable.ic_circle_view, Res.drawable.ic_photo_camera)
        assertEquals(icons.size, icons.map(::sfSymbol).toSet().size)
    }
}
