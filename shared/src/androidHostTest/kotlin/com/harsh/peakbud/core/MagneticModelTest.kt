package com.harsh.peakbud.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected values come from android.hardware.GeomagneticField (Android 16 sources) run on the JVM. */
class MagneticModelTest {
    private val cases = listOf(
        doubleArrayOf(30.4598, 78.0644, 2000.0, 1.5846), doubleArrayOf(27.9881, 86.925, 5000.0, 0.1195),
        doubleArrayOf(51.4167, -116.2167, 1600.0, 14.3175), doubleArrayOf(-43.595, 170.142, 800.0, 24.3554),
        doubleArrayOf(23.7271, 92.7176, 1100.0, -0.7876), doubleArrayOf(64.1466, -21.9426, 0.0, -11.2223),
        doubleArrayOf(-33.9, 18.4, 50.0, -26.0287), doubleArrayOf(78.2, 15.6, 0.0, 12.5506),
        doubleArrayOf(0.0, 0.0, 0.0, -3.6885), doubleArrayOf(-54.8, -68.3, 20.0, 11.7175),
    )

    @Test fun matchesAndroidGeomagneticField() {
        for ((lat, lon, alt, expected) in cases.map { it.toList() }) {
            assertEquals("($lat, $lon)", expected, MagneticModel.declination(lat, lon, alt, 1_767_225_600_000L), 0.01)
        }
    }

    @Test fun followsSecularVariation() {
        assertEquals(-10.9189, MagneticModel.declination(64.1466, -21.9426, 0.0, 1_798_761_600_000L), 0.01)
        assertEquals(12.9834, MagneticModel.declination(78.2, 15.6, 0.0, 1_798_761_600_000L), 0.01)
    }
}
