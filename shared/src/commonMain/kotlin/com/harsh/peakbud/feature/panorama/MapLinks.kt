package com.harsh.peakbud.feature.panorama

import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.platform.HttpConnector
import com.harsh.peakbud.platform.formatUs
import com.harsh.peakbud.platform.resolveUrl
import okio.Buffer
import okio.use

/**
 * Places in links and text from map apps: geo: links, Google Maps, Apple Maps, OpenStreetMap, Organic Maps and
 * PeakBud's own peakbud: links. Pure, and nothing here throws: the text comes from other apps, so hosts are matched
 * exactly, numbers are range checked and anything unexpected is simply not a place. Never log what goes in or out: it
 * says where people are or plan to go.
 */
object MapLinks {
    sealed interface Found {
        /** A point, with the name the link gave it. */
        data class Spot(val point: GeoPoint, val name: String? = null) : Found
        /** The link names a place without saying where it is: search for the name. */
        data class Name(val name: String) : Found
        /** A shortened Google Maps link: only Google knows what it stands for (see [resolve]). */
        data class Short(val url: String) : Found
        /** A map link with no position in it. */
        data object Unsupported : Found
    }

    const val MAX_LENGTH = 4_096
    private const val MAX_NAME = 80

    /** The place [text] stands for: a link, alone or inside a shared message; null when it holds no map link. */
    fun parse(text: String): Found? = runCatching { find(text, nested = false) }.getOrNull()

    private fun find(text: String, nested: Boolean): Found? {
        val input = text.take(MAX_LENGTH)
        val start = LINK.find(input) ?: return null
        val raw = input.substring(start.range.first).takeWhile { !it.isWhitespace() && it !in "<>\"" }
        // A link at the end of a sentence; a closing bracket stays when the link opened one: geo:…(Name).
        var link = raw.trimEnd('.', ',', ';', '!', '\'')
        if (link.endsWith(')') && '(' !in link) link = link.dropLast(1)
        return when (link.substringBefore(':').lowercase()) {
            "geo" -> geo(link.substring(4))
            "om", "ge0", "peakbud" -> appLink(link, nested)
            else -> web(link)
        }
    }

    /** [spot] as a link [parse] reads back, name and all. */
    fun asText(spot: Found.Spot): String {
        val at = "${formatUs("%.6f", spot.point.latitude)},${formatUs("%.6f", spot.point.longitude)}"
        val name = spot.name?.filter { it !in "()&=#?%+<>\"" }?.trim()?.replace(' ', '+')
        return if (name.isNullOrEmpty()) "geo:$at" else "geo:$at?q=$at($name)"
    }

    // --- geo: and app links ---

    /** RFC 5870 "lat,lon[,alt][;params]" with Android's "?q=lat,lon(Name)" or "?q=text", which wins over the point. */
    private fun geo(body: String): Found? {
        val query = params(body.substringAfter('?', ""))
        val path = body.substringBefore('?')
        val crs = path.split(';').drop(1).firstOrNull { it.startsWith("crs=", ignoreCase = true) }?.substring(4)
        if (crs != null && !crs.equals("wgs84", ignoreCase = true)) return Found.Unsupported
        query["q"]?.let { q -> named(q)?.let { return it } }
        val numbers = decode(path.substringBefore(';')).split(',')
        if (numbers.size !in 2..3) return Found.Unsupported
        return point(numbers[0], numbers[1])?.let { Found.Spot(it) } ?: Found.Unsupported
    }

    private fun appLink(link: String, nested: Boolean): Found? {
        val scheme = link.substringBefore(':').lowercase()
        val rest = link.substringAfter(':').trimStart('/')
        val query = params(rest.substringAfter('?', "").substringBefore('#'))
        return when (scheme) {
            "ge0" -> ge0(rest)
            "om" -> query["ll"]?.let(::pair)?.let { Found.Spot(it, name(query["n"])) } ?: Found.Unsupported
            // peakbud://spot?ll=30.73,79.07&q=Name, or peakbud://spot?link=<a map link, encoded>.
            else -> query["ll"]?.let(::pair)?.let { Found.Spot(it, name(query["q"])) }
                ?: query["link"]?.takeIf { !nested }?.let { find(it, nested = true) } ?: Found.Unsupported
        }
    }

