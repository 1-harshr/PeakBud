package com.harsh.peakbud.ui.theme

import com.harsh.peakbud.core.toRadians
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import kotlin.math.*

/**
 * Colours for one pin: the dot and stick, the name half and the height half of the pill. A [dashedStick] marks a
 * peak that may be hidden (paired with a warning colour, so the meaning never rests on colour alone).
 */
data class PinStyle(val stick: Color, val dot: Color, val nameSurface: Color, val nameText: Color,
                    val heightSurface: Color, val heightText: Color, val ring: Color? = null, val dashedStick: Boolean = false)

/**
 * A peak that may get a pin: its summit on screen and the text of its pill. [heightEstimated] draws the height half
 * outlined instead of filled: the height comes from the terrain map because no published height is known.
 */
data class PinCandidate<T>(val item: T, val x: Float, val y: Float, val name: String, val height: String?, val heightEstimated: Boolean = false)

/**
 * Still, simple peak markers: a dot on the summit, a vertical stick of fixed length, and a pill tilted up and to the
 * right carrying the name and height. Nothing slides between rows; when two pins would collide, the less important one
 * is simply not labelled. Every pill rises left to right; near the right edge a pill runs off the screen rather than
 * flipping.
 */
object PeakPins {
    private val stickLength = 56.dp
    private val pillHeight = 26.dp
    private val padding = 10.dp
    private const val TILT = 55f
    private val cosT = cos(toRadians(TILT.toDouble())).toFloat()
    private val sinT = sin(toRadians(TILT.toDouble())).toFloat()

    private class Shape(val stickTop: Float, val nameWidth: Float, val length: Float)

    /** Pill size and stick top, shared by [place] and [draw] so collisions are tested on what is actually drawn. */
    private fun DrawScope.shape(text: CanvasText, sizePx: Float, y: Float, name: String, height: String?, top: Float): Shape {
        val pad = padding.toPx(); val thick = pillHeight.toPx()
        val nameWidth = text.width(name, sizePx) + pad * 2
        val length = nameWidth + (height?.let { text.width(it, sizePx) + pad * 2 } ?: 0f)
        val rise = length * sinT + thick * cosT / 2
        // Fixed stick, shortened only if the pill would leave the top of the view; it always stays vertical.
        val stickTop = max(y - stickLength.toPx(), min(y - 8.dp.toPx(), top + rise))
        return Shape(stickTop, nameWidth, length)
    }

    /**
     * Height a pin needs above its summit for its whole pill to stay inside the view, with [stick] of stick (at least
     * the shortest stick [draw] uses). Lets a view place summits low enough for their names to fit.
     */
    fun headroom(scope: DrawScope, text: CanvasText, textSizePx: Float, name: String, height: String?, stick: Float = 0f): Float = with(scope) {
        val pad = padding.toPx()
        val length = text.width(name, textSizePx) + pad * 2 + (height?.let { text.width(it, textSizePx) + pad * 2 } ?: 0f)
        length * sinT + pillHeight.toPx() * cosT / 2 + max(8.dp.toPx(), min(stick, stickLength.toPx()))
    }

    /** Corners of the tilted pill starting at the stick top, grown by [grow] on every side. */
    private fun pill(x: Float, s: Shape, r: Float, grow: Float): FloatArray {
        // Along the pill (dx, dy) = (cos, -sin); across it (nx, ny) = (sin, cos).
        val a = -grow; val b = s.length + grow; val h = r + grow
        fun cx(u: Float, v: Float) = x + u * cosT + v * sinT
        fun cy(u: Float, v: Float) = s.stickTop - u * sinT + v * cosT
        return floatArrayOf(cx(a, -h), cy(a, -h), cx(b, -h), cy(b, -h), cx(b, h), cy(b, h), cx(a, h), cy(a, h))
    }

    /** The stick and dot as an upright box. */
    private fun stick(x: Float, y: Float, s: Shape, half: Float) = floatArrayOf(x - half, s.stickTop, x + half, s.stickTop, x + half, y + half, x - half, y + half)

    /** Separating-axis test for two convex quadrilaterals given as x,y corner pairs. */
    private fun overlaps(p: FloatArray, q: FloatArray): Boolean {
        for (poly in arrayOf(p, q)) for (i in 0 until 4) {
            val j = (i + 1) % 4
            val ax = -(poly[j * 2 + 1] - poly[i * 2 + 1]); val ay = poly[j * 2] - poly[i * 2]
            var pMin = Float.POSITIVE_INFINITY; var pMax = Float.NEGATIVE_INFINITY
            var qMin = Float.POSITIVE_INFINITY; var qMax = Float.NEGATIVE_INFINITY
            for (k in 0 until 4) {
                val pp = p[k * 2] * ax + p[k * 2 + 1] * ay; pMin = min(pMin, pp); pMax = max(pMax, pp)
                val qq = q[k * 2] * ax + q[k * 2 + 1] * ay; qMin = min(qMin, qq); qMax = max(qMax, qq)
            }
            if (pMax < qMin || qMax < pMin) return false
        }
        return true
    }

