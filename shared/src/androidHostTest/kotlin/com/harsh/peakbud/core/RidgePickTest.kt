package com.harsh.peakbud.core

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.projection.RidgePick
import com.harsh.peakbud.core.terrain.TerrainEngine
import org.junit.Assert.*
import org.junit.Test

/** Tap a ridge on the drawn landscape: which layer it is and exactly how far its crest is. */
class RidgePickTest {
    private val origin = GeoPoint(46.0, 7.5)
    private val observer = Observer(origin, 0.0, heightUncertaintyM = 0.0)

    /** A 300 m hill crest 3.5 km away between bearings 0° and 90°, and a 3,000 m range crest 50 km away all around. */
    private val terrain = object : Terrain {
        override val datum = VerticalDatum.EGM96
        override val resolutionM = 30.0
        override val heightErrorM = 0.0
        override fun sample(point: GeoPoint): TerrainSample {
            val d = Geography.distance(origin, point)
            val b = Geography.bearing(origin, point)
            return TerrainSample.Valid(when {
                d in 3_000.0..4_000.0 && b in 0.0..90.0 -> 300.0 - kotlin.math.abs(d - 3_500.0) / 2
                d in 49_000.0..51_000.0 -> 3_000.0 - kotlin.math.abs(d - 50_000.0)
                else -> 0.0
            })
        }
    }
    private val scene = TerrainEngine().calculate(observer, terrain, emptyList(), CalculationSettings(60_000.0))

    @Test fun eachBandRecordsWhereItsCrestIs() {
        val depth = scene.depth!!
        val i = scene.horizon.indexOfFirst { it.bearingDeg in 40.0..50.0 }
        assertEquals(3_500.0, depth.crestDistanceM(depth.bandOf(3_500.0), i)!!, 60.0)
        assertEquals(50_000.0, depth.crestDistanceM(depth.bandOf(50_000.0), i)!!, 250.0)
        // Here the hill stands above the range, so the skyline is the hill's crest, at the same distance.
        assertEquals(scene.horizon[i].distanceM!!, depth.crestDistanceM(depth.bandOf(3_500.0), i)!!, 1.0)
    }

    @Test fun aTapPicksTheNearestLayerDrawnThere() {
        val depth = scene.depth!!
        val i = scene.horizon.indexOfFirst { it.bearingDeg in 40.0..50.0 }
        val bearing = scene.horizon[i].bearingDeg
        val hill = depth.angleDeg(depth.bandOf(3_500.0), i)!!
        val range = depth.angleDeg(depth.bandOf(50_000.0), i)!!
        assertTrue(hill > range)
        // On the hill: the hill, 3.5 km.
        assertEquals(3_500.0, RidgePick.at(scene.horizon, depth, bearing, hill - .5)!!.distanceM, 60.0)
        // Just above the hill's crest, within the slop: still the hill.
        assertEquals(depth.bandOf(3_500.0), RidgePick.at(scene.horizon, depth, bearing, hill + .1, slopDeg = .2)!!.band)
        // Sky: nothing.
        assertNull(RidgePick.at(scene.horizon, depth, bearing, hill + 2))
        // Where there is no hill, the range at 50 km.
        val j = scene.horizon.indexOfFirst { it.bearingDeg in 180.0..190.0 }
        val far = RidgePick.at(scene.horizon, depth, scene.horizon[j].bearingDeg, depth.angleDeg(depth.bandOf(50_000.0), j)!! - .05)!!
        assertEquals(50_000.0, far.distanceM, 250.0)
    }

    @Test fun withoutBandsTheSkylineAnswers() {
        val i = scene.horizon.indexOfFirst { it.bearingDeg in 180.0..190.0 }
        val s = scene.horizon[i]
        assertEquals(s.distanceM!!, RidgePick.at(scene.horizon, null, s.bearingDeg, s.elevationDeg!! - 1)!!.distanceM, 0.0)
        assertNull(RidgePick.at(scene.horizon, null, s.bearingDeg, s.elevationDeg!! + 1))
    }

    @Test fun slidingFollowsTheSkylineFromLayerToLayer() {
        val depth = scene.depth!!
        fun at(lo: Double, hi: Double) = scene.horizon.indexOfFirst { it.bearingDeg in lo..hi }
        val i = at(40.0, 50.0)
        val hill = RidgePick.at(scene.horizon, depth, scene.horizon[i].bearingDeg, depth.angleDeg(depth.bandOf(3_500.0), i)!! - .2)!!
        assertEquals(3_500.0, RidgePick.along(scene.horizon, depth, hill, scene.horizon[at(20.0, 30.0)].bearingDeg)!!.distanceM, 60.0)
        // Past the hill's end the skyline is the range behind it.
        val past = RidgePick.along(scene.horizon, depth, hill, scene.horizon[at(180.0, 190.0)].bearingDeg)!!
        assertEquals(50_000.0, past.distanceM, 250.0)
        // And back onto the hill where it stands above the range.
        assertEquals(3_500.0, RidgePick.along(scene.horizon, depth, past, scene.horizon[i].bearingDeg)!!.distanceM, 60.0)
    }

    @Test fun followingACrestStaysOnItsBand() {
        val depth = scene.depth!!
        fun at(lo: Double, hi: Double) = scene.horizon.indexOfFirst { it.bearingDeg in lo..hi }
        // The range, picked where it is the skyline, slid along its own crest behind where the hill stands: the hill
        // is drawn over it there, so the hill answers.
        val j = at(180.0, 190.0)
        val range = RidgePick.at(scene.horizon, depth, scene.horizon[j].bearingDeg, depth.angleDeg(depth.bandOf(50_000.0), j)!! - .05)!!
        val k = at(200.0, 210.0)
        val along = RidgePick.along(scene.horizon, depth, range, scene.horizon[k].bearingDeg, followCrest = true)!!
        assertEquals(range.band, along.band)
        assertEquals(50_000.0, along.distanceM, 250.0)
        assertEquals(3_500.0, RidgePick.along(scene.horizon, depth, range, scene.horizon[at(40.0, 50.0)].bearingDeg, followCrest = true)!!.distanceM, 60.0)
    }

    @Test fun withoutBandsSlidingFollowsTheSkyline() {
        val i = scene.horizon.indexOfFirst { it.bearingDeg in 180.0..190.0 }
        val j = scene.horizon.indexOfFirst { it.bearingDeg in 40.0..50.0 }
        val s = scene.horizon[i]
        val from = RidgePick.at(scene.horizon, null, s.bearingDeg, s.elevationDeg!!)!!
        assertEquals(scene.horizon[j].distanceM!!, RidgePick.along(scene.horizon, null, from, scene.horizon[j].bearingDeg)!!.distanceM, 0.0)
    }
}
