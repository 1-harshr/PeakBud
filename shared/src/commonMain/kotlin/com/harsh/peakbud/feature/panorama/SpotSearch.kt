package com.harsh.peakbud.feature.panorama

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Peak
import com.harsh.peakbud.data.peaks.SAME_NAME_M
import com.harsh.peakbud.data.peaks.SAME_SUMMIT_M
import com.harsh.peakbud.data.peaks.SPELLING_MIN
import com.harsh.peakbud.data.peaks.spellingKey
import com.harsh.peakbud.data.regions.CatalogRegion
import com.harsh.peakbud.data.regions.PackKind
import com.harsh.peakbud.data.regions.RegionPack
import com.harsh.peakbud.device.AreaPlace

/**
 * "Choose spot" search: peaks and areas on the phone, typed coordinates, and (online, see [PlatformServices.searchPlaces])
 * places. Everything here is pure, so the matching and ranking are unit tested; nothing typed or found leaves the phone
 * except the place query sent to the platform geocoder.
 */
object SpotSearch {
    /** How far a listed summit may be from the real high point: names often carry coordinates rounded to the minute. */
    const val SUMMIT_SEARCH_M = 500.0

    /**
     * The highest ground within [radiusM] of [listed], sampled every [stepM]; [listed] itself when nothing is higher
     * (or there is no terrain). Standing on "a peak" then means its top, not a slope below a slightly misplaced point.
     */
    fun summitNear(terrain: com.harsh.peakbud.core.model.Terrain, listed: GeoPoint, radiusM: Double = SUMMIT_SEARCH_M, stepM: Double = 30.0): GeoPoint {
        fun height(point: GeoPoint) = (terrain.sample(point) as? com.harsh.peakbud.core.model.TerrainSample.Valid)?.heightM
        var best = listed
        var bestHeight = height(listed) ?: Double.NEGATIVE_INFINITY
        val steps = (radiusM / stepM).toInt()
        val metresPerDegree = 111_320.0
        val lonScale = kotlin.math.cos(listed.latitude * kotlin.math.PI / 180).coerceAtLeast(0.01)
        for (i in -steps..steps) for (j in -steps..steps) {
            if (i * i + j * j > steps * steps) continue
            val lat = listed.latitude + i * stepM / metresPerDegree
            val lon = listed.longitude + j * stepM / (metresPerDegree * lonScale)
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            val point = GeoPoint(lat, lon)
            val h = height(point) ?: continue
            if (h > bestHeight) { bestHeight = h; best = point }
        }
        return best
    }

    /** Places are looked up online only for queries at least this long, after the user pauses typing. */
    const val PLACE_MIN_LENGTH = 3
    const val PLACE_DEBOUNCE_MS = 400L
    const val MAX_PEAKS = 6
    const val MAX_AREAS = 4
    /** Rows in the suggestion dropdown under the search field. */
    const val MAX_SUGGESTIONS = 7
    /** Peaks are suggested from this many characters; one letter would match most of the world list. */
    const val PEAK_MIN_LENGTH = 2
    /** Rank of a name found in another spelling: as good as one that contains the query somewhere. */
    private const val RESPELLED = 3

    /**
     * Lower case, accents and marks removed ("Bandarpūnch" → "bandarpunch", "Großglockner" → "grossglockner"), and every run
     * of other characters made one space, trimmed. Scripts without a Latin folding (Devanagari, Japanese) are kept as they are.
     */
    fun fold(text: String): String {
        val out = StringBuilder(text.length)
        var space = false
        for (c in text) {
            if (c in '̀'..'ͯ') continue  // combining marks: "ū" is ū written in two parts
            val folded = FOLD[c] ?: c.lowercase()
            for (f in folded) {
                if (f.isLetterOrDigit()) {
                    if (space && out.isNotEmpty()) out.append(' ')
                    space = false
                    out.append(f)
                } else space = true
            }
        }
        return out.toString()
    }

    /** [fold] without spaces, so "kedar kanta" finds "Kedarkanta" and the other way round. */
    fun compact(folded: String): String = folded.replace(" ", "")

