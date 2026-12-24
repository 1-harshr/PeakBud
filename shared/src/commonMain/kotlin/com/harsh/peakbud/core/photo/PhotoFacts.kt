package com.harsh.peakbud.core.photo

import com.harsh.peakbud.core.model.GeoPoint

/**
 * What a photo file says about itself, as each platform's reader hands it over: unchecked. Any app can write anything
 * here, so nothing but [PhotoFacts.from] may use it.
 */
data class PhotoTags(
    /** Degrees; signed, or positive with a [latitudeRef] of N or S. */
    val latitude: Double? = null, val latitudeRef: String? = null,
    val longitude: Double? = null, val longitudeRef: String? = null,
    val altitudeM: Double? = null, val belowSeaLevel: Boolean = false,
    /** Degrees the camera faced, clockwise from the north [directionRef] names: T (true) or M (magnetic). */
    val direction: Double? = null, val directionRef: String? = null,
    /** Focal length as on a full-frame (35 mm film) camera, in millimetres. */
    val focal35Mm: Double? = null,
    /** "2024:10:05 06:12:30", on the clock where the photo was taken. */
    val taken: String? = null,
)

/** Date and time on the clock where the photo was taken. */
data class PhotoDate(val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int)

/** The tags that passed checking; null where the photo doesn't say, or says something impossible. */
data class PhotoFacts(val point: GeoPoint?, val altitudeM: Double?, val direction: Double?, val magnetic: Boolean, val focal35Mm: Double?, val taken: PhotoDate?) {
    /** Degrees from true north; [declination] (east positive) is applied only to a magnetic direction. */
    fun trueHeading(declination: Double): Double? = direction?.let { wrap(if (magnetic && declination.isFinite()) it + declination else it) }

    /**
     * Ground height to look from when it isn't the terrain's own ([groundM]): only for a photo taken well above it (a
     * drone, a cable car, a plane). Phone altitudes are off by tens of metres, and some count from the ellipsoid, so
     * smaller differences are ignored and the terrain is believed.
     */
    fun raisedGroundM(groundM: Double): Double? = altitudeM?.takeIf { it - groundM > ALOFT_M }

    companion object {
        private const val ALOFT_M = 200.0

        fun from(tags: PhotoTags): PhotoFacts {
            val latitude = signed(tags.latitude, tags.latitudeRef, 'S', 90.0)
            val longitude = signed(tags.longitude, tags.longitudeRef, 'W', 180.0)
            // 0, 0 is what software writes when it has no location, not a spot in the Gulf of Guinea.
            val point = if (latitude == null || longitude == null || latitude == 0.0 && longitude == 0.0) null else GeoPoint(latitude, longitude)
            return PhotoFacts(point,
                altitudeM = tags.altitudeM?.takeIf { it.isFinite() }?.let { if (tags.belowSeaLevel) -kotlin.math.abs(it) else it }?.takeIf { it in -500.0..15_000.0 },
                direction = tags.direction?.takeIf { it.isFinite() && it in 0.0..360.0 }?.let(::wrap),
                magnetic = tags.directionRef?.trim()?.uppercase()?.startsWith("M") == true,
                focal35Mm = tags.focal35Mm?.takeIf { it.isFinite() && it in PhotoAim.MIN_FOCAL..PhotoAim.MAX_FOCAL },
                taken = tags.taken?.let(::date))
        }

        private fun wrap(angle: Double) = ((angle % 360) + 360) % 360

        private fun signed(value: Double?, ref: String?, negative: Char, limit: Double): Double? {
            if (value == null || !value.isFinite()) return null
            val signed = if (ref?.trim()?.uppercase()?.startsWith(negative) == true) -kotlin.math.abs(value) else value
            return signed.takeIf { kotlin.math.abs(it) <= limit }
        }

        private val DATE = Regex("""(\d{4})[:-](\d{2})[:-](\d{2})[ T](\d{2}):(\d{2})(:\d{2}.*)?""")

        private fun date(text: String): PhotoDate? {
            if (text.length > 40) return null
            val (y, mo, d, h, mi) = DATE.matchEntire(text.trim())?.destructured ?: return null
            val date = PhotoDate(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt())
            val leap = date.year % 4 == 0 && (date.year % 100 != 0 || date.year % 400 == 0)
            val days = when (date.month) { 2 -> if (leap) 29 else 28; 4, 6, 9, 11 -> 30; in 1..12 -> 31; else -> return null }
            return date.takeIf { it.year in 1900..2200 && it.day in 1..days && it.hour in 0..23 && it.minute in 0..59 }
        }
    }
}
