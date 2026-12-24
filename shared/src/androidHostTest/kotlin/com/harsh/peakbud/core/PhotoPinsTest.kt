package com.harsh.peakbud.core

import androidx.compose.ui.geometry.Size
import com.harsh.peakbud.ui.theme.PeakPins
import com.harsh.peakbud.ui.theme.PinCandidate
import org.junit.Assert.*
import org.junit.Test

/** Names on a photo: every one whole inside the picture, whatever its shape and wherever the summits are. */
class PhotoPinsTest {
    private fun pin(x: Float, y: Float, name: String = "Kedarnath", height: String? = "6,940 m") = PinCandidate("$x $y $name", x, y, name, height)
    private fun arrange(size: Size, dp: Float, vararg pins: PinCandidate<String>) = PeakPins.arrange(dp, pins.toList(), size) { it.length * 7.2f * dp }
    // The shapes photos come in, all with the same diagonal.
    private val shapes = listOf(Size(698f, 349f), Size(624f, 468f), Size(551f, 551f), Size(382f, 680f), Size(760f, 176f))

    @Test fun everyNameIsWholeWhereverItsSummitIs() {
        for (dp in listOf(.5f, 1f, 3.7f)) for (shape in shapes) {
            val size = shape * dp
            var shown = 0; var total = 0
            for (ix in 0..40) for (iy in 0..40) {
                val x = size.width * ix / 40; val y = size.height * iy / 40
                total++
                val placed = arrange(size, dp, pin(x, y)).singleOrNull() ?: continue
                shown++
                val pill = placed.shape.bounds(13 * dp)
                assertTrue("$shape $x $y: $pill", pill.left >= 0 && pill.top >= 0 && pill.right <= size.width && pill.bottom <= size.height)
                // The pill never lies over its own dot.
                assertTrue("$shape $x $y: stick", kotlin.math.abs(placed.shape.stickTop - y) >= 8 * dp)
            }
            // Only a summit on the very edge goes without a name.
            assertTrue("$shape: $shown of $total", shown > total * .93)
        }
    }

    @Test fun awayFromTheEdgesAPinLooksAsItDoesEverywhere() {
        val placed = arrange(Size(624f, 468f), 1f, pin(200f, 300f)).single()
        assertEquals(55f, placed.shape.tilt, 0f)
        assertEquals(244f, placed.shape.stickTop, 0f)
        assertEquals(200f, placed.shape.startX, 0f)
        assertEquals("6,940 m", placed.height)
        // Two summits side by side there: the less important name gives way, as in the live views.
        assertEquals(1, arrange(Size(624f, 468f), 1f, pin(200f, 300f), pin(206f, 300f)).size)
    }

    @Test fun nearTheRightSideItLeansLeft() {
        val right = arrange(Size(624f, 468f), 1f, pin(610f, 300f)).single()
        assertEquals(-55f, right.shape.tilt, 0f)
        assertEquals("6,940 m", right.height)
    }

    @Test fun withLittleSkyEveryNameLiesFlat() {
        val wide = Size(698f, 349f)
        // The last one has the room to tilt, but one picture keeps one look.
        val placed = arrange(wide, 1f, pin(100f, 60f), pin(300f, 40f), pin(500f, 70f), pin(620f, 200f))
        assertEquals(4, placed.size)
        for (pin in placed) { assertEquals(0f, pin.shape.tilt, 0f); assertEquals("6,940 m", pin.height) }
        // One summit near the top among others with room lies flat alone.
        val mixed = arrange(wide, 1f, pin(100f, 40f), pin(300f, 250f), pin(500f, 230f))
        assertEquals(listOf(0f, 55f, 55f), mixed.map { it.shape.tilt })
        // Right at the top the name hangs under its summit.
        assertTrue(arrange(wide, 1f, pin(300f, 5f)).single().shape.stickTop > 5f)
    }

    @Test fun theHeightGoesBeforeTheNameAndNothingIsCut() {
        val narrow = Size(200f, 600f)
        val long = arrange(narrow, 1f, pin(100f, 20f, "Annapurna South Peak", "7,219 m")).single()
        assertNull(long.height)
        assertTrue(arrange(narrow, 1f, pin(100f, 20f, "A name far too long for so narrow a picture", null)).isEmpty())
        assertTrue(arrange(Size.Zero, 1f, pin(0f, 0f)).isEmpty())
    }
}
