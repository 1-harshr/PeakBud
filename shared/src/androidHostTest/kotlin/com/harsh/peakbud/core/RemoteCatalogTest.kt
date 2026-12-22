package com.harsh.peakbud.core

import com.harsh.peakbud.data.regions.*
import com.harsh.peakbud.platform.HttpConnection
import com.harsh.peakbud.platform.HttpConnector
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okio.Buffer
import okio.BufferedSource
import okio.Path.Companion.toOkioPath
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Areas published on Firebase Hosting after the app was built: fetched, checked, kept for offline use. */
class RemoteCatalogTest {
    private val base = "https://peakbud-test.web.app/catalog/v1/"
    private val id = "nag-tibba-trek"
    private val catalogText = sharedAssets.resolve("regions/catalog.json").readText()
    private val row: JsonObject = kotlinx.serialization.json.Json.parseToJsonElement(catalogText).jsonObject["regions"]!!.jsonArray
        .map { it.jsonObject }.first { it["id"].toString() == "\"$id\"" }

    /** A Hosting site serving [files] by path under [base], with ETags; records every request. */
    private class Site(val files: MutableMap<String, ByteArray>) : HttpConnector {
        val requests = mutableListOf<String>()
        override fun open(url: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): HttpConnection {
            requests += url
            val bytes = files[url]
            val etag = bytes?.let { "\"${it.contentHashCode()}\"" }
            val status = when { bytes == null -> 404; headers["If-None-Match"] == etag -> 304; else -> 200 }
            return object : HttpConnection {
                override val responseCode = status
                override fun header(name: String) = if (name.equals("ETag", true)) etag else null
                override val body: BufferedSource = Buffer().apply { if (status == 200) write(bytes!!) }
                override fun close() {}
            }
        }
    }

    private fun publication(rows: List<JsonObject> = listOf(row), peaks: ByteArray = asset("peaks.json")) = mutableMapOf(
        base + RemoteCatalog.CATALOG to JsonObject(mapOf("schemaVersion" to JsonPrimitive(1), "regions" to JsonArray(rows))).toString().encodeToByteArray(),
        base + "regions/$id/peaks.json" to peaks,
        base + "regions/$id/attribution.txt" to asset("attribution.txt"),
    )
    private fun asset(name: String) = sharedAssets.resolve("regions/$id/$name").readBytes()

    private val directory = Files.createTempDirectory("published").toFile()
    private var clock = 1_000_000_000L
    private val store = RegionStore(directory.resolve("regions"))
    private fun catalog(site: Site) = RemoteCatalog(directory.resolve("published").toOkioPath(), base,
        validate = { store.parse(it, directory.resolve("check").toOkioPath()) }, http = site, now = { clock })

    @Test fun fetchesChecksAndKeepsAPublishedArea() {
        val site = Site(publication())
        val remote = catalog(site)
        assertTrue(remote.sync())
        assertEquals(listOf(id), remote.regions().map { it.id })
        assertArrayEquals(asset("peaks.json"), remote.openAsset("regions/$id/peaks.json")!!.readByteArray())
        assertNull("only published areas' own files", remote.openAsset("regions/kedarkantha-trek/peaks.json"))
        assertNull(remote.openAsset("regions/$id/../catalog.json"))

        // A fresh copy is not checked again; once stale, an unchanged publication costs one request.
        site.requests.clear()
        assertFalse(remote.sync())
        assertTrue(site.requests.isEmpty())
        clock += RemoteCatalog.MAX_AGE_MS
        assertFalse(remote.sync())
        assertEquals(listOf(base + RemoteCatalog.CATALOG), site.requests)

        // A later app start reads the kept copy without the network.
        assertEquals(listOf(id), catalog(Site(mutableMapOf())).regions().map { it.id })
    }