    /** How well a name matches a query (both [fold]ed): 0 exact, 1 start of the name, 2 start of a word, 3 anywhere; null no match. */
    fun rank(name: String, query: String): Int? {
        if (query.isEmpty()) return null
        if (name == query) return 0
        if (name.startsWith(query)) return 1
        if (name.contains(" $query")) return 2
        if (name.contains(query)) return 3
        val tightName = compact(name); val tightQuery = compact(query)
        if (tightQuery.isEmpty()) return null
        if (tightName == tightQuery) return 0
        if (tightName.startsWith(tightQuery)) return 1
        if (tightName.contains(tightQuery)) return 3
        return null
    }

    private val TITLES = listOf("mount ", "mt ", "monte ", "mont ", "piz ")

    /** [folded] without a leading "Mount", "Mt" and the like; unchanged when it has none or is nothing else. */
    fun untitled(folded: String): String = TITLES.firstOrNull { folded.startsWith(it) && folded.length > it.length }?.let { folded.substring(it.length) } ?: folded

    /**
     * [rank] for a mountain, whose title counts for little: "everest" is an exact match for "Mount Everest", and so is "mt
     * everest". A title typed before a name without one ("mount shivling") matches only the whole name, or "mont b" would
     * list everything starting with a b. All [fold]ed; [bareName] is the [untitled] name.
     */
    fun peakRank(name: String, query: String, bareName: String = untitled(name)): Int? {
        val bareQuery = untitled(query)
        val bare = if (bareQuery == query || bareName != name) rank(bareName, bareQuery) else if (bareName == bareQuery) 0 else null
        return listOfNotNull(rank(name, query), bare).minOrNull()
    }

    /**
     * Whether [name] is [query] (or starts with it) in another spelling ([spellingKey]): "Machapuchare" for "Machhapuchhre".
     * For when nothing matches as typed; both as people write them.
     */
    fun spelledLike(name: String, query: String): Boolean = respelling(query)?.let { spellingKey(name).startsWith(it) } == true
    /** What a name must start with to be [query] in another spelling; null when the query says too little. */
    private fun respelling(query: String): String? = spellingKey(query).takeIf { key -> key.count { it.isLetter() } >= SPELLING_MIN }

    /** Coordinates a user typed, with an optional ground height in metres. */
    data class Coordinates(val point: GeoPoint, val groundM: Double? = null)

