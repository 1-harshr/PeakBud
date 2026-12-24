package com.harsh.peakbud.core

import com.harsh.peakbud.core.alignment.TerrainSkyline
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.*
import com.harsh.peakbud.core.photo.*
import com.harsh.peakbud.core.projection.*
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class PhotoLabelTest {
    private val good = PhotoTags(30.7352, "N", 79.0669, "E", 3583.0, false, 355.0, "T", 26.0, "2024:10:05 06:12:30")

    @Test fun readsAWellFormedPhoto() {
        val facts = PhotoFacts.from(good)
        assertEquals(GeoPoint(30.7352, 79.0669), facts.point)
        assertEquals(355.0, facts.trueHeading(1.0)!!, 0.0)
        assertEquals(PhotoDate(2024, 10, 5, 6, 12), facts.taken)
        assertEquals(26.0, facts.focal35Mm!!, 0.0)
        // South and west, given as positive numbers with a letter or already signed.
        assertEquals(GeoPoint(-43.6, -70.1), PhotoFacts.from(good.copy(latitude = 43.6, latitudeRef = "S", longitude = 70.1, longitudeRef = "W")).point)
        assertEquals(GeoPoint(-43.6, -70.1), PhotoFacts.from(good.copy(latitude = -43.6, latitudeRef = "S", longitude = -70.1, longitudeRef = null)).point)
    }
    @Test fun magneticDirectionIsTurnedToTrueNorth() {
        val facts = PhotoFacts.from(good.copy(directionRef = "M"))
        assertEquals(5.0, facts.trueHeading(10.0)!!, 1e-9)
        assertEquals(355.0, facts.trueHeading(Double.NaN)!!, 1e-9)
    }
    @Test fun impossibleTagsAreDroppedOneByOne() {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, 91.0, -1e300)) assertNull(PhotoFacts.from(good.copy(latitude = bad, latitudeRef = null)).point)
        assertNull(PhotoFacts.from(good.copy(longitude = 181.0)).point)
        assertNull(PhotoFacts.from(good.copy(latitude = 0.0, longitude = 0.0)).point)
        assertNull(PhotoFacts.from(good.copy(longitude = null)).point)
        for (bad in listOf(-1.0, 361.0, Double.NaN)) assertNull(PhotoFacts.from(good.copy(direction = bad)).direction)
        assertEquals(0.0, PhotoFacts.from(good.copy(direction = 360.0)).direction!!, 0.0)
        for (bad in listOf(0.0, -5.0, 1e9, Double.NaN)) assertNull(PhotoFacts.from(good.copy(focal35Mm = bad)).focal35Mm)
        for (bad in listOf("", "0000:00:00 00:00:00", "2023:02:29 10:00:00", "2024:13:01 10:00:00", "2024:10:05 25:00:00", "yesterday", "9".repeat(5000)))
            assertNull(bad.take(20), PhotoFacts.from(good.copy(taken = bad)).taken)
        assertNotNull(PhotoFacts.from(good.copy(taken = "2024:02:29 10:00:00")).taken)
        assertNull(PhotoFacts.from(good.copy(altitudeM = 1e7)).altitudeM)
        // The rest of a photo with one bad tag is still used.
        assertNotNull(PhotoFacts.from(good.copy(direction = 999.0)).point)
    }
    @Test fun onlyAPhotoFromWellAboveTheGroundIsLiftedOffIt() {
        assertNull(PhotoFacts.from(good.copy(altitudeM = 3650.0)).raisedGroundM(3583.0))
        assertNull(PhotoFacts.from(good.copy(altitudeM = 2000.0)).raisedGroundM(3583.0))
        assertEquals(4200.0, PhotoFacts.from(good.copy(altitudeM = 4200.0)).raisedGroundM(3583.0)!!, 0.0)
    }
    @Test fun focalLengthGivesTheKnownFieldOfView() {
        // 26 mm on a 4:3 phone picture: 79.5° on the diagonal, 67.3° along the long side.
        val lens = PhotoAim(CameraPose(0.0, 0.0, 0.0), 26.0).lens(4000.0, 3000.0)
        assertEquals(67.3, lens.fieldOfView(4000, 3000).first, .1)
        assertEquals(2 * toDegrees(atan(43.2666 / 2 / 26)), 2 * toDegrees(atan(2500 / lens.fx)), .01)
        // On a 3:2 picture both readings of "equivalent" are the same lens.
        assertEquals(26.0, PhotoAim.fromLongSide(26.0, 3600.0, 2400.0), .001)
    }
    @Test fun namesFollowTheFinger() {
        for (roll in listOf(0.0, 12.0, -20.0)) for (pitch in listOf(0.0, 20.0)) {
            val aim = PhotoAim(CameraPose(350.0, pitch, roll), 26.0)
            val w = 1200.0; val h = 900.0
            // A summit in the middle of the picture, dragged right and down.
            val before = CameraProjector.project(350.0, pitch, aim.pose, aim.lens(w, h))!!
            val moved = aim.dragged(60.0, 35.0, w, h)
            val after = CameraProjector.project(350.0, pitch, moved.pose, moved.lens(w, h))!!
            assertEquals("roll $roll pitch $pitch", 60.0, (after.x - before.x).toDouble(), 2.0)
            assertEquals("roll $roll pitch $pitch", 35.0, (after.y - before.y).toDouble(), 2.0)
        }
    }
    @Test fun pinchSpreadsAndTwistTurnsNamesTheWayTheFingersGo() {
        val aim = PhotoAim(CameraPose(0.0, 0.0, 0.0), 26.0)
        fun at(a: PhotoAim) = CameraProjector.project(10.0, 0.0, a.pose, a.lens(1000.0, 750.0))!!
        assertEquals((at(aim).x - 500) * 1.5f, at(aim.zoomed(1.5)).x - 500, .5f)
        // Clockwise: a name on the right goes down.
        assertTrue(at(aim.turned(5.0)).y > at(aim).y)
        // Nothing the fingers do can make an unusable aim.
        assertEquals(aim, aim.zoomed(Double.NaN)); assertEquals(aim, aim.dragged(Double.NaN, 0.0, 100.0, 100.0))
        assertEquals(PhotoAim.MAX_FOCAL, aim.zoomed(1e9).focal35Mm, 0.0)
    }
    @Test fun skylineStartsAThirdOfTheWayDown() {
        for (up in listOf(1.0, 12.0, 26.0)) {
            val aim = PhotoAim(CameraPose(0.0, PhotoAim.guessPitch(up, 26.0, 1200.0, 900.0), 0.0), 26.0)
            assertEquals(.36 * 900, CameraProjector.project(0.0, up, aim.pose, aim.lens(1200.0, 900.0))!!.y.toDouble(), 1.0)
        }
        assertEquals(35.0, PhotoAim.guessPitch(80.0, 26.0, 1200.0, 900.0), 0.0)
    }
    @Test fun guessFacesTheBiggestGroupOfPeaks() {
        fun peak(bearing: Double, up: Double, v: Visibility = Visibility.TERRAIN_VISIBLE) =
            PeakView(Peak("$bearing", "p", GeoPoint(30.0, 79.0), 6000.0, "t"), 9000.0, bearing, up, 6000.0, v, reason = PeakReason.VISIBLE)
        val peaks = listOf(peak(355.0, 20.0), peak(5.0, 22.0), peak(180.0, 3.0)) + List(9) { peak(90.0 + it, 25.0, Visibility.OCCLUDED) }
        assertTrue(abs(Geography.wrap180(PhotoAim.guessHeading(peaks, 60.0))) <= 10)
        assertEquals(0.0, PhotoAim.guessHeading(emptyList(), 60.0), 0.0)
        // A dozen low hills don't outweigh three snow peaks, and the summit underfoot counts for nothing.
        fun of(bearing: Double, heightM: Double, up: Double, distanceM: Double = 90_000.0) =
            PeakView(Peak("$bearing", "p", GeoPoint(30.0, 79.0), heightM, "t"), distanceM, bearing, up, heightM, Visibility.TERRAIN_VISIBLE, reason = PeakReason.VISIBLE)
        val hills = List(12) { of(180.0 + it * 2, 2_100.0, 1.0, 8_000.0) }; val giants = listOf(of(350.0, 7_100.0, 2.0), of(0.0, 6_900.0, 1.8), of(10.0, 7_800.0, 1.9))
        val underfoot = of(90.0, 8_000.0, 30.0, 40.0)
        assertTrue(abs(Geography.wrap180(PhotoAim.guessHeading(hills + giants + underfoot, 60.0))) <= 15)
        assertTrue(PhotoAim.ownSummit(underfoot) && !PhotoAim.ownSummit(hills[0]))
    }

    /** A made-up mountain skyline all round, never repeating. */
    private fun elevation(b: Double) = 12 + 4 * sin(toRadians(b * 3)) + 2.5 * sin(toRadians(b * 7 + 40)) + 1.2 * sin(toRadians(b * 17 + 10))
    private val skyline = TerrainSkyline(List(1800) { HorizonSample(it * .2, elevation(it * .2), 20_000.0, true) })
    private fun picture(aim: PhotoAim, w: Int, h: Int): IntArray {
        val lens = aim.lens(w.toDouble(), h.toDouble())
        return IntArray(w * h) { i ->
            val ray = CameraRays.world(i % w + .5, i / w + .5, lens, aim.pose)
            if (ray.elevation > elevation(ray.bearing)) 0xFF6FA8E0.toInt() else 0xFF3A4038.toInt()
        }
    }
    @Test fun findsTheAimOfAPhotoFromItsSkyline() {
        val truth = PhotoAim(CameraPose(352.0, 9.0, 0.0), 26.0)
        val argb = picture(truth, 640, 480)
        // Compass 11° off, no tilt known.
        val near = PhotoAligner.align(640, 480, argb, 26.0, 3.0, skyline)!!
        assertEquals(0.0, Geography.wrap180(near.aim.pose.heading - 352.0), .4)
        assertEquals(9.0, near.aim.pose.pitch, .4)
        // No direction at all.
        val anywhere = PhotoAligner.align(640, 480, argb, 26.0, null, skyline)!!
        assertEquals(0.0, Geography.wrap180(anywhere.aim.pose.heading - 352.0), .4)
    }
    @Test fun deepBlueMountainSkyStillGivesTheSkyline() {
        val truth = PhotoAim(CameraPose(352.0, 9.0, 0.0), 26.0)
        val dark = picture(truth, 640, 480).map { if (it == 0xFF6FA8E0.toInt()) 0xFF285073.toInt() else 0xFF0C0E0C.toInt() }.toIntArray()
        assertEquals(0.0, Geography.wrap180(PhotoAligner.align(640, 480, dark, 26.0, 0.0, skyline)!!.aim.pose.heading - 352.0), .4)
        // At night there is nothing to find.
        assertNull(PhotoAligner.align(640, 480, IntArray(640 * 480) { 0xFF05070A.toInt() }, 26.0, 0.0, skyline))
    }
    @Test fun repeatingOrMissingSkylinesAreNotGuessed() {
        // The same ridge every 90°: no direction is the right one.
        fun same(b: Double) = 10 + 4 * sin(toRadians(b * 4)) + 2 * sin(toRadians(b * 12 + 30))
        val repeating = TerrainSkyline(List(1800) { HorizonSample(it * .2, same(it * .2), 20_000.0, true) })
        val lens = PhotoAim(CameraPose(40.0, 5.0, 0.0), 26.0).lens(640.0, 480.0)
        val argb = IntArray(640 * 480) { i -> val r = CameraRays.world(i % 640 + .5, i / 640 + .5, lens, CameraPose(40.0, 5.0, 0.0)); if (r.elevation > same(r.bearing)) 0xFF6FA8E0.toInt() else 0xFF3A4038.toInt() }
        assertNull(PhotoAligner.align(640, 480, argb, 26.0, null, repeating))
        assertNull(PhotoAligner.align(640, 480, IntArray(640 * 480) { 0xFF6FA8E0.toInt() }, 26.0, 40.0, skyline))
    }
}
