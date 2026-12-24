package com.harsh.peakbud.data.peaks

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Peak
import com.harsh.peakbud.feature.panorama.SpotSearch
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

/** Two spellings of one name ([spellingKey]) count as one summit only if their heights, when both are given, differ by no more than this. */
private const val SAME_HEIGHT_M = 35.0

/** Whether [a] and [b] are one summit spelled two ways ("Dhaulagiri IV", "Dhawalāgiri Four"), no farther apart than [SAME_NAME_M]. */
fun spelledTwice(a: Peak, b: Peak): Boolean {
    if (abs(a.point.latitude - b.point.latitude) * 111_000 > SAME_NAME_M) return false
    val key = spellingKey(a.name)
    if (key.count { it.isLetter() } < SPELLING_MIN || key != spellingKey(b.name)) return false
    val ha = a.publishedHeightM; val hb = b.publishedHeightM
    return (ha == null || hb == null || abs(ha - hb) <= SAME_HEIGHT_M) && Geography.distance(a.point, b.point) <= SAME_NAME_M
}

/** [peaks] without a second record of a summit under another spelling: the first stays, unless only the other has a height. */
fun withoutRespelled(peaks: List<Peak>): List<Peak> {
    val dropped = HashSet<Peak>()
    for (alike in peaks.groupBy { spellingKey(it.name) }.values) {
        val kept = ArrayList<Peak>()
        // Records of the same spelling are left as they are: how they are told apart is [mergePeaks]' business.
        for (peak in alike.sortedBy { it.publishedHeightM == null })
            if (kept.any { it.name != peak.name && spelledTwice(it, peak) }) dropped += peak else kept += peak
    }
    return if (dropped.isEmpty()) peaks else peaks.filter { it !in dropped }
}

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
            d <= SAME_SUMMIT_M || d <= SAME_NAME_M && (keys[i] == key || spelledTwice(local[i], peak))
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

/** A [spellingKey] with fewer letters than this says too little to tell names by. */
const val SPELLING_MIN = 4

/**
 * What stays the same however a name is written in Latin letters: the consonants of each longer word (h, w and y come and
 * go too: "Machapuchare", "Machhapuchhre"; "Dhaulagiri", "Dhawalagiri"), "ng" as n ("Kanchenjunga", "Kangchenjunga"),
 * short words whole, and number words and Roman numerals as digits, so Annapurna II and III stay two mountains.
 */
fun spellingKey(name: String): String {
    val out = StringBuilder()
    fun add(c: Char) { if (c.isDigit() || out.lastOrNull() != c) out.append(c) }
    for (word in SpotSearch.untitled(SpotSearch.fold(name)).split(' ')) {
        val number = NUMBERS[word]
        when {
            number != null -> add(number)
            word.length <= 3 -> word.forEach(::add)
            else -> word.replace("ng", "n").forEachIndexed { i, c -> if (i == 0 || c !in "aeiouhwy") add(c) }
        }
    }
    return out.toString()
}

private val NUMBERS: Map<String, Char> = buildMap {
    listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine").forEachIndexed { i, word -> put(word, '1' + i) }
    listOf("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix").forEachIndexed { i, word -> put(word, '1' + i) }
}