    /**
     * "31.02, 78.17", "31.02 78.17", "31.02N 78.17E", "N31.02 E78.17", "31.02° S, 70.5° W", optionally followed by a ground
     * height ("…, 3800" or "3800 m"); null for anything else. With semicolons between the numbers, commas are decimal
     * commas ("31,02; 78,17"), as they are in "31,02 78,17". Degrees, minutes and seconds too: 30°44'06.7"N 79°04'00.8"E.
     */
    fun parseCoordinates(text: String): Coordinates? {
        degreesMinutesSeconds(text)?.let { return Coordinates(it) }
        var input = text.trim().uppercase().replace('−', '-')
        if (input.isEmpty() || input.length > 80) return null
        if (input.any { !(it.isDigit() || it in ".,;+-° \tNSEWM") }) return null
        val metres = Regex("""\s*M$""").find(input)
        if (metres != null) input = input.substring(0, metres.range.first)
        // "M" alone (the start of "Mont Blanc") leaves nothing: not coordinates.
        if (input.isBlank() || 'M' in input) return null
        // Decimal commas: with semicolons between the numbers, or in "31,02 78,17" (space-separated, no dots, no ", ").
        val decimalComma = ';' in input || ('.' !in input && !Regex(""",\s""").containsMatchIn(input) &&
            Regex("""\d,\d""").findAll(input).count() >= 2 && Regex("""\d,\d+\s+\S""").containsMatchIn(input))
        val number = if (decimalComma) """[-+]?\d+(?:[.,]\d+)?""" else """[-+]?\d+(?:\.\d+)?"""
        // Hemisphere letters go either all before the numbers ("N31 E78") or all after them ("31N 78E").
        val prefix = input.first().isLetter()
        val token = Regex(if (prefix) """([NSEW]?)\s*($number)\s*°?""" else """()($number)\s*°?\s*([NSEW]?)""")
        val tokens = token.findAll(input).toList()
        if (tokens.size !in 2..3) return null
        // Nothing but separators may be left between the numbers.
        if (token.replace(input, " ").any { it !in " ,;" }) return null
        fun value(raw: String) = raw.replace(',', '.').toDoubleOrNull()
        fun hemisphere(match: MatchResult) = match.groupValues.getOrElse(if (prefix) 1 else 3) { "" }
        val (first, second) = tokens
        var a = value(first.groupValues[2]) ?: return null
        var b = value(second.groupValues[2]) ?: return null
        var h1 = hemisphere(first); var h2 = hemisphere(second)
        // "78.17E 31.02N": longitude first.
        if (h1 in setOf("E", "W") && h2 in setOf("N", "S")) { val t = a; a = b; b = t; val u = h1; h1 = h2; h2 = u }
        if (h1 !in setOf("N", "S", "") || h2 !in setOf("E", "W", "")) return null
        if (h1 == "S") a = -kotlin.math.abs(a)
        if (h2 == "W") b = -kotlin.math.abs(b)
        val ground = tokens.getOrNull(2)?.let { third ->
            if (hemisphere(third).isNotEmpty()) return null
            value(third.groupValues[2])?.takeIf { it in -500.0..10_000.0 } ?: return null
        }
        if (metres != null && ground == null) return null
        val point = runCatching { GeoPoint(a, b) }.getOrNull() ?: return null
        return Coordinates(point, ground)
    }

    private const val ANGLE = """([0-9]{1,3})\s*°\s*([0-9]{1,2}(?:\.[0-9]{1,8})?)\s*'(?:\s*([0-9]{1,2}(?:\.[0-9]{1,8})?)\s*(?:"|''))?"""
    private val LETTER_FIRST = Regex("""([NSEW])\s*$ANGLE""")
    private val LETTER_LAST = Regex("""$ANGLE\s*([NSEW])""")

    /** 30°44'06.7"N 79°04'00.8"E, or without seconds, with the letters before or after; both parts need one. */
    private fun degreesMinutesSeconds(text: String): GeoPoint? {
        if (text.length > 80 || '°' !in text) return null
        val input = text.trim().uppercase().map { when (it) { '′', '’', '‘', 'ʹ' -> '\''; '″', '”', '“', 'ʺ' -> '"'; else -> it } }.joinToString("")
        // All letters before their numbers or all after: in between, a letter could belong to either.
        val first = input.first().isLetter()
        val form = if (first) LETTER_FIRST else LETTER_LAST
        val parts = form.findAll(input).toList()
        if (parts.size != 2 || form.replace(input, "").any { it !in " ,;" }) return null
        val values = parts.map { m ->
            val (a, b, c, d) = m.destructured
            val letter = if (first) a else d
            val (degrees, minutes, seconds) = if (first) listOf(b, c, d) else listOf(a, b, c)
            val min = minutes.toDouble(); val sec = seconds.ifEmpty { "0" }.toDouble()
            if (min >= 60 || sec >= 60) return null
            letter to (degrees.toInt() + min / 60 + sec / 3600) * if (letter in "SW") -1 else 1
        }
        val latitude = values.singleOrNull { it.first in "NS" } ?: return null
        val longitude = values.singleOrNull { it.first in "EW" } ?: return null
        return runCatching { GeoPoint(latitude.second, longitude.second) }.getOrNull()
    }

    /** A peak name ready for matching: folded once, as the world list alone holds some 40,000. */
    class Entry(val peak: Peak, val packKey: String?) {
        val folded: String = fold(peak.name)
        val bare: String = untitled(folded)
    }

    data class PeakHit(val peak: Peak, val rank: Int, /** The downloaded area one can stand in on its summit, if any. */ val area: RegionPack?, val distanceM: Double)

