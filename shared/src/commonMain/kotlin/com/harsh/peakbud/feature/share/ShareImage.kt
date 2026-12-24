package com.harsh.peakbud.feature.share

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.harsh.peakbud.ui.theme.CanvasText

/** The app's mark on everything it shares: its logo and name, drawn into the picture so they stay with it. */
class ShareBrand(val name: String, val logo: Painter)

/** One hundredth of the picture's shorter side: shared pictures scale with their own size, not the screen density. */
internal fun shareUnit(width: Int, height: Int): Float = minOf(width, height) / 100f

private const val LOGO = 8.5f
private const val NAME = 4f
private const val GAP = 2f

/** Width [drawBrand] takes, in pixels. */
internal fun brandWidth(brand: ShareBrand, text: CanvasText, unit: Float): Float = unit * (LOGO + GAP) + text.width(brand.name, unit * NAME)

/** Draws the logo tile and the app's name, ending at [right] and centred on [centreY]. */
internal fun DrawScope.drawBrand(brand: ShareBrand, text: CanvasText, right: Float, centreY: Float, unit: Float, shadow: Shadow? = null) {
    val left = right - brandWidth(brand, text, unit)
    val side = unit * LOGO
    translate(left, centreY - side / 2) { with(brand.logo) { draw(Size(side, side)) } }
    val size = unit * NAME
    val metrics = text.metrics(size)
    text.draw(this, brand.name, left + side + unit * GAP, centreY - (metrics.ascent + metrics.descent) / 2, size, Color.White, shadow = shadow)
}

/**
 * The skyline as shared: the [view] as it is on screen over a green band with the place and the direction and date
 * ([details]) on one side and the app's logo and name on the other.
 */
internal fun composeSharedView(view: ImageBitmap, details: Pair<String, String>, brand: ShareBrand, text: CanvasText, density: Density): ImageBitmap {
    val unit = shareUnit(view.width, view.height)
    val band = (unit * 16f).toInt()
    val width = view.width; val height = view.height + band
    val out = ImageBitmap(width, height)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(out), Size(width.toFloat(), height.toFloat())) {
        drawRect(BAND)
        drawImage(view)
        val pad = unit * 4.5f
        val centre = view.height + band / 2f
        drawBrand(brand, text, width - pad, centre, unit)
        val room = width - pad * 3 - brandWidth(brand, text, unit)
        val big = unit * 4f; val small = unit * 3.1f; val gap = unit * .6f
        val first = text.metrics(big); val second = text.metrics(small)
        val top = centre - (first.descent - first.ascent + gap + second.descent - second.ascent) / 2
        val firstBaseline = top - first.ascent
        text.draw(this, text.ellipsize(details.first, big, room), pad, firstBaseline, big, Color.White)
        text.draw(this, text.ellipsize(details.second, small, room), pad, firstBaseline + first.descent + gap - second.ascent, small, Color.White.copy(alpha = .8f))
    }
    return out
}

/** Darker than the logo tile, so the tile stands out on it. */
private val BAND = Color(0xFF16372A)