    @Test fun aBadPublicationChangesNothing() {
        val good = publication()
        val remote = catalog(Site(good))
        assertTrue(remote.sync())
        // A peak list that doesn't match its manifest is refused (a phone without a kept copy fetches it).
        val tampered = Site(publication(peaks = "[]".encodeToByteArray()))
        val fresh = RemoteCatalog(directory.resolve("fresh").toOkioPath(), base,
            validate = { store.parse(it, directory.resolve("check").toOkioPath()) }, http = tampered, now = { clock })
        assertThrows(IllegalArgumentException::class.java) { fresh.sync(force = true) }
        assertTrue(fresh.regions().isEmpty())
        assertNull(fresh.openAsset("regions/$id/peaks.json"))
        // Terrain from anywhere but the pinned elevation source.
        val elsewhere = row.toString().replace("https://s3.amazonaws.com/elevation-tiles-prod/skadi/", "https://example.com/skadi/")
        val rogue = Site(publication(rows = listOf(kotlinx.serialization.json.Json.parseToJsonElement(elsewhere).jsonObject)))
        assertThrows(IllegalArgumentException::class.java) { catalog(rogue).sync(force = true) }
        assertEquals(listOf(id), catalog(Site(mutableMapOf())).regions().map { it.id })
    }

    @Test fun withdrawingThePublicationRemovesItsAreas() {
        val site = Site(publication())
        val remote = catalog(site)
        assertTrue(remote.sync())
        site.files.clear()
        assertTrue(remote.sync(force = true))
        assertTrue(remote.regions().isEmpty())
        assertNull(remote.openAsset("regions/$id/peaks.json"))
    }

    @Test fun withoutFirebaseNothingIsFetched() {
        val site = Site(publication())
        val remote = RemoteCatalog(directory.resolve("none").toOkioPath(), null, validate = {}, http = site)
        assertFalse(remote.sync(force = true))
        assertTrue(site.requests.isEmpty())
        assertEquals("https://peakbud-f00.web.app/catalog/v1/", RemoteCatalog.firebaseUrl("peakbud-f00"))
        assertNull(RemoteCatalog.firebaseUrl("evil.com/x"))
        assertNull(RemoteCatalog.firebaseUrl(null))
    }

    @Test fun publishedAreasJoinAndCorrectTheBundledOnes() {
        val bundled = loadCatalog { sharedAssets.resolve(it).inputStream() }
        val published = RegionCatalog.parse(publication().getValue(base + RemoteCatalog.CATALOG).decodeToString())
            .map { it.copy(description = "corrected") } + bundled.first().copy(id = "new-trek")
        val merged = RegionCatalog.merge(bundled, published)
        assertEquals(bundled.size + 1, merged.size)
        assertEquals("corrected", merged.first { it.id == id }.description)
        assertEquals("new-trek", merged.last().id)
    }

    /** The treks in remote/public, as the Hosting site serves them, pass the app's checks and work at every stop. */
    @Test fun thePublishedTreksAreValid() {
        val root = listOf(File("../remote/public/catalog/v1"), File("remote/public/catalog/v1")).first { it.isDirectory }
        val site = Site(root.walkTopDown().filter { it.isFile }.associate { base + it.relativeTo(root).invariantSeparatorsPath to it.readBytes() }.toMutableMap())
        val remote = catalog(site)
        assertTrue(remote.sync())
        val published = remote.regions()
        val bundled = loadCatalog { sharedAssets.resolve(it).inputStream() }.map { it.id }.toSet()
        assertTrue("${published.size} published treks", published.size >= 20)
        for (region in published) {
            val trek = region.trek ?: error("${region.id} is not a trek")
            assertFalse("${region.id} is also bundled", region.id in bundled)
            assertEquals("India", region.country)
            assertTrue("${region.id} is ${region.downloadBytes} bytes", region.offered)
            val pack = store.parse(region.manifest, directory.resolve("check").toOkioPath())
            trek.stops.forEach { stop -> assertTrue("${region.id}: ${stop.name}", pack.canStand(stop.point)) }
            assertEquals(trek.highest.point, pack.viewpoint)
            assertTrue(remote.openAsset("${region.assetDirectory}/peaks.json")!!.readUtf8().length > 2)
        }
    }

    @org.junit.After fun cleanUp() { directory.deleteRecursively() }
}
