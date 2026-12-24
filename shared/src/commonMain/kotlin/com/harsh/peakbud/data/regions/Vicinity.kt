package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.data.terrain.HgtTerrain
import com.harsh.peakbud.platform.*
import kotlin.math.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Location-aware downloads: suggest catalogue areas near the user, and plan a small "around me" pack instead of a whole
 * state-sized one.
 *
 * An around-me pack only uses terrain tiles whose download and file checksums are already pinned in the shipped catalogue,
 * so it keeps the same integrity guarantees as every other built-in download. Its peaks are the catalogue's bundled peaks
 * that fall inside the pack. Places outside catalogue coverage get suggestions only.
 */
object Vicinity {
    const val RADIUS_M = 30_000.0
    private const val OBSERVER_HALF_DEG = .03  // roughly 3 km to walk around before the pack no longer covers you

    data class Suggestion(val region: CatalogRegion, val distanceM: Double)

    /**
     * Catalogue areas ordered by distance from [point] to their supported viewpoints: 0 inside the observer box or
     * anywhere a full view fits on the area's terrain (see [RegionPack.canStand]), so the area you are in reads "You're here".
     * Ties go to areas before treks: a trek's wide terrain covers towns far from its route (Mussoorie is not "Kedarkantha trek").
     */
    fun suggestions(point: GeoPoint, catalog: List<CatalogRegion>, limit: Int = 3): List<Suggestion> =
        catalog.filter { it.offered }.map { region ->
            val distance = distanceTo(point, observerBounds(region))
            Suggestion(region, if (distance > 0 && standingBounds(region)?.contains(point) == true) 0.0 else distance)
        }.sortedWith(compareBy({ it.distanceM }, { it.region.trek != null })).take(limit)

    /** A plan for a pack centred on [point], or null if any needed tile is not pinned in the catalogue. */
    /** [readAsset] reads a bundled text asset such as "regions/jharkhand/peaks.json". */
    fun plan(point: GeoPoint, catalog: List<CatalogRegion>, readAsset: (String) -> String, placeName: String? = null): CatalogRegion? {
        val observer = GeoBounds(point.latitude - OBSERVER_HALF_DEG, point.longitude - OBSERVER_HALF_DEG,
            point.latitude + OBSERVER_HALF_DEG, point.longitude + OBSERVER_HALF_DEG)
        if (observer.south <= -55 || observer.north >= 59) return null
        // Same coverage rule the store enforces: every tile touched by the observer box plus the viewing radius.
        val angular = toDegrees(RADIUS_M / 6371008.8) + 1.0 / 3600
        val margin = angular / cos(toRadians(max(abs(observer.south), abs(observer.north)) + angular))
        val lats = floor(observer.south - angular).toInt()..floor(observer.north + angular).toInt()
        val lons = floor(observer.west - margin).toInt()..floor(observer.east + margin).toInt()
        val tiles = ArrayList<CatalogTile>(); val records = ArrayList<JsonElement>(); val sources = LinkedHashSet<CatalogRegion>()
        for (lat in lats) for (lon in lons) {
            val path = "terrain/${HgtTerrain.tileName(lat, lon)}"
            val source = catalog.firstOrNull { region -> region.tiles.any { it.path == path } } ?: return null
            tiles += source.tiles.first { it.path == path }
            records += fileRecord(source, path) ?: return null
            sources += source
        }
        val terrain = GeoBounds(lats.first.toDouble(), lons.first.toDouble(), lats.last + 1.0, lons.last + 1.0)
        val peaks = peaksInside(terrain, sources) { readAsset("${it.assetDirectory}/peaks.json") }
        val id = "nearby-" + code(point.latitude, "n", "s", 2) + "-" + code(point.longitude, "e", "w", 3)
        val name = placeName?.let { "Around $it" } ?: formatUs("Around %.2f° %s, %.2f° %s",
            abs(point.latitude), if (point.latitude >= 0) "N" else "S", abs(point.longitude), if (point.longitude >= 0) "E" else "W")
        val attribution = buildString {
            append("PeakBud nearby area around ${formatUs("%.4f, %.4f", point.latitude, point.longitude)}\n")
            append("Built on this device from catalogue terrain tiles and peak snapshots of: ${sources.joinToString { it.name }}.\n")
            append("Peaks are the catalogue's bundled records inside this area. Credits of the source areas follow.\n\n")
            sources.forEach { append(readAsset("${it.assetDirectory}/attribution.txt")).append("\n") }
        }
        records += buildJsonObject { put("path", "peaks.json"); put("size", peaks.size); put("sha256", sha256(peaks)) }
        val credits = attribution.encodeToByteArray()
        records += buildJsonObject { put("path", "attribution.txt"); put("size", credits.size); put("sha256", sha256(credits)) }
        val manifest = buildJsonObject {
            put("schemaVersion", 1); put("id", id); put("name", name); put("version", "1")
            put("horizontalCrs", "EPSG:4326"); put("verticalDatum", "EGM96")
            put("observerBounds", bounds(observer)); put("terrainBounds", bounds(terrain)); put("radiusM", RADIUS_M)
            put("viewpoint", buildJsonObject { put("latitude", point.latitude); put("longitude", point.longitude); put("headingDeg", 0) })
            put("source", "Mapzen/Tilezen Skadi; GeoNames CC BY 4.0"); put("preparedAt", todayIsoDate()); put("files", JsonArray(records))
        }
        return CatalogRegion(id, name, "Near you", "Terrain and peaks within ${(RADIUS_M / 1000).toInt()} km of where you are",
            "nearby/$id", tiles, manifest.toString()).also { region ->
            generatedLock.withLock { generated[region.assetDirectory] = mapOf("peaks.json" to peaks, "attribution.txt" to credits) }
        }
    }