    /**
     * Peaks whose names match [query], best first: closer matches, then peaks in a downloaded area, then higher ones,
     * then nearer ones. The same summit listed by several packs or by the world list comes back once. When no name
     * matches as typed, other spellings of it do ([spelledLike]).
     */
    fun peaks(query: String, entries: List<Entry>, packs: List<RegionPack>, from: GeoPoint, limit: Int = MAX_PEAKS): List<PeakHit> {
        val q = fold(query)
        if (q.isEmpty()) return emptyList()
        val matches = entries.mapNotNull { entry -> peakRank(entry.folded, q, entry.bare)?.let { entry to it } }
            .ifEmpty { respelling(query)?.let { key -> entries.filter { spellingKey(it.peak.name).startsWith(key) }.map { it to RESPELLED } }.orEmpty() }
        // Pack records before world records, so a local name and height win over the world list's.
        val ordered = matches.sortedWith(compareBy({ it.second }, { if (it.first.packKey == null) 1 else 0 }))
        val kept = ArrayList<Pair<Entry, Int>>()
        for (candidate in ordered) {
            val peak = candidate.first.peak
            val key = compact(candidate.first.folded)
            if (kept.any { (other, _) -> sameSummit(other.peak, compact(other.folded), peak, key) }) continue
            kept += candidate
            if (kept.size >= 400) break
        }
        return kept.map { (entry, rank) ->
            PeakHit(entry.peak, rank, standingArea(entry.peak.point, packs, null), Geography.distance(from, entry.peak.point))
        }.sortedWith(compareBy<PeakHit>({ it.rank }, { if (it.area != null) 0 else 1 }, { -(it.peak.publishedHeightM ?: 0.0) }, { it.distanceM }))
            .take(limit)
    }

    private fun sameSummit(a: Peak, aKey: String, b: Peak, bKey: String): Boolean {
        if (a.id == b.id) return true
        if (kotlin.math.abs(a.point.latitude - b.point.latitude) * 111_000 > SAME_NAME_M) return false
        val d = Geography.distance(a.point, b.point)
        return d <= SAME_SUMMIT_M || d <= SAME_NAME_M && aKey == bKey
    }

    /** An area matching the query: on the phone ([pack]) or in the catalogue ([region]). */
    data class AreaHit(val name: String, val rank: Int, val pack: RegionPack? = null, val region: CatalogRegion? = null)

    /** Downloaded areas first, then catalogue areas that can be downloaded and are not on the phone yet. */
    fun areas(query: String, packs: List<RegionPack>, catalog: List<CatalogRegion>, limit: Int = MAX_AREAS): List<AreaHit> {
        val q = fold(query)
        if (q.isEmpty()) return emptyList()
        val installed = packs.filter { it.kind == PackKind.AREA }
        val downloaded = installed.mapNotNull { pack -> rank(fold(pack.name), q)?.let { AreaHit(pack.name, it, pack = pack) } }
        val offered = catalog.filter { region -> region.offered && installed.none { it.id == region.id } }.mapNotNull { region ->
            // A trek is also found by its stops ("Sankri" finds the Kedarkantha trek), a little below a match on its name.
            val byName = rank(fold(region.name), q)
            val byStop = region.trek?.stops?.mapNotNull { rank(fold(it.name), q) }?.minOrNull()?.plus(1)
            listOfNotNull(byName, byStop).minOrNull()?.let { AreaHit(region.name, it, region = region) }
        }
        return (downloaded.sortedBy { it.rank } + offered.sortedBy { it.rank }).take(limit)
    }

    /**
     * Treks (by name) and their stops from the app's catalogue as places to look from, closest matches first: map
     * services know few of either ("Everest Base Camp", "Roopkund trek"). For online mode, which needs no download there.
     */
    fun trekPlaces(query: String, catalog: List<CatalogRegion>, limit: Int = 3): List<AreaPlace> {
        val q = fold(query)
        if (q.length < PLACE_MIN_LENGTH) return emptyList()
        return catalog.flatMap { region ->
            val trek = region.trek ?: return@flatMap emptyList()
            val whole = rank(fold(region.name), q)?.let { it to AreaPlace(region.name, trek.area, region.viewpoint) }
            listOfNotNull(whole) + trek.stops.mapNotNull { stop -> rank(fold(stop.name), q)?.let { it to AreaPlace(stop.name, region.name, stop.point) } }
        }.filter { it.first <= 2 }.sortedBy { it.first }.map { it.second }.distinctBy { fold(it.name) }.take(limit)
    }

