package com.harsh.peakbud.core.photo

import com.harsh.peakbud.core.alignment.*
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.projection.CameraPose
import kotlin.math.abs

/**
 * Lines a photo up with the mountains by its skyline: the live camera's own outline finder and matcher
 * ([SkylineExtractor], [SkylineMatcher]) run on one still picture. The matcher starts within 20° of a direction and 10°
 * of a tilt, and a photo records no tilt (and often no direction), so it is started from several.
 */
object PhotoAligner {
    /** [points]: the outline found, in the pixels of the small picture that was searched. */
    class Match(val aim: PhotoAim, val errorDeg: Double, val points: List<BoundaryPoint>)

    /** Longest side of the picture to search, in pixels: enough for the outline, and quick. */
    const val SEARCH_SIDE = 640

    /** Tilts to start from; together they reach from about 21° down to 25° up. */
    private val PITCHES = listOf(0.0, 15.0, -12.0)

    /**
     * The aim that fits, or null when nothing fits clearly. [heading] null searches all round, and then answers only if
     * a single direction fits. [argb] is the upright picture, [width] × [height].
     */
    fun align(width: Int, height: Int, argb: IntArray, focal35Mm: Double, heading: Double?, skyline: TerrainSkyline, checkpoint: () -> Unit = {}): Match? {
        val points = SkylineExtractor.extract(width, height, brightened(width, height, argb)).skyline?.points ?: return null
        val w = width.toDouble(); val h = height.toDouble()
        val headings = if (heading != null) listOf(heading) else (0 until 360 step 30).map { it.toDouble() }
        // Evenly thinned: the search tries thousands of positions, and this many columns pin the shape down as well as all.
        val few = points.filterIndexed { i, _ -> i % maxOf(1, points.size / SEARCH_POINTS) == 0 }
        var best: Match? = null
        // The two meanings of "35 mm equivalent" differ by a few percent on a phone's 4:3 picture.
        for (focal in listOf(focal35Mm, PhotoAim.fromLongSide(focal35Mm, w, h)).filter { it in PhotoAim.MIN_FOCAL..PhotoAim.MAX_FOCAL }) {
            val lens = PhotoAim.lensFor(focal, w, h)
            for (start in headings) for (pitch in PITCHES) {
                checkpoint()
                val pose = CameraPose(start, pitch, 0.0)
                val result = SkylineMatcher.match(few, lens, pose, skyline, checkpoint)
                // Two directions fit about as well: guessing between them would put confident names on the wrong peaks.
                if (result.failure == MatchFailure.AMBIGUOUS) return null
                val match = result.match ?: continue
                val found = Match(PhotoAim(match.correction.apply(pose), focal), match.errorDeg, points)
                best?.let { if (abs(Geography.wrap180(it.aim.pose.heading - found.aim.pose.heading)) > SAME_DEG) return null }
                if (best == null || found.errorDeg < best.errorDeg) best = found
            }
            if (best != null) return best
        }
        return null
    }

    private const val SEARCH_POINTS = 70
    private const val SAME_DEG = 2.0

    /**
     * High in the mountains the sky is a deep blue that phones record darker than the outline finder takes for sky (it is
     * tuned for the live camera). A dark top of the picture is brought up to an ordinary sky's brightness, all colours
     * alike, so the outline itself doesn't move.
     */
    internal fun brightened(width: Int, height: Int, argb: IntArray): IntArray {
        val top = width * maxOf(3, height / 25)
        var sum = 0.0
        for (i in 0 until top) sum += .299 * (argb[i] shr 16 and 255) + .587 * (argb[i] shr 8 and 255) + .114 * (argb[i] and 255)
        val mean = sum / top
        if (mean >= DARK || mean < NIGHT) return argb
        val gain = SKY / mean
        fun up(value: Int) = (value * gain).toInt().coerceAtMost(255)
        return IntArray(argb.size) { i -> val c = argb[i]; (255 shl 24) or (up(c shr 16 and 255) shl 16) or (up(c shr 8 and 255) shl 8) or up(c and 255) }
    }
    private const val DARK = 110.0
    private const val SKY = 135.0
    /** Darker than this is a night or a covered lens, not a deep sky. */
    private const val NIGHT = 40.0
}
