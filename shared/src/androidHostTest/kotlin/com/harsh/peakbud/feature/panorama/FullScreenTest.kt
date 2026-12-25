package com.harsh.peakbud.feature.panorama

import org.junit.Assert.assertEquals
import org.junit.Test

/** Classic's full screen: Camera and Home have it; Peaks and Regions never hide the tab bar. */
class FullScreenTest {
    @Test fun onlyCameraAndHomeGoFullScreen() {
        assertEquals(listOf(true, true, false, false), (0..3).map { fullScreenTab(it, immersive = true) })
        assertEquals(listOf(false, false, false, false), (0..3).map { fullScreenTab(it, immersive = false) })
    }

    @Test fun photoIsTheLastItemWithOrWithoutRegions() {
        assertEquals(listOf(0, 1, 2, 3, null), (0..4).map { classicTab(it, regions = true) })
        assertEquals(listOf(0, 1, 2, null), (0..3).map { classicTab(it, regions = false) })
    }
}