    /**
     * The downloaded area to stand at [point] in: [active] when it can, otherwise the first that can; null when none can.
     */
    fun standingArea(point: GeoPoint, packs: List<RegionPack>, active: RegionPack?): RegionPack? =
        active?.takeIf { it.canStand(point) } ?: packs.firstOrNull { it.kind == PackKind.AREA && it.canStand(point) }

    /** One row of the dropdown under the search field. */
    sealed interface Suggestion {
        data class Spot(val coordinates: Coordinates) : Suggestion
        data class Summit(val hit: PeakHit) : Suggestion
        data class Area(val hit: AreaHit) : Suggestion
        /** A place found online; with [summit], a peak whose top to stand on. */
        data class Place(val place: AreaPlace, val summit: Boolean = false) : Suggestion
    }

    /**
     * The dropdown, best first: typed coordinates on top; then peaks and areas mixed by how well their names match (an
     * area wins a tie, as it names a whole region); then places from the geocoder, which keep at least two rows when
     * there are any, since they arrive last and are what a town or trailhead search is for.
     */
    fun suggestions(coordinates: Coordinates?, peaks: List<PeakHit>, areas: List<AreaHit>, places: List<AreaPlace>,
                    limit: Int = MAX_SUGGESTIONS): List<Suggestion> {
        val out = ArrayList<Suggestion>()
        coordinates?.let { out += Suggestion.Spot(it) }
        val local = (areas.map { it.rank to (Suggestion.Area(it) as Suggestion) } + peaks.map { it.rank to (Suggestion.Summit(it) as Suggestion) })
            .withIndex().sortedWith(compareBy({ it.value.first }, { it.index })).map { it.value.second }
        val placeRows = places.take(maxOf(2, limit - out.size - local.size)).map { Suggestion.Place(it) }
        out += local.take(maxOf(0, limit - out.size - minOf(2, placeRows.size)))
        out += placeRows
        return out.take(limit)
    }

    /**
     * The dropdown in online mode: coordinates, then [peaks] and [places] found online with [treks] ([trekPlaces]), mixed by
     * how well their names match (a peak wins a tie, then a trek). Peaks that only resemble the query are left out, unless
     * they are it in another spelling, and so are places repeating a listed peak or trek stop.
     */
    fun onlineSuggestions(query: String, coordinates: Coordinates?, peaks: List<AreaPlace>, places: List<AreaPlace>, limit: Int = MAX_SUGGESTIONS,
                          treks: List<AreaPlace> = emptyList()): List<Suggestion> {
        if (coordinates != null) return listOf(Suggestion.Spot(coordinates))
        val q = fold(query)
        val summits = peaks.mapNotNull { peak -> (peakRank(fold(peak.name), q) ?: RESPELLED.takeIf { spelledLike(peak.name, query) })?.let { it to Suggestion.Place(peak, summit = true) } }.take(MAX_PEAKS)
        fun repeats(known: AreaPlace, place: AreaPlace): Boolean {
            val d = Geography.distance(known.point, place.point)
            return d <= SAME_SUMMIT_M || d <= SAME_NAME_M && fold(known.name) == fold(place.name)
        }
        val routes = treks.filter { trek -> summits.none { (_, peak) -> fold(peak.place.name) == fold(trek.name) && repeats(peak.place, trek) } }
        val others = (routes + places.filter { place -> summits.none { (_, peak) -> repeats(peak.place, place) } && routes.none { repeats(it, place) } }).map { (rank(fold(it.name), q) ?: 4) to Suggestion.Place(it) }
        // At least two places keep their rows, as in [suggestions].
        val kept = summits.take(maxOf(0, limit - minOf(2, others.size)))
        return (kept + others.take(limit - kept.size)).sortedBy { it.first }.map { it.second }
    }