    // --- Web links ---

    private class Url(val host: String, val path: String, val query: Map<String, String>, val fragment: String)

    private fun split(link: String): Url? {
        val rest = link.substringAfter("://", "")
        val end = rest.indexOfFirst { it in "/?#\\" }.let { if (it < 0) rest.length else it }
        val host = rest.substring(0, end).lowercase()
        // No user names or ports: "https://google.com@elsewhere" is not Google.
        if (host.isEmpty() || !host.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }) return null
        val tail = rest.substring(end)
        return Url(host, tail.substringBefore('#').substringBefore('?'), params(tail.substringBefore('#').substringAfter('?', "")), tail.substringAfter('#', ""))
    }

    private fun web(link: String): Found? {
        val url = split(link) ?: return null
        return when {
            isShort(url) -> if (link.startsWith("https://", ignoreCase = true)) Found.Short(link) else Found.Short("https" + link.substring(4))
            isGoogleMaps(url) -> google(url)
            url.host == "maps.apple.com" -> apple(url)
            url.host == "maps.apple" -> Found.Unsupported
            url.host in OSM_HOSTS -> osm(url)
            url.host in ORGANIC_HOSTS -> ge0(url.path.trimStart('/'))
            else -> null
        }
    }

    private fun isShort(url: Url) = url.host == "maps.app.goo.gl" && url.path.length > 1 || url.host == "goo.gl" && url.path.startsWith("/maps/")

    private fun isGoogle(host: String, prefixes: List<String>) =
        prefixes.any { host.startsWith(it) && GOOGLE.matches(host.removePrefix(it)) }

    private fun isGoogleMaps(url: Url) = isGoogle(url.host, listOf("maps.")) ||
        isGoogle(url.host, listOf("www.", "")) && (url.path == "/maps" || url.path.startsWith("/maps/"))

    private fun google(url: Url): Found {
        val parts = url.path.split('/').filter { it.isNotEmpty() }.map { decode(it, plusIsSpace = true) }
        fun after(key: String) = parts.indexOf(key).takeIf { it >= 0 }?.let { parts.getOrNull(it + 1) }?.takeIf { !it.startsWith("@") && !it.startsWith("data=") }
        val placeText = after("place") ?: after("search")
        val placeName = placeText?.takeIf { pair(it) == null }?.let(::name)
        // The pin itself, then what the link asks for, then only where the map was looking.
        PIN.findAll(url.path).lastOrNull()?.let { m -> point(m.groupValues[1], m.groupValues[2])?.let { return Found.Spot(it, placeName) } }
        placeText?.let(::pair)?.let { return Found.Spot(it) }
        val asked = listOf("q", "query", "destination", "daddr", "ll", "center", "viewpoint", "sll").mapNotNull { url.query[it] }
        val askedNamed = asked.mapNotNull(::named)
        askedNamed.firstOrNull { it is Found.Spot }?.let { spot -> return if ((spot as Found.Spot).name == null) spot.copy(name = askedNamed.filterIsInstance<Found.Name>().firstOrNull()?.name) else spot }
        parts.indexOf("dir").takeIf { it >= 0 }?.let { at ->
            parts.drop(at + 1).takeWhile { !it.startsWith("@") && !it.startsWith("data=") }.lastOrNull()?.let(::named)?.let { return it }
        }
        VIEW.find(url.path)?.let { m -> point(m.groupValues[1], m.groupValues[2])?.let { return Found.Spot(it, placeName) } }
        return askedNamed.firstOrNull() ?: placeName?.let { Found.Name(it) } ?: Found.Unsupported
    }

    private fun apple(url: Url): Found {
        val named = name(url.query["name"]) ?: url.query["q"]?.takeIf { pair(it) == null }?.let(::name)
        for (key in listOf("coordinate", "ll", "q", "daddr", "destination", "center", "sll"))
            url.query[key]?.let(::pair)?.let { return Found.Spot(it, named) }
        return (named ?: name(url.query["address"]) ?: name(url.query["daddr"]))?.let { Found.Name(it) } ?: Found.Unsupported
    }

    private fun osm(url: Url): Found {
        val marker = url.query["mlat"]?.let { lat -> url.query["mlon"]?.let { lon -> point(lat, lon) } }
        marker?.let { return Found.Spot(it) }
        if (url.path.startsWith("/go/")) return osmShort(url.path.substring(4).substringBefore('/'))?.let { Found.Spot(it) } ?: Found.Unsupported
        val map = params(url.fragment)["map"]?.split('/')
        if (map != null && map.size >= 3) point(map[1], map[2])?.let { return Found.Spot(it) }
        val centre = url.query["lat"]?.let { lat -> url.query["lon"]?.let { lon -> point(lat, lon) } }
        return centre?.let { Found.Spot(it) } ?: url.query["query"]?.let(::named) ?: Found.Unsupported
    }

    /** OpenStreetMap's short links hold the point itself: six bits a character, longitude and latitude interleaved. */
    private fun osmShort(code: String): GeoPoint? {
        val digits = code.takeWhile { it != '-' && it != '=' }
        if (digits.length !in 3..11) return null
        var x = 0L; var y = 0L
        for (c in digits) {
            val value = OSM_DIGITS.indexOf(if (c == '@') '~' else c).takeIf { it >= 0 } ?: return null
            for (bit in 5 downTo 0 step 2) { x = x shl 1 or (value shr bit and 1).toLong(); y = y shl 1 or (value shr (bit - 1) and 1).toLong() }
        }
        val span = (1L shl digits.length * 3).toDouble()
        return point(y / span * 180 - 90, x / span * 360 - 180)
    }

    /** Organic Maps (and MAPS.ME) links, "omaps.app/<zoom + point>/<Name>": again the point itself, latitude first. */
    private fun ge0(path: String): Found {
        val code = path.substringBefore('/').substringBefore('?')
        val digits = code.drop(1)
        if (digits.length !in 5..9 || GE0_DIGITS.indexOf(code[0]) < 0) return Found.Unsupported
        var lat = 0L; var lon = 0L
        digits.forEachIndexed { i, c ->
            val v = GE0_DIGITS.indexOf(c).takeIf { it >= 0 } ?: return Found.Unsupported
            val shift = 27 - 3 * i
            lat = lat or ((v shr 5 and 1 shl 2 or (v shr 3 and 1 shl 1) or (v shr 1 and 1)).toLong() shl shift)
            lon = lon or ((v shr 4 and 1 shl 2 or (v shr 2 and 1 shl 1) or (v and 1)).toLong() shl shift)
        }
        val middle = 1L shl (3 * (10 - digits.length) - 1)
        val point = point((lat + middle) / ((1L shl 30) - 1.0) * 180 - 90, (lon + middle) / (1L shl 30).toDouble() * 360 - 180) ?: return Found.Unsupported
        return Found.Spot(point, name(decode(path.substringAfter('/', "").substringBefore('?')).replace('_', ' ')))
    }

    // --- Shortened Google Maps links ---

    /**
     * Asks Google what a shortened link stands for, following its redirects only to Google Maps addresses over HTTPS.
     * Only the redirect is read, never the page. Null when it leads nowhere usable; throws when offline. Blocks.
     */
    fun resolve(link: Found.Short, http: HttpConnector): Found? {
        var url = link.url
        repeat(MAX_HOPS) {
            val next = http.open(url, mapOf("User-Agent" to "PeakBud/1.0"), connectTimeoutMs = 10_000, readTimeoutMs = 10_000).use { connection ->
                if (connection.responseCode !in setOf(301, 302, 303, 307, 308)) return null
                resolveUrl(url, connection.header("Location") ?: return null)
            }
            if (!next.startsWith("https://", ignoreCase = true) || next.length > MAX_LENGTH) return null
            val target = split(next) ?: return null
            // In some countries Google asks for cookies first; the address asked for is in the link.
            if (isGoogle(target.host, listOf("consent."))) return target.query["continue"]?.let(::parse)?.takeIf { it !is Found.Short && it != Found.Unsupported }
            when {
                isShort(target) -> url = next
                isGoogleMaps(target) -> {
                    google(target).takeIf { it != Found.Unsupported }?.let { return it }
                    url = next
                }
                else -> return null
            }
        }
        return null
    }

    // --- Pieces ---

    /** "30.73,79.07(Name)", coordinates in any typed form, or a name. */
    private fun named(text: String): Found? {
        val value = text.trim().removePrefix("loc:")
        pair(value)?.let { return Found.Spot(it) }
        val open = value.indexOf('(')
        if (open > 0) pair(value.substring(0, open))?.let { return Found.Spot(it, name(value.substring(open + 1).removeSuffix(")"))) }
        return name(value)?.let { Found.Name(it) }
    }

    private fun pair(text: String): GeoPoint? = SpotSearch.parseCoordinates(text)?.takeIf { it.groundM == null }?.point

    private fun point(latitude: String, longitude: String): GeoPoint? {
        if (!NUMBER.matches(latitude) || !NUMBER.matches(longitude)) return null
        return point(latitude.toDouble(), longitude.toDouble())
    }
    private fun point(latitude: Double, longitude: Double): GeoPoint? = runCatching { GeoPoint(latitude, longitude) }.getOrNull()

    /** One tidy line; invisible and control characters (which could disguise a name) dropped. */
    private fun name(text: String?): String? = text?.map { if (it.isWhitespace()) ' ' else it }
        ?.filter { !it.isISOControl() && it.category != CharCategory.FORMAT }?.joinToString("")
        ?.replace(Regex(" {2,}"), " ")?.trim()?.take(MAX_NAME)?.takeIf { value -> value.any { it.isLetterOrDigit() } }

    private fun params(query: String): Map<String, String> = buildMap {
        for (part in query.split('&').take(40)) {
            val key = decode(part.substringBefore('=')).lowercase()
            if ('=' in part && key !in this) put(key, decode(part.substringAfter('='), plusIsSpace = true))
        }
    }

    /** Percent decoding as UTF-8; a broken escape stays as it is written. */
    private fun decode(text: String, plusIsSpace: Boolean = false): String {
        if ('%' !in text && !(plusIsSpace && '+' in text)) return text
        val out = Buffer()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val byte = if (c == '%' && i + 2 < text.length && text[i + 1].digitToIntOrNull(16) != null) text.substring(i + 1, i + 3).toIntOrNull(16) else null
            when {
                byte != null -> { out.writeByte(byte); i += 3 }
                c == '+' && plusIsSpace -> { out.writeByte(' '.code); i++ }
                // Whole surrogate pairs, so other scripts and emoji survive.
                c.isHighSurrogate() && i + 1 < text.length -> { out.writeUtf8(text.substring(i, i + 2)); i += 2 }
                else -> { out.writeUtf8(c.toString()); i++ }
            }
        }
        return out.readUtf8()
    }

    private val LINK = Regex("""(?<![A-Za-z0-9])(?:geo:|om://|ge0://|peakbud:|https?://)""", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("""[-+]?[0-9]{1,3}(?:\.[0-9]{1,20})?""")
    private val PIN = Regex("""!3d(-?[0-9.]{1,24})!4d(-?[0-9.]{1,24})""")
    private val VIEW = Regex("""/@(-?[0-9.]{1,24}),(-?[0-9.]{1,24})""")
    private val GOOGLE = Regex("""google\.(?:com|[a-z]{2}|com?\.[a-z]{2})""")
    private val OSM_HOSTS = setOf("openstreetmap.org", "www.openstreetmap.org", "osm.org", "www.osm.org")
    private val ORGANIC_HOSTS = setOf("omaps.app", "ge0.me")
    private const val OSM_DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_~"
    private const val GE0_DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private const val MAX_HOPS = 4
}
