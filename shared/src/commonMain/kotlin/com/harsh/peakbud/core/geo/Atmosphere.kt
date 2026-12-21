package com.harsh.peakbud.core.geo

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Whether distant terrain stands out from the sky through haze, after Koschmieder: the apparent contrast of a dark
 * object against the horizon sky falls as C = C₀·e^(−τ), where τ is the optical depth (extinction integrated along the
 * sight line). The eye's contrast threshold ε = 2 % defines the meteorological range of a horizontal path,
 * V = ln(1/ε)/β = 3.912/β, so a sea-level extinction β₀ follows from a stated range.
 *
 * Haze sits mostly in the lowest kilometres, so a sight line from a hill to high summits crosses far less of it than a
 * horizontal one. Aerosol extinction is taken to fall off with height as e^(−h/H), with the aerosol scale height
 * H = 1.2 km of Elterman's standard attenuation model (AFCRL-68-0153, 1968). The reference ranges are the two boundary
 * layer visibilities of the LOWTRAN/MODTRAN rural aerosol model: 23 km ("clear") and 5 km ("hazy").
 *
 * Terrain is treated as a black object against the horizon sky (C₀ = 1): sunlit snow can stand out a little farther,
 * shaded rock a little less. This is meant to say honestly "on clear days only", not to forecast.
 */
object Atmosphere {
    /** Koschmieder's threshold of contrast for a distant object against the sky. */
    const val CONTRAST_THRESHOLD = 0.02
    /** LOWTRAN/MODTRAN rural aerosol, "clear" (meteorological range at sea level). */
    const val CLEAR_RANGE_M = 23_000.0
    /** LOWTRAN/MODTRAN rural aerosol, "hazy": everyday air in valleys and plains. */
    const val HAZY_RANGE_M = 5_000.0
    /** Elterman (1968) aerosol scale height. */
    const val AEROSOL_SCALE_HEIGHT_M = 1_200.0
    /** Simpson intervals along the sight line; the integrand is smooth, so 16 already agree with 64 to well under 1 %. */
    const val STEPS = 16

    /**
     * Aerosol optical depth from an eye [eyeM] above sea level to ground [targetM] high, [distanceM] away, when the air at
     * sea level has meteorological range [rangeM]. The sight line is straight on the refraction-corrected Earth (see
     * [Horizon]), so mid-way it runs lower over the ground by s(d − s)/2R′.
     */
    fun opticalDepth(eyeM: Double, targetM: Double, distanceM: Double, rangeM: Double, steps: Int = STEPS): Double {
        require(distanceM >= 0 && rangeM > 0 && steps > 0 && steps % 2 == 0)
        if (distanceM == 0.0) return 0.0
        val extinction = ln(1 / CONTRAST_THRESHOLD) / rangeM
        val radius = Horizon.effectiveRadiusM()
        // Simpson's rule; the integrand is smooth (an exponential of a quadratic in s).
        var sum = 0.0
        for (i in 0..steps) {
            val s = distanceM * i / steps
            val height = eyeM + (targetM - eyeM) * s / distanceM - s * (distanceM - s) / (2 * radius)
            val weight = if (i == 0 || i == steps) 1 else if (i % 2 == 1) 4 else 2
            sum += weight * exp(-max(height, 0.0) / AEROSOL_SCALE_HEIGHT_M)
        }
        return extinction * sum * distanceM / (3 * steps)
    }

    /** Apparent contrast (0 to 1) of dark ground against the sky; it can be seen while this is at least [CONTRAST_THRESHOLD]. */
    fun contrast(eyeM: Double, targetM: Double, distanceM: Double, rangeM: Double): Double =
        exp(-opticalDepth(eyeM, targetM, distanceM, rangeM))

    fun visible(eyeM: Double, targetM: Double, distanceM: Double, rangeM: Double): Boolean =
        contrast(eyeM, targetM, distanceM, rangeM) >= CONTRAST_THRESHOLD

    /** True when everyday haze ([HAZY_RANGE_M]) would hide this ground: it shows only on clear days. */
    fun needsClearAir(eyeM: Double, targetM: Double, distanceM: Double): Boolean = !visible(eyeM, targetM, distanceM, HAZY_RANGE_M)
}