    /**
     * "Download an area": mountains from the phone's lists and places from the geocoder, mixed by how well their names match
     * (a mountain wins a tie), so a town typed in full stays above summits that only contain its name. At least two places
     * keep their rows, as in [suggestions].
     */
    fun downloadSuggestions(query: String, peaks: List<PeakHit>, places: List<AreaPlace>, limit: Int = MAX_SUGGESTIONS): List<Suggestion> {
        val q = fold(query)
        val others = places(places, peaks).map { (rank(fold(it.name), q) ?: 4) to Suggestion.Place(it) }
        val summits = peaks.take(maxOf(0, limit - minOf(2, others.size))).map { it.rank to Suggestion.Summit(it) }
        return (summits + others.take(limit - summits.size)).sortedBy { it.first }.map { it.second }
    }

    /** Places from the geocoder, without ones that repeat a peak already listed (geocoders know big summits too). */
    fun places(found: List<AreaPlace>, peaks: List<PeakHit>): List<AreaPlace> = found.filter { place ->
        peaks.none {
            val d = Geography.distance(it.peak.point, place.point)
            d <= SAME_SUMMIT_M || d <= SAME_NAME_M && untitled(fold(it.peak.name)) == untitled(fold(place.name))
        }
    }.distinctBy { it.point }.take(5)

    private val FOLD: Map<Char, String> = buildMap {
        fun add(chars: String, to: String) = chars.forEach { put(it, to) }
        add("àáâãäåāăąǎȁȃạảấầẩẫậắằẳẵặÀÁÂÃÄÅĀĂĄǍȀȂẠẢẤẦẨẪẬẮẰẲẴẶ", "a")
        add("æǽÆǼ", "ae")
        add("çćĉċčÇĆĈĊČ", "c")
        add("ďđḍḏḑÐðĎĐḌḎḐ", "d")
        add("èéêëēĕėęěȅȇẹẻẽếềểễệÈÉÊËĒĔĖĘĚȄȆẸẺẼẾỀỂỄỆ", "e")
        add("əƏ", "e")
        add("ĝğġģǧĜĞĠĢǦǵǴ", "g")
        add("ĥħḥḩḫẖĤĦḤḨḪ", "h")
        add("ìíîïĩīĭįıǐȉȋịỉÌÍÎÏĨĪĬĮİǏȈȊỊỈ", "i")
        add("ĵǰĴ", "j")
        add("ķǩḱḳĶǨḰḲ", "k")
        add("ĺļľŀłḷĹĻĽĿŁḶ", "l")
        add("ḿṁṃḾṀṂ", "m")
        add("ñńņňŉŋṅṇṉÑŃŅŇŊṄṆṈ", "n")
        add("òóôõöøōŏőǒȍȏơọỏốồổỗộớờởỡợÒÓÔÕÖØŌŎŐǑȌȎƠỌỎỐỒỔỖỘỚỜỞỠỢ", "o")
        add("œŒ", "oe")
        add("ŕŗřṛṟŔŖŘṚṞ", "r")
        add("śŝşšșṡṣŚŜŞŠȘṠṢ", "s")
        add("ß", "ss")
        add("ţťŧțṭṯŢŤŦȚṬṮ", "t")
        add("þÞ", "th")
        add("ùúûüũūŭůűųưǔǖǘǚǜȕȗụủứừửữựÙÚÛÜŨŪŬŮŰŲƯǓǕǗǙǛȔȖỤỦỨỪỬỮỰ", "u")
        add("ŵẁẃẅŴẀẂẄ", "w")
        add("ýÿŷỳỹỵÝŸŶỲỸỴ", "y")
        add("źżžẓẕŹŻŽẒẔ", "z")
        // Apostrophes inside names ("Ama Dablam" spelt "Ama Dablam", "K'2", "Hawaiʻi") join their word.
        add("'’ʻʼ‘`", "")
    }
}
