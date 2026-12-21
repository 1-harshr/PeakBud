package com.harsh.peakbud

import androidx.test.platform.app.InstrumentationRegistry
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.data.regions.RegionStore
import com.harsh.peakbud.platform.AppGraph
import java.security.MessageDigest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.buffer
import okio.sink
import org.junit.rules.ExternalResource

/**
 * Prepares a clean emulator for UI tests without network or sensors: grants [permissions], marks the tutorial seen,
 * switches to Full mode (the tests cover Full's controls; a fresh install would start in Simple),
 * and installs and selects a small offline region (flat terrain, two peaks), so Home shows its region controls.
 * Afterwards the region is removed and the previous selection restored. Use with a lower rule order than the
 * activity rule, so the app starts with the region selected.
 */
class TestRegionRule(private vararg val permissions: String = arrayOf("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "CAMERA")) : ExternalResource() {
    private val store by lazy { RegionStore(AppGraph.services.storageDir.resolve("regions")) }
    private var previousRegion: String? = null
    private var previousSimple = false
    lateinit var pack: RegionPack
        private set

    override fun before() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        permissions.forEach {
            instrumentation.uiAutomation.executeShellCommand("pm grant ${instrumentation.targetContext.packageName} android.permission.$it").use { descriptor ->
                java.io.FileInputStream(descriptor.fileDescriptor).use { stream -> stream.readBytes() }
            }
        }
        store.installed().filter { it.id == ID }.forEach(store::delete)
        pack = install()
        runBlocking {
            previousRegion = AppGraph.settings.selectedRegion.first()
            AppGraph.settings.markTutorialSeen()
            val preferences = AppGraph.settings.preferences.first()
            previousSimple = preferences.simpleMode
            AppGraph.settings.update(preferences.copy(simpleMode = false))
            AppGraph.settings.selectRegion(pack.key)
        }
    }

    override fun after() {
        runBlocking {
            AppGraph.settings.selectRegion(previousRegion)
            AppGraph.settings.update(AppGraph.settings.preferences.first().copy(simpleMode = previousSimple))
        }
        runCatching { store.delete(pack) }
    }

    private fun install(): RegionPack {
        val peaks = """[
            {"id":"test:1","name":"Test North Peak","latitude":45.52,"longitude":10.5,"elevationM":0,"source":"Test"},
            {"id":"test:2","name":"Test East Peak","latitude":45.5,"longitude":10.53,"elevationM":0,"source":"Test"}
        ]""".encodeToByteArray()
        val attribution = "PeakBud UI test region: synthetic flat terrain.\n".encodeToByteArray()
        // One flat 1 arc-second tile of zeros: N45E010.
        val tileSize = 3601L * 3601 * 2
        val zeros = ByteArray(tileSize.toInt())
        val files = listOf("peaks.json" to peaks, "attribution.txt" to attribution, "terrain/N45E010.hgt" to zeros)
        val manifest = """{
            "schemaVersion": 1, "verticalDatum": "EGM96", "horizontalCrs": "EPSG:4326",
            "id": "$ID", "name": "Test Flats", "version": "1", "source": "Test",
            "terrainBounds": {"south": 45, "west": 10, "north": 46, "east": 11},
            "observerBounds": {"south": 45.45, "west": 10.45, "north": 45.55, "east": 10.55},
            "radiusM": 5000, "viewpoint": {"latitude": 45.5, "longitude": 10.5, "headingDeg": 0},
            "files": [${files.joinToString(",") { (path, bytes) -> """{"path":"$path","size":${bytes.size},"sha256":"${sha256(bytes)}"}""" }}]
        }"""
        return store.installPrepared(manifest) { staging, _ ->
            for ((path, bytes) in files) {
                val target = staging.resolve(path)
                target.parent!!.toFile().mkdirs()
                target.toFile().sink().buffer().use { it.write(bytes) }
            }
        }
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object { const val ID = "ui-test-flats" }
}
