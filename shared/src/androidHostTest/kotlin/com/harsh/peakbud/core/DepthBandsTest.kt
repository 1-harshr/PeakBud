package com.harsh.peakbud.core

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.projection.DepthLayers
import com.harsh.peakbud.core.projection.PanoramaProjector
import com.harsh.peakbud.core.terrain.TerrainEngine
import org.junit.Assert.*
import org.junit.Test

/** Depth bands: the highest terrain per distance band and azimuth, drawn far to near on Home. */
class DepthBandsTest {
    private val origin = GeoPoint(46.0, 7.5)
    private val observer = Observer(origin, 0.0, heightUncertaintyM = 0.0)

    /** A 1,000 m wall 2–2.5 km away between bearings 0° and 90°, and a 3,000 m range 49–51 km away all around. */
    private val layered = object : Terrain {
        override val datum = VerticalDatum.EGM96
        override val resolutionM = 30.0
        override val heightErrorM = 0.0
        override fun sample(point: GeoPoint): TerrainSample {
            val d = Geography.distance(origin, point)
            val b = Geography.bearing(origin, point)
            return TerrainSample.Valid(when {
                d in 2_000.0..2_500.0 && b in 0.0..90.0 -> 1_000.0
                d in 49_000.0..51_000.0 -> 3_000.0
                else -> 0.0
            })
        }
    }

    private fun angle(heightM: Double, distanceM: Double) = Geography.elevationAngle(observer.heightM, heightM, distanceM, Geography.REFRACTION_K)

    @Test fun bandsCoverTheSceneRadiusOnly() {
        assertEquals(listOf(0.0, 2_000.0, 5_000.0, 12_000.0, 30_000.0), DepthBands.startsFor(50_000.0))
        assertEquals(DepthBands.BAND_STARTS_M, DepthBands.startsFor(150_000.0))
        assertEquals(listOf(0.0), DepthBands.startsFor(1_500.0))
        val scene = TerrainEngine().calculate(observer, layered, emptyList(), CalculationSettings(60_000.0))
        val depth = scene.depth!!
        assertEquals(5, depth.count)
        assertEquals(30_000.0, depth.endM(3, scene.radiusM), 0.0)
        assertEquals(60_000.0, depth.endM(4, scene.radiusM), 0.0)
        assertEquals(1, depth.bandOf(2_000.0)); assertEquals(0, depth.bandOf(1_999.0)); assertEquals(4, depth.bandOf(90_000.0))
    }

    @Test fun eachBandHoldsItsOwnHighestTerrainAndTheUnionIsTheSkyline() {
        val scene = TerrainEngine().calculate(observer, layered, emptyList(), CalculationSettings(60_000.0))
        val depth = scene.depth!!
        val bandOfRange = depth.bandOf(50_000.0)
        assertEquals(4, bandOfRange)
        scene.horizon.forEachIndexed { i, sample ->
            val wall = sample.bearingDeg in 1.0..89.0
            // Near band (0-2 km) and 2-5 km band: flat ground, or the wall where there is one.
            val band1 = depth.angleDeg(1, i)!!
            val edge = sample.bearingDeg < 1.0 || sample.bearingDeg > 359.0 || sample.bearingDeg in 89.0..91.0
            if (edge) Unit
            else if (wall) assertTrue("wall at ${sample.bearingDeg}", band1 > 20.0 && band1 < angle(1_000.0, 1_990.0))
            else assertEquals(angle(0.0, 5_000.0), band1, .05)
            // The range sits in the 30-70 km band at its real angle, whether or not the wall hides it.
            assertEquals(angle(3_000.0, 49_000.0), depth.angleDeg(bandOfRange, i)!!, .03)
            // Highest band equals the skyline angle.
            val top = (0 until depth.count).mapNotNull { depth.angleDeg(it, i) }.max()
            assertEquals(sample.elevationDeg!!, top, 1e-4)
        }
        // Behind the wall the skyline is the wall; elsewhere the far range.
        val east = scene.horizon.indexOfFirst { it.bearingDeg == 45.0 }
        assertEquals(depth.angleDeg(1, east)!!, scene.horizon[east].elevationDeg!!, 1e-4)
        val west = scene.horizon.indexOfFirst { it.bearingDeg == 270.0 }
        assertEquals(depth.angleDeg(4, west)!!, scene.horizon[west].elevationDeg!!, 1e-4)
    }