    /**
     * Keeps pins in the given priority order whose pill, stick and dot touch no pin already kept. Pills are parallel but
     * start at different heights, so a horizontal gap alone does not keep them apart.
     */
    fun <T> place(scope: DrawScope, text: CanvasText, candidates: List<PinCandidate<T>>, textSizePx: Float, top: Float, maxPins: Int = 12): List<PinCandidate<T>> = with(scope) {
        val r = pillHeight.toPx() / 2; val gap = 2.dp.toPx(); val half = 5.5.dp.toPx()
        class Kept(val pill: FloatArray, val stick: FloatArray)
        val kept = ArrayList<Kept>(); val out = ArrayList<PinCandidate<T>>()
        for (c in candidates) {
            if (out.size >= maxPins) break
            val s = shape(text, textSizePx, c.y, c.name, c.height, top)
            val pill = pill(c.x, s, r, gap); val stick = stick(c.x, c.y, s, half)
            if (kept.any { overlaps(it.pill, pill) || overlaps(it.pill, stick) || overlaps(pill, it.stick) || overlaps(stick, it.stick) }) continue
            kept += Kept(pill, stick); out += c
        }
        out
    }

    /** Draws one pin with its dot at ([x], [y]); [top] is the highest y the pill may reach. Returns the tap area. */
    fun draw(scope: DrawScope, text: CanvasText, x: Float, y: Float, name: String, height: String?, style: PinStyle, textSizePx: Float, top: Float,
             heightEstimated: Boolean = false): Rect = with(scope) {
        val pad = padding.toPx(); val thick = pillHeight.toPx()
        val s = shape(text, textSizePx, y, name, height, top)
        val stickTop = s.stickTop; val nameWidth = s.nameWidth; val length = s.length
        drawLine(style.stick, Offset(x, y), Offset(x, stickTop), 1.5.dp.toPx(),
            pathEffect = if (style.dashedStick) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null)
        drawCircle(Color.Black.copy(alpha = .25f), 5.5.dp.toPx(), Offset(x, y))
        drawCircle(style.dot, 4.dp.toPx(), Offset(x, y))
        style.ring?.let { drawCircle(it, 6.dp.toPx(), Offset(x, y), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())) }

        val r = thick / 2
        translate(x, stickTop) {
            rotate(-TILT, pivot = Offset.Zero) {
                // Name half then height half, as one rounded pill.
                val path = Path().apply { addRoundRect(RoundRect(Rect(0f, -r, length, r), CornerRadius(r, r))) }
                clipPath(path) {
                    drawRect(style.nameSurface, Offset(0f, -r), androidx.compose.ui.geometry.Size(nameWidth, thick))
                    if (height != null) {
                        if (heightEstimated) {
                            // Outlined: same colour family, but visibly "not a published figure".
                            val stroke = 2.dp.toPx()
                            drawRect(style.nameSurface, Offset(nameWidth, -r), androidx.compose.ui.geometry.Size(length - nameWidth, thick))
                            drawPath(path, style.heightSurface, style = Stroke(stroke * 2))
                            drawRect(style.nameSurface, Offset(0f, -r), androidx.compose.ui.geometry.Size(nameWidth, thick))
                            drawLine(style.heightSurface, Offset(nameWidth, -r), Offset(nameWidth, r), stroke)
                        } else drawRect(style.heightSurface, Offset(nameWidth, -r), androidx.compose.ui.geometry.Size(length - nameWidth, thick))
                    }
                }
                val metrics = text.metrics(textSizePx)
                val baseline = -(metrics.ascent + metrics.descent) / 2
                text.draw(this, name, pad, baseline, textSizePx, style.nameText)
                if (height != null) text.draw(this, height, nameWidth + pad, baseline, textSizePx, if (heightEstimated) style.nameText else style.heightText)
            }
        }

        // Axis-aligned bounds of the tilted pill plus the dot, for taps.
        val corners = pill(x, s, r, 0f)
        val xs = (0 until 4).map { corners[it * 2] }; val ys = (0 until 4).map { corners[it * 2 + 1] }
        return Rect(min(xs.min(), x - r), ys.min(), max(xs.max(), x + r), y + 8.dp.toPx())
    }
}
