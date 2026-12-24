package com.harsh.peakbud.data.download

import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.regions.DownloadArea
import com.harsh.peakbud.data.regions.PackKind
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.platform.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.Path

/**
 * A user-started download, recorded on disk while it runs so that one cut short by the system (the app killed or
 * swiped away mid-download) is offered again on the next launch instead of vanishing. Only what is needed to start it
 * again is kept: the transfers themselves stay resumable in [RegionDownloader]'s directory.
 */
sealed interface ActiveDownload {
    val name: String

    /** A catalogue area or trek, by its catalogue id; [withFar] when its distant mountains were asked for too. */
    data class Region(val id: String, override val name: String, val withFar: Boolean = false) : ActiveDownload
    /** A user-selected area (searched for or picked on the coverage map). */
    data class Area(val area: DownloadArea) : ActiveDownload { override val name: String get() = area.name }
    /** Distant terrain for the installed area [areaKey] ([RegionPack.key]). */
    data class FarView(val areaKey: String, override val name: String) : ActiveDownload

    /** Whether [packs] already hold what this download was for, so a stale record (killed just after installing) is dropped. */
    fun isInstalled(packs: List<RegionPack>): Boolean = when (this) {
        is Region -> packs.any { it.kind == PackKind.AREA && it.id == id }
        is Area -> packs.any { it.kind == PackKind.AREA && it.id == area.packId }
        is FarView -> packs.firstOrNull { it.key == areaKey }.let { area -> area == null || packs.any { it.kind == PackKind.FAR && it.extends == area.id } }
    }

    /** The transfers to throw away when the person declines to carry on; catalogue areas keep theirs behind Resume. */
    fun partialAddresses(): List<String> = when (this) {
        is Area -> area.tiles.map(DownloadArea::tileUrl)
        else -> emptyList()
    }

    fun encode(): String = buildJsonObject {
        put("version", 1)
        when (val d = this@ActiveDownload) {
            is Region -> { put("kind", "region"); put("id", d.id); put("name", d.name); put("far", d.withFar) }
            is FarView -> { put("kind", "far"); put("area", d.areaKey); put("name", d.name) }
            is Area -> {
                val a = d.area
                put("kind", "area"); put("name", a.name); put("latitude", a.point.latitude); put("longitude", a.point.longitude)
                put("observer", bounds(a.observer)); put("terrain", bounds(a.terrain)); put("search", bounds(a.search))
                put("tiles", JsonArray(a.tiles.map(::JsonPrimitive))); put("radiusM", a.radiusM)
            }
        }
    }.toString()

    companion object {
        /** Null for anything unreadable, so a damaged record is dropped rather than blocking the launch. */
        fun decode(text: String): ActiveDownload? = runCatching {
            val o = parseJsonObject(text)
            require(o.getInt("version") == 1)
            val name = o.getString("name").also { require(it.isNotBlank() && it.length <= 200) }
            when (o.getString("kind")) {
                "region" -> Region(o.getString("id"), name, (o["far"] as? JsonPrimitive)?.content == "true")
                "far" -> FarView(o.getString("area"), name)
                "area" -> {
                    val tiles = o.getJsonArray("tiles").map { (it as JsonPrimitive).content }
                    tiles.forEach(DownloadArea::tileUrl)  // validates each name
                    require(tiles.isNotEmpty() && tiles.size <= 64)
                    Area(DownloadArea(GeoPoint(o.getDouble("latitude"), o.getDouble("longitude")), name, bounds(o, "observer"),
                        bounds(o, "terrain"), bounds(o, "search"), tiles, o.getDouble("radiusM")))
                }
                else -> null
            }
        }.getOrNull()

        private fun bounds(b: GeoBounds) = buildJsonObject { put("south", b.south); put("west", b.west); put("north", b.north); put("east", b.east) }
        private fun bounds(o: JsonObject, key: String) = o.getJsonObject(key).let {
            GeoBounds(it.getDouble("south"), it.getDouble("west"), it.getDouble("north"), it.getDouble("east"))
        }
    }
}

/** The one [ActiveDownload] record, in [file]. Writes are atomic (a rename), so a kill never leaves half a record. */
class ActiveDownloadRecord(private val file: Path) {
    fun read(): ActiveDownload? = runCatching { if (file.isFile && file.length() <= 65_536) ActiveDownload.decode(file.readText()) else null }.getOrNull()
    fun write(download: ActiveDownload) {
        file.parent?.let { check(it.isDirectory || it.mkdirs()) }
        val temporary = file.parent!!.resolve(file.name + ".tmp")
        temporary.writeText(download.encode())
        if (file.exists) file.delete()
        check(temporary.renameTo(file)) { "Couldn't record the download" }
    }
    fun clear() { file.delete() }
}

/**
 * The catalogue areas whose download stopped part-way, in [file]: id to whether distant mountains were asked for too.
 * Kept by area because areas share 1° tiles: a saved tile alone doesn't say whose download it was.
 */
class PausedDownloads(private val file: Path) {
    fun read(): Map<String, Boolean> = runCatching {
        if (!file.isFile || file.length() > 65_536) emptyMap()
        else parseJsonObject(file.readText()).mapValues { (_, far) -> (far as JsonPrimitive).content == "true" }
    }.getOrDefault(emptyMap())
    fun write(paused: Map<String, Boolean>) {
        file.parent?.let { check(it.isDirectory || it.mkdirs()) }
        val temporary = file.parent!!.resolve(file.name + ".tmp")
        temporary.writeText(buildJsonObject { paused.forEach { (id, far) -> put(id, far) } }.toString())
        if (file.exists) file.delete()
        check(temporary.renameTo(file)) { "Couldn't record the paused downloads" }
    }
}
