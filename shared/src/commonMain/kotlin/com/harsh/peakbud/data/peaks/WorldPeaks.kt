package com.harsh.peakbud.data.peaks

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Peak
import okio.BufferedSource
import okio.GzipSource
import okio.buffer
import okio.use
import kotlin.math.abs

/**
 * Major summits worldwide from Wikidata (CC0), bundled with the app so distant peaks get names wherever distant
 * terrain is downloaded, even where the per-area OpenStreetMap lists end or the name service was unavailable.
 * Built by tools/peaks/build_peaks.py; see there for the inclusion rule.
 *
 * File (gzip, UTF-8, tab-separated, one summit per line after a header): Wikidata item number, name, latitude,
 * longitude, elevation in metres (may be empty), topographic prominence in metres (may be empty).
 */
class WorldPeaks private constructor(private val peaks: List<Peak>) {
    val size: Int get() = peaks.size
    /** Every summit, sorted by latitude; for name search. */
    val all: List<Peak> get() = peaks

    /** Summits inside [bounds]. */
    fun within(bounds: GeoBounds): List<Peak> {
        // Sorted by latitude: find the band by binary search, then filter by longitude.
        var low = 0; var high = peaks.size
        while (low < high) { val mid = (low + high) ushr 1; if (peaks[mid].point.latitude < bounds.south) low = mid + 1 else high = mid }
        val out = ArrayList<Peak>()
        for (i in low until peaks.size) {
            val peak = peaks[i]
            if (peak.point.latitude > bounds.north) break
            if (bounds.contains(peak.point)) out += peak
        }
        return out
    }

    companion object {
        /** Next to the region catalogue, a folder both apps already bundle. */
        const val ASSET = "regions/world-peaks.tsv.gz"

        fun read(compressed: BufferedSource): WorldPeaks = GzipSource(compressed).buffer().use { parse(it) }

        /**
         * The bundled list via [openAsset]. The Android build tools unpack `.gz` assets and drop the suffix (as for
         * Relief.load), so the APK holds `regions/world-peaks.tsv`; iOS and the JVM keep [ASSET] as it is.
         */
        fun load(openAsset: (String) -> BufferedSource): WorldPeaks =
            runCatching { openAsset(ASSET) }.map(::read).getOrElse { gzipped ->
                runCatching { openAsset(ASSET.removeSuffix(".gz")).use(::parse) }.getOrElse { throw gzipped }
            }

        internal fun parse(source: BufferedSource): WorldPeaks {
            require(source.readUtf8Line() == "qid\tname\tlatitude\tlongitude\televationM\tprominenceM") { "Not a world peak list" }
            val peaks = ArrayList<Peak>()
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (line.isEmpty()) continue
                val fields = line.split('\t')
                require(fields.size == 6) { "Damaged world peak list" }
                val id = fields[0].toLong()
                val name = fields[1].trim()
                require(name.isNotEmpty() && name.length <= 200)
                val elevation = fields[4].takeIf { it.isNotEmpty() }?.toDouble()?.takeIf { it in -500.0..10_000.0 }
                peaks += Peak("wikidata-Q$id", name, GeoPoint(fields[2].toDouble(), fields[3].toDouble()), elevation,
                    "https://www.wikidata.org/wiki/Q$id")
            }
            peaks.sortBy { it.point.latitude }
            return WorldPeaks(peaks)
        }

        /** Written in the format [parse] reads; for tests. */
        internal fun encode(rows: List<Pair<Peak, Double?>>): String = buildString {
            append("qid\tname\tlatitude\tlongitude\televationM\tprominenceM\n")
            for ((peak, prominence) in rows) {
                append(peak.id.removePrefix("wikidata-Q")).append('\t').append(peak.name).append('\t')
                append(peak.point.latitude).append('\t').append(peak.point.longitude).append('\t')
                append(peak.publishedHeightM?.toString() ?: "").append('\t').append(prominence?.toString() ?: "").append('\n')
            }
        }
    }
}

/**
 * Within this distance two records are the same summit whatever they are called: the terrain engine moves every name to
 * the highest ground within 250 m before tracing its sight line (snapToSummit), so both would land on one top.
 */
const val SAME_SUMMIT_M = 250.0

/**
 * Records with the same name are the same summit within this distance. Wikidata coordinates are often given to the
 * arc-minute, which can put them up to half a minute off in each direction: √2 × 1′ ≈ 2.6 km of diagonal.
 */
const val SAME_NAME_M = 2_600.0

/**
 * The area's own peaks ([local], from its OpenStreetMap list) plus the [world] summits that are not already among them,
 * judged by [SAME_SUMMIT_M] and [SAME_NAME_M]. A local peak with no height takes the world list's.
 */
fun mergePeaks(local: List<Peak>, world: List<Peak>): List<Peak> {
    if (world.isEmpty()) return local
    val result = local.toMutableList()
    val keys = local.map { normalizedName(it.name) }
    for (peak in world) {
        val key = normalizedName(peak.name)
        val same = local.indices.firstOrNull { i ->
            // A degree of latitude is 111 km: most records are ruled out before the trigonometry.
            if (abs(local[i].point.latitude - peak.point.latitude) * 111_000 > SAME_NAME_M) return@firstOrNull false
            val d = Geography.distance(local[i].point, peak.point)
            d <= SAME_SUMMIT_M || d <= SAME_NAME_M && keys[i] == key
        }
        if (same == null) { result += peak; continue }
        if (result[same].publishedHeightM == null && peak.publishedHeightM != null) result[same] = result[same].copy(publishedHeightM = peak.publishedHeightM)
    }
    return result
}

/** Lower case letters and digits only, without a leading "Mount"/"Mt"/"Monte"/"Mont"/"Piz", for matching names across sources. */
internal fun normalizedName(name: String): String {
    val words = ArrayList<String>()
    val word = StringBuilder()
    for (c in name.lowercase() + " ") {
        if (c.isLetterOrDigit()) word.append(c) else if (word.isNotEmpty()) { words += word.toString(); word.clear() }
    }
    val trimmed = if (words.size > 1 && words.first() in setOf("mount", "mt", "monte", "mont", "piz")) words.drop(1) else words
    return trimmed.joinToString("")
}
