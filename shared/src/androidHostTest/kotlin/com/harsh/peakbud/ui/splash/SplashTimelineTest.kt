package com.harsh.peakbud.ui.splash

import com.harsh.peakbud.ui.splash.SplashTimeline.CROUCH_MS
import com.harsh.peakbud.ui.splash.SplashTimeline.HOLD_MS
import com.harsh.peakbud.ui.splash.SplashTimeline.TOTAL_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashTimelineTest {
    @Test fun holdsStillWithCredits() {
        val f = SplashTimeline.frame(HOLD_MS - 1f)
        assertEquals(1f, f.scale, 1e-5f); assertEquals(1f, f.iconAlpha, 1e-5f); assertEquals(1f, f.creditsAlpha, 1e-5f)
        assertFalse(f.window); assertEquals(1f, f.overlayAlpha, 1e-5f)
    }

    @Test fun crouchesBeforeTheLeap() {
        val f = SplashTimeline.frame((HOLD_MS + CROUCH_MS).toFloat())
        assertEquals(SplashTimeline.CROUCH_SCALE, f.scale, 1e-4f)
        assertEquals(0f, f.creditsAlpha, 1e-5f)
        assertFalse(f.window)
    }

    @Test fun zoomOpensAWindowAndGrowsSteadily() {
        var last = 0f
        for (t in HOLD_MS + CROUCH_MS + 10..TOTAL_MS step 10) {
            val f = SplashTimeline.frame(t.toFloat())
            assertTrue(f.window); assertTrue(f.scale >= last); last = f.scale
        }
    }

    @Test fun endsInvisibleAndFullyZoomed() {
        val f = SplashTimeline.frame(TOTAL_MS.toFloat())
        assertEquals(SplashTimeline.END_SCALE, f.scale, 1e-2f)
        assertEquals(0f, f.overlayAlpha, 1e-5f); assertEquals(0f, f.iconAlpha, 1e-5f)
    }
}