    @Test fun missingTerrainLeavesBandsEmptyAndBreaksTheirOutlines() {
        // No terrain beyond 10 km to the south (tiles never downloaded), and a hole of no data at 3-4 km to the west.
        val patchy = object : Terrain by layered {
            override fun sample(point: GeoPoint): TerrainSample {
                val d = Geography.distance(origin, point); val b = Geography.bearing(origin, point)
                if (b in 150.0..210.0 && d > 10_000) return TerrainSample.TileMissing
                if (b in 260.0..280.0 && d in 3_000.0..4_000.0) return TerrainSample.NoData
                return layered.sample(point)
            }
        }
        val scene = TerrainEngine().calculate(observer, patchy, emptyList(), CalculationSettings(60_000.0, coverageM = 8_000.0))
        val depth = scene.depth!!
        val south = scene.horizon.indexOfFirst { it.bearingDeg == 180.0 }
        assertNotNull(depth.angleDeg(2, south)) // 5-12 km: terrain up to 10 km
        for (band in 3 until depth.count) assertNull("band $band", depth.angleDeg(band, south))
        assertTrue(scene.horizon[south].complete)
        // The no-data hole makes the skyline incomplete there; every band's outline breaks with it.
        val west = scene.horizon.indexOfFirst { it.bearingDeg == 270.0 }
        assertFalse(scene.horizon[west].complete)
        val layers = DepthLayers.bands(scene.horizon, depth)
        for (band in layers.indices) {
            assertFalse(layers[band].first { it.bearingDeg == 270.0 }.complete)
            val segments = PanoramaProjector.horizonSegments(layers[band], 270.0, 40.0)
            assertTrue(segments.none { s -> s.any { it.bearingDeg == 270.0 } })
        }
        // Far bands are missing to the south, so their outline splits there.
        assertFalse(layers[4].first { it.bearingDeg == 180.0 }.complete)
        assertTrue(PanoramaProjector.horizonSegments(layers[4], 180.0, 40.0).none { seg -> seg.any { it.bearingDeg == 180.0 } })
        assertTrue(PanoramaProjector.horizonSegments(layers[2], 180.0, 40.0).any { seg -> seg.any { it.bearingDeg == 180.0 } })
    }

    @Test fun summitNodesGoIntoTheirOwnBand() {
        val horizon = List(4) { HorizonSample(it * 1.0, 1.0, 40_000.0, true) }
        val depth = DepthBands(listOf(0.0, 2_000.0, 30_000.0), listOf(floatArrayOf(.2f, .2f, .2f, .2f), floatArrayOf(Float.NaN, .5f, .5f, .5f), floatArrayOf(1f, 1f, 1f, 1f)))
        val node = HorizonSample(1.5, 1.2, 35_000.0, true)
        val outline = (horizon + node).sortedBy { it.bearingDeg }
        val layers = DepthLayers.bands(horizon, depth, outline)
        assertEquals(listOf(0.0, 1.0, 1.5, 2.0, 3.0), layers[2].map { it.bearingDeg })
        assertEquals(1.2, layers[2][2].elevationDeg!!, 0.0)
        assertEquals(4, layers[0].size)
        assertFalse(layers[1][0].complete); assertNull(layers[1][0].elevationDeg)
        assertTrue(layers[1][1].complete); assertEquals(.5, layers[1][1].elevationDeg!!, 1e-6)
    }

    @Test fun scenesWithEqualBandsAreEqual() {
        val a = DepthBands(listOf(0.0), listOf(floatArrayOf(1f, Float.NaN)))
        val b = DepthBands(listOf(0.0), listOf(floatArrayOf(1f, Float.NaN)))
        assertEquals(a, b); assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, DepthBands(listOf(0.0), listOf(floatArrayOf(2f, Float.NaN))))
    }

    @Test fun aSlopeRunningAcrossABandBoundaryIsNotARidge() {
        // Ground rising steadily from 1 km to 8 km (crosses the 2 and 5 km boundaries), with a ridge at 10 km.
        val slope = object : Terrain by layered {
            override fun sample(point: GeoPoint): TerrainSample {
                val d = Geography.distance(origin, point)
                return TerrainSample.Valid(when {
                    d in 1_000.0..8_000.0 -> (d - 1_000.0) * 0.2
                    d in 9_500.0..10_500.0 -> 2_500.0
                    else -> 0.0
                })
            }
        }
        val scene = TerrainEngine().calculate(observer, slope, emptyList(), CalculationSettings(20_000.0))
        val depth = scene.depth!!
        val i = scene.horizon.indexOfFirst { it.bearingDeg == 90.0 }
        assertFalse("2-5 km top is only where the slope leaves the band", depth.isRidge(1, i))
        assertTrue("5-12 km top is the ridge at 10 km", depth.isRidge(2, i))
        // Bands built without edge flags count every top as a ridge.
        assertTrue(DepthBands(listOf(0.0), listOf(floatArrayOf(1f))).isRidge(0, 0))
    }
}