    /** Generated peaks/credits for planned packs, served to the installer in place of bundled assets. */
    private val generated = HashMap<String, Map<String, ByteArray>>()
    private val generatedLock = Lock()
    fun generatedAsset(path: String): ByteArray? = generatedLock.withLock { generated[path.substringBeforeLast('/')]?.get(path.substringAfterLast('/')) }

    private fun peaksInside(bounds: GeoBounds, sources: Set<CatalogRegion>, peakJson: (CatalogRegion) -> String): ByteArray {
        val seen = HashSet<String>(); val out = ArrayList<JsonElement>()
        for (source in sources) {
            val rows = parseJsonArray(peakJson(source))
            for (i in 0 until rows.size) {
                val row = rows.getJsonObject(i)
                val lat = row.getDouble("latitude"); val lon = row.getDouble("longitude")
                if (lat in bounds.south..bounds.north && lon in bounds.west..bounds.east && seen.add(row.getString("id"))) out += row
            }
        }
        return JsonArray(out).toPrettyString().encodeToByteArray()
    }

    private fun fileRecord(source: CatalogRegion, path: String): JsonObject? {
        val files = parseJsonObject(source.manifest).getJsonArray("files")
        for (i in 0 until files.size) if (files.getJsonObject(i).getString("path") == path) return files.getJsonObject(i)
        return null
    }
    private fun observerBounds(region: CatalogRegion) = parseJsonObject(region.manifest).getJsonObject("observerBounds").let {
        GeoBounds(it.getDouble("south"), it.getDouble("west"), it.getDouble("north"), it.getDouble("east"))
    }
    private fun standingBounds(region: CatalogRegion): GeoBounds? {
        val manifest = parseJsonObject(region.manifest)
        val terrain = manifest.getJsonObject("terrainBounds").let { GeoBounds(it.getDouble("south"), it.getDouble("west"), it.getDouble("north"), it.getDouble("east")) }
        return standingArea(terrain, manifest.getDouble("radiusM"))?.takeIf { tilesComplete(terrain) { name -> region.tiles.any { it.path == "terrain/$name" } } }
    }
    private fun distanceTo(point: GeoPoint, box: GeoBounds): Double {
        if (box.contains(point)) return 0.0
        val nearest = GeoPoint(point.latitude.coerceIn(box.south, box.north), point.longitude.coerceIn(box.west, box.east))
        return Geography.distance(point, nearest)
    }
    internal fun bounds(b: GeoBounds) = buildJsonObject { put("south", b.south); put("west", b.west); put("north", b.north); put("east", b.east) }
    private fun code(value: Double, positive: String, negative: String, digits: Int) =
        (if (value >= 0) positive else negative) + formatUs("%0${digits + 3}.2f", abs(value)).replace(".", "")
}
