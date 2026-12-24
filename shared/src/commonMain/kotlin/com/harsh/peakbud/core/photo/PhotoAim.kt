package com.harsh.peakbud.core.photo

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.model.Visibility
import com.harsh.peakbud.core.projection.CameraLens
import com.harsh.peakbud.core.projection.CameraPose
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import kotlin.math.*

/**
 * Where a photo's camera pointed and how wide it saw: the same pose and pinhole lens the live camera view uses
 * (CameraProjector), so labels are placed by the same maths. Names are lined up by changing this.
 */
data class PhotoAim(val pose: CameraPose, val focal35Mm: Double) {
    /** The lens for the photo drawn [width] × [height] pixels, whatever the scale. */
    fun lens(width: Double, height: Double): CameraLens = lensFor(focal35Mm, width, height)

    /** The names moved by ([dx], [dy]) pixels on a photo drawn [width] × [height]: they follow the finger. */
    fun dragged(dx: Double, dy: Double, width: Double, height: Double): PhotoAim {
        if (!dx.isFinite() || !dy.isFinite()) return this
        val f = lens(width, height).fx
        val r = toRadians(pose.roll)
        // From the tilted picture back to level right and up.
        val right = dx * cos(r) + dy * sin(r)
        val up = dx * sin(r) - dy * cos(r)
        val pitch = (pose.pitch - toDegrees(atan(up / f))).coerceIn(-MAX_PITCH, MAX_PITCH)
        val turn = toDegrees(atan(right / f)) / cos(toRadians(pose.pitch)).coerceAtLeast(.3)
        return copy(pose = pose.copy(heading = Geography.wrap360(pose.heading - turn), pitch = pitch))
    }

    /** The names spread ([factor] over 1) or drawn together about the middle. */
    fun zoomed(factor: Double): PhotoAim =
        if (!factor.isFinite() || factor <= 0) this else copy(focal35Mm = (focal35Mm * factor).coerceIn(MIN_FOCAL, MAX_FOCAL))

    /** The names turned clockwise by [degrees], for a photo taken with the phone tilted. */
    fun turned(degrees: Double): PhotoAim =
        if (!degrees.isFinite()) this else copy(pose = pose.copy(roll = (pose.roll + degrees).coerceIn(-MAX_ROLL, MAX_ROLL)))

    companion object {
        const val MIN_FOCAL = 8.0
        const val MAX_FOCAL = 2_000.0
        /** The main camera of most phones, for a photo that doesn't say. */
        const val DEFAULT_FOCAL = 26.0
        private const val MAX_PITCH = 60.0
        private const val MAX_ROLL = 30.0
        /** Diagonal of a 36 × 24 mm frame: what a 35 mm equivalent compares (CIPA DCG-001), so it holds for any picture shape. */
        private const val FULL_FRAME_DIAGONAL_MM = 43.2666

        fun lensFor(focal35Mm: Double, width: Double, height: Double): CameraLens {
            val f = focal35Mm / FULL_FRAME_DIAGONAL_MM * hypot(width, height)
            return CameraLens(f, f, width / 2, height / 2)
        }

        /** Some makers compare the long side with 36 mm instead of the diagonal; the same lens in this app's terms. */
        fun fromLongSide(focal35Mm: Double, width: Double, height: Double): Double =
            focal35Mm / 36.0 * max(width, height) / hypot(width, height) * FULL_FRAME_DIAGONAL_MM

        /**
         * How far up the camera most likely looked, for a photo that records no tilt: mountain photos put the skyline,
         * [skylineDeg] above eye level, about a third of the way down.
         */
        fun guessPitch(skylineDeg: Double, focal35Mm: Double, width: Double, height: Double): Double =
            (skylineDeg - toDegrees(atan((.5 - .36) * height / lensFor(focal35Mm, width, height).fy))).coerceIn(-15.0, 35.0)

        /** A summit nearer than this is the one the photo was taken from: it isn't in the picture. */
        private const val OWN_SUMMIT_M = 150.0
        fun ownSummit(peak: PeakView): Boolean = peak.distanceM < OWN_SUMMIT_M

        /**
         * Which way to start facing when the photo doesn't say: where the most, and tallest, peaks in view fit in
         * [hfovDeg]. A summit counts by the cube of its height, so a row of low hills doesn't outweigh the big peaks
         * people take pictures of.
         */
        fun guessHeading(peaks: List<PeakView>, hfovDeg: Double): Double {
            val seen = peaks.filter { it.visibility == Visibility.TERRAIN_VISIBLE && it.elevationDeg != null && !ownSummit(it) }
            if (seen.isEmpty()) return 0.0
            fun height(peak: PeakView) = (peak.peak.publishedHeightM ?: peak.geometryHeightM ?: 0.0).coerceAtLeast(1.0)
            val tallest = seen.maxOf(::height)
            fun score(heading: Double) = seen.sumOf { peak ->
                val off = abs(Geography.wrap180(peak.bearingDeg - heading))
                if (off > hfovDeg / 2) 0.0 else (height(peak) / tallest).pow(3) * (1 + peak.elevationDeg!!.coerceIn(0.0, 30.0)) * (1 - off / hfovDeg)
            }
            return (0 until 360 step 5).maxBy { score(it.toDouble()) }.toDouble()
        }
    }
}
