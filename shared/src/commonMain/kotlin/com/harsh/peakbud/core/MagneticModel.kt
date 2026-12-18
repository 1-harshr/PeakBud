/*
 * Ported from android.hardware.GeomagneticField (Android Open Source Project, Apache License 2.0), so iOS and Android
 * use the same World Magnetic Model (WMM2020 coefficients, as in Android 16) and the same arithmetic.
 */
package com.harsh.peakbud.core

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Magnetic declination (degrees east of true north) from the World Magnetic Model. */
object MagneticModel {
    private const val EARTH_SEMI_MAJOR_AXIS_KM = 6378.137
    private const val EARTH_SEMI_MINOR_AXIS_KM = 6356.7523142
    private const val EARTH_REFERENCE_RADIUS_KM = 6371.2
    /** 2020-01-01T00:00:00Z, the model's epoch. */
    private const val BASE_TIME_MS = 1_577_836_800_000L

    private val G = arrayOf(
        doubleArrayOf(0.0),
        doubleArrayOf(-29404.5, -1450.7),
        doubleArrayOf(-2500.0, 2982.0, 1676.8),
        doubleArrayOf(1363.9, -2381.0, 1236.2, 525.7),
        doubleArrayOf(903.1, 809.4, 86.2, -309.4, 47.9),
        doubleArrayOf(-234.4, 363.1, 187.8, -140.7, -151.2, 13.7),
        doubleArrayOf(65.9, 65.6, 73.0, -121.5, -36.2, 13.5, -64.7),
        doubleArrayOf(80.6, -76.8, -8.3, 56.5, 15.8, 6.4, -7.2, 9.8),
        doubleArrayOf(23.6, 9.8, -17.5, -0.4, -21.1, 15.3, 13.7, -16.5, -0.3),
        doubleArrayOf(5.0, 8.2, 2.9, -1.4, -1.1, -13.3, 1.1, 8.9, -9.3, -11.9),
        doubleArrayOf(-1.9, -6.2, -0.1, 1.7, -0.9, 0.6, -0.9, 1.9, 1.4, -2.4, -3.9),
        doubleArrayOf(3.0, -1.4, -2.5, 2.4, -0.9, 0.3, -0.7, -0.1, 1.4, -0.6, 0.2, 3.1),
        doubleArrayOf(-2.0, -0.1, 0.5, 1.3, -1.2, 0.7, 0.3, 0.5, -0.2, -0.5, 0.1, -1.1, -0.3))
    private val H = arrayOf(
        doubleArrayOf(0.0),
        doubleArrayOf(0.0, 4652.9),
        doubleArrayOf(0.0, -2991.6, -734.8),
        doubleArrayOf(0.0, -82.2, 241.8, -542.9),
        doubleArrayOf(0.0, 282.0, -158.4, 199.8, -350.1),
        doubleArrayOf(0.0, 47.7, 208.4, -121.3, 32.2, 99.1),
        doubleArrayOf(0.0, -19.1, 25.0, 52.7, -64.4, 9.0, 68.1),
        doubleArrayOf(0.0, -51.4, -16.8, 2.3, 23.5, -2.2, -27.2, -1.9),
        doubleArrayOf(0.0, 8.4, -15.3, 12.8, -11.8, 14.9, 3.6, -6.9, 2.8),
        doubleArrayOf(0.0, -23.3, 11.1, 9.8, -5.1, -6.2, 7.8, 0.4, -1.5, 9.7),
        doubleArrayOf(0.0, 3.4, -0.2, 3.5, 4.8, -8.6, -0.1, -4.2, -3.4, -0.1, -8.8),
        doubleArrayOf(0.0, 0.0, 2.6, -0.5, -0.4, 0.6, -0.2, -1.7, -1.6, -3.0, -2.0, -2.6),
        doubleArrayOf(0.0, -1.2, 0.5, 1.3, -1.8, 0.1, 0.7, -0.1, 0.6, 0.2, -0.9, 0.0, 0.5))
    private val DELTA_G = arrayOf(
        doubleArrayOf(0.0),
        doubleArrayOf(6.7, 7.7),
        doubleArrayOf(-11.5, -7.1, -2.2),
        doubleArrayOf(2.8, -6.2, 3.4, -12.2),
        doubleArrayOf(-1.1, -1.6, -6.0, 5.4, -5.5),
        doubleArrayOf(-0.3, 0.6, -0.7, 0.1, 1.2, 1.0),
        doubleArrayOf(-0.6, -0.4, 0.5, 1.4, -1.4, 0.0, 0.8),
        doubleArrayOf(-0.1, -0.3, -0.1, 0.7, 0.2, -0.5, -0.8, 1.0),
        doubleArrayOf(-0.1, 0.1, -0.1, 0.5, -0.1, 0.4, 0.5, 0.0, 0.4),
        doubleArrayOf(-0.1, -0.2, 0.0, 0.4, -0.3, 0.0, 0.3, 0.0, 0.0, -0.4),
        doubleArrayOf(0.0, 0.0, 0.0, 0.2, -0.1, -0.2, 0.0, -0.1, -0.2, -0.1, 0.0),
        doubleArrayOf(0.0, -0.1, 0.0, 0.0, 0.0, -0.1, 0.0, 0.0, -0.1, -0.1, -0.1, -0.1),
        doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -0.1))
    private val DELTA_H = arrayOf(
        doubleArrayOf(0.0),
        doubleArrayOf(0.0, -25.1),
        doubleArrayOf(0.0, -30.2, -23.9),
        doubleArrayOf(0.0, 5.7, -1.0, 1.1),
        doubleArrayOf(0.0, 0.2, 6.9, 3.7, -5.6),
        doubleArrayOf(0.0, 0.1, 2.5, -0.9, 3.0, 0.5),
        doubleArrayOf(0.0, 0.1, -1.8, -1.4, 0.9, 0.1, 1.0),
        doubleArrayOf(0.0, 0.5, 0.6, -0.7, -0.2, -1.2, 0.2, 0.3),
        doubleArrayOf(0.0, -0.3, 0.7, -0.2, 0.5, -0.3, -0.5, 0.4, 0.1),
        doubleArrayOf(0.0, -0.3, 0.2, -0.4, 0.4, 0.1, 0.0, -0.2, 0.5, 0.2),
        doubleArrayOf(0.0, 0.0, 0.1, -0.3, 0.1, -0.2, 0.1, 0.0, -0.1, 0.2, 0.0),
        doubleArrayOf(0.0, 0.0, 0.1, 0.0, 0.2, 0.0, 0.0, 0.1, 0.0, -0.1, 0.0, 0.0),
        doubleArrayOf(0.0, 0.0, 0.0, -0.1, 0.1, 0.0, 0.0, 0.0, 0.1, 0.0, 0.0, 0.0, -0.1))
    private val SCHMIDT = run {
        val maxN = G.size
        val table = arrayOfNulls<DoubleArray>(maxN + 1)
        table[0] = doubleArrayOf(1.0)
        for (n in 1..maxN) {
            val row = DoubleArray(n + 1)
            row[0] = table[n - 1]!![0] * (2 * n - 1) / n.toDouble()
            for (m in 1..n) row[m] = row[m - 1] * sqrt((n - m + 1) * (if (m == 1) 2 else 1) / (n + m).toDouble())
            table[n] = row
        }
        table.requireNoNulls()
    }

    fun declination(latitude: Double, longitude: Double, altitudeM: Double, epochMs: Long): Double {
        val maxN = G.size
        val gdLatitude = min(90.0 - 1e-5, max(-90.0 + 1e-5, latitude))
        // Geodetic to geocentric coordinates.
        val altitudeKm = altitudeM / 1000.0
        val a2 = EARTH_SEMI_MAJOR_AXIS_KM * EARTH_SEMI_MAJOR_AXIS_KM
        val b2 = EARTH_SEMI_MINOR_AXIS_KM * EARTH_SEMI_MINOR_AXIS_KM
        val gdLatRad = gdLatitude * PI / 180.0
        val clat = cos(gdLatRad)
        val slat = sin(gdLatRad)
        val tlat = slat / clat
        val latRad = sqrt(a2 * clat * clat + b2 * slat * slat)
        val gcLatitudeRad = atan(tlat * (latRad * altitudeKm + b2) / (latRad * altitudeKm + a2))
        val gcLongitudeRad = longitude * PI / 180.0
        val radSq = altitudeKm * altitudeKm + 2 * altitudeKm * sqrt(a2 * clat * clat + b2 * slat * slat) +
            (a2 * a2 * clat * clat + b2 * b2 * slat * slat) / (a2 * clat * clat + b2 * slat * slat)
        val gcRadiusKm = sqrt(radSq)

        // Associated Legendre polynomials and their derivatives at the colatitude.
        val theta = PI / 2.0 - gcLatitudeRad
        val ct = cos(theta)
        val st = sin(theta)
        val p = Array(maxN) { DoubleArray(it + 1) }
        val dp = Array(maxN) { DoubleArray(it + 1) }
        p[0][0] = 1.0
        for (n in 1 until maxN) for (m in 0..n) {
            if (n == m) {
                p[n][m] = st * p[n - 1][m - 1]
                dp[n][m] = ct * p[n - 1][m - 1] + st * dp[n - 1][m - 1]
            } else if (n == 1 || m == n - 1) {
                p[n][m] = ct * p[n - 1][m]
                dp[n][m] = -st * p[n - 1][m] + ct * dp[n - 1][m]
            } else {
                val k = ((n - 1) * (n - 1) - m * m) / ((2 * n - 1) * (2 * n - 3)).toDouble()
                p[n][m] = ct * p[n - 1][m] - k * p[n - 2][m]
                dp[n][m] = -st * p[n - 1][m] + ct * dp[n - 1][m] - k * dp[n - 2][m]
            }
        }

        val radiusPower = DoubleArray(maxN + 2)
        radiusPower[0] = 1.0
        radiusPower[1] = EARTH_REFERENCE_RADIUS_KM / gcRadiusKm
        for (i in 2 until radiusPower.size) radiusPower[i] = radiusPower[i - 1] * radiusPower[1]
        val sinM = DoubleArray(maxN) { sin(it * gcLongitudeRad) }
        val cosM = DoubleArray(maxN) { cos(it * gcLongitudeRad) }
        val inverseCosLatitude = 1.0 / cos(gcLatitudeRad)
        val years = (epochMs - BASE_TIME_MS) / (365.0 * 24 * 60 * 60 * 1000)

        var gcX = 0.0
        var gcY = 0.0
        var gcZ = 0.0
        for (n in 1 until maxN) for (m in 0..n) {
            val g = G[n][m] + years * DELTA_G[n][m]
            val h = H[n][m] + years * DELTA_H[n][m]
            gcX += radiusPower[n + 2] * (g * cosM[m] + h * sinM[m]) * dp[n][m] * SCHMIDT[n][m]
            gcY += radiusPower[n + 2] * m * (g * sinM[m] - h * cosM[m]) * p[n][m] * SCHMIDT[n][m] * inverseCosLatitude
            gcZ -= (n + 1) * radiusPower[n + 2] * (g * cosM[m] + h * sinM[m]) * p[n][m] * SCHMIDT[n][m]
        }
        // Rotate back to geodetic north/east; only X and Y matter for declination.
        val latDiff = gdLatRad - gcLatitudeRad
        val x = gcX * cos(latDiff) + gcZ * sin(latDiff)
        return atan2(gcY, x) * 180.0 / PI
    }
}
