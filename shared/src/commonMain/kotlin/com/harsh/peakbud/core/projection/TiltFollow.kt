package com.harsh.peakbud.core.projection

import kotlin.math.abs

/**
 * How far Home's drawn panorama follows the phone's tilt.
 *
 * Home is usually read with the phone held like a book, its back pointing 40–70° below level; following that literally
 * would push the mountains off the top of the screen. So tilt only counts while the phone is held up to sight along
 * (within [FULL_DEG] of level, fading out by [OFF_DEG]), and each degree moves the view by at most [LIMIT_DEG].
 */
object TiltFollow {
    const val LIMIT_DEG = 15.0
    const val FULL_DEG = 20.0
    const val OFF_DEG = 35.0

    /** Degrees to look up (positive) or down for a phone whose back points [pitchDeg] above level. */
    fun lookDeg(pitchDeg: Double): Double {
        if (!pitchDeg.isFinite()) return 0.0
        val weight = ((OFF_DEG - abs(pitchDeg)) / (OFF_DEG - FULL_DEG)).coerceIn(0.0, 1.0)
        return pitchDeg.coerceIn(-LIMIT_DEG, LIMIT_DEG) * weight
    }
}
