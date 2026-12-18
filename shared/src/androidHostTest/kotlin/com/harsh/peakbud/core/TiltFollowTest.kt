package com.harsh.peakbud.core

import com.harsh.peakbud.core.projection.TiltFollow
import org.junit.Assert.assertEquals
import org.junit.Test

class TiltFollowTest {
    @Test fun raisedPhoneFollowsTiltOneToOne() {
        assertEquals(0.0, TiltFollow.lookDeg(0.0), 1e-9)
        assertEquals(8.0, TiltFollow.lookDeg(8.0), 1e-9)
        assertEquals(-12.0, TiltFollow.lookDeg(-12.0), 1e-9)
    }

    @Test fun lookIsCappedSoTheViewCannotRunAway() {
        assertEquals(15.0, TiltFollow.lookDeg(18.0), 1e-9)
        assertEquals(-15.0, TiltFollow.lookDeg(-20.0), 1e-9)
    }

    @Test fun readingPostureAndFlatPhoneDoNotMoveTheView() {
        for (pitch in listOf(-35.0, -45.0, -70.0, -90.0, 40.0, 90.0)) assertEquals("$pitch", 0.0, TiltFollow.lookDeg(pitch), 1e-9)
        assertEquals(0.0, TiltFollow.lookDeg(Double.NaN), 1e-9)
    }

    @Test fun fadesOutSmoothlyBetweenRaisedAndReading() {
        var previous = TiltFollow.lookDeg(-20.0)
        var pitch = -20.5
        while (pitch >= -35.0) {
            val now = TiltFollow.lookDeg(pitch)
            assert(kotlin.math.abs(now - previous) < 1.0) { "jump at $pitch: $previous -> $now" }
            previous = now; pitch -= .5
        }
    }
}
