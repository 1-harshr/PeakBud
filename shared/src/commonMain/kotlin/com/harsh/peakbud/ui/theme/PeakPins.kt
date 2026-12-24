package com.harsh.peakbud.ui.theme

import com.harsh.peakbud.core.toRadians
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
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
 * flipping. A still picture can't be turned to bring the rest into view, so there [arrange] keeps every pill inside it.
 */
object PeakPins {
    private val stickLength = 56.dp
    private val pillHeight = 26.dp
    private val padding = 10.dp
    private const val TILT = 55f
    private val cosT = cos(toRadians(TILT.toDouble())).toFloat()
    private val sinT = sin(toRadians(TILT.toDouble())).toFloat()

    /**
     * A pill [length] long, its axis starting at ([startX], [startY]) and rising by [tilt] degrees (falling when
     * negative), on a stick that ends at [stickTop].
     */
    internal class Shape(val stickTop: Float, val nameWidth: Float, val length: Float, val startX: Float, val startY: Float, val tilt: Float = TILT) {
        val cos = if (tilt == TILT) cosT else cos(toRadians(tilt.toDouble())).toFloat()
        val sin = if (tilt == TILT) sinT else sin(toRadians(tilt.toDouble())).toFloat()
        /** The box around the pill, whose ends are half circles of radius [r]. */
        fun bounds(r: Float): Rect {
            val ax = startX + r * cos; val ay = startY - r * sin
            val bx = startX + (length - r) * cos; val by = startY - (length - r) * sin
            return Rect(min(ax, bx) - r, min(ay, by) - r, max(ax, bx) + r, max(ay, by) + r)
        }
    }

    /** A pin with its place in a picture; [height] is null when there was no room for it. */
    class Placed<T> internal constructor(val pin: PinCandidate<T>, val height: String?, internal val shape: Shape, /** The pill down to its dot, for taps and screen readers. */ val bounds: Rect)

    /** Pill size and stick top, shared by [place] and [draw] so collisions are tested on what is actually drawn. */
    private fun DrawScope.shape(text: CanvasText, sizePx: Float, x: Float, y: Float, name: String, height: String?, top: Float): Shape {
        val pad = padding.toPx(); val thick = pillHeight.toPx()
        val nameWidth = text.width(name, sizePx) + pad * 2
        val length = nameWidth + (height?.let { text.width(it, sizePx) + pad * 2 } ?: 0f)
        val rise = length * sinT + thick * cosT / 2
        // Fixed stick, shortened only if the pill would leave the top of the view; it always stays vertical.
        val stickTop = max(y - stickLength.toPx(), min(y - 8.dp.toPx(), top + rise))
        return Shape(stickTop, nameWidth, length, x, stickTop)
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

    /** Corners of the tilted pill, grown by [grow] on every side. */
    private fun pill(s: Shape, r: Float, grow: Float): FloatArray {
        // Along the pill (dx, dy) = (cos, -sin); across it (nx, ny) = (sin, cos).
        val a = -grow; val b = s.length + grow; val h = r + grow
        fun cx(u: Float, v: Float) = s.startX + u * s.cos + v * s.sin
        fun cy(u: Float, v: Float) = s.startY - u * s.sin + v * s.cos
        return floatArrayOf(cx(a, -h), cy(a, -h), cx(b, -h), cy(b, -h), cx(b, h), cy(b, h), cx(a, h), cy(a, h))
    }

    /** The stick and dot as an upright box. */
    private fun stick(x: Float, y: Float, s: Shape, half: Float): FloatArray {
        // A pill hanging under its summit has the dot on top.
        val top = if (s.stickTop < y) s.stickTop else y - half; val bottom = if (s.stickTop < y) y + half else s.stickTop
        return floatArrayOf(x - half, top, x + half, top, x + half, bottom, x - half, bottom)
    }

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
        val taken = Taken(density)
        val out = ArrayList<PinCandidate<T>>()
        for (c in candidates) {
            if (out.size >= maxPins) break
            if (taken.add(c.x, c.y, shape(text, textSizePx, c.x, c.y, c.name, c.height, top))) out += c
        }
        out
    }

    /** The room pins already kept take up, in pixels of [dp] to the dp. */
    private class Taken(private val dp: Float) {
        private class Kept(val pill: FloatArray, val stick: FloatArray)
        private val kept = ArrayList<Kept>()
        /** Keeps a pin too, unless it touches another. */
        fun add(x: Float, y: Float, s: Shape): Boolean {
            val pill = pill(s, pillHeight.value * dp / 2, 2 * dp); val stick = stick(x, y, s, 5.5f * dp)
            if (kept.any { overlaps(it.pill, pill) || overlaps(it.pill, stick) || overlaps(pill, it.stick) || overlaps(stick, it.stick) }) return false
            return kept.add(Kept(pill, stick))
        }
    }

    /**
     * Pins for a picture of [size], in the given priority order, every pill whole inside it. They look as usual, leaning
     * left near the right side, unless most would be cut by the top (a wide picture has little sky): then all lie flat,
     * so the picture keeps one look. A pin goes without its height if that is what it takes; if nothing fits, or
     * everything that does touches a pin already kept, it is left out.
     */
    fun <T> arrange(density: Density, text: CanvasText, candidates: List<PinCandidate<T>>, textSizePx: Float, size: Size, maxPins: Int = 12): List<Placed<T>> =
        arrange(density.density, candidates, size, maxPins) { text.width(it, textSizePx) }

    internal fun <T> arrange(dp: Float, candidates: List<PinCandidate<T>>, size: Size, maxPins: Int = 12, width: (String) -> Float): List<Placed<T>> {
        val pad = padding.value * dp; val r = pillHeight.value * dp / 2
        val inside = Rect(Offset.Zero, size).deflate(EDGE_DP * dp)
        // With a hair to spare: a pill moved exactly to an edge may round past it.
        val room = inside.inflate(.1f * dp)
        fun fits(s: Shape) = s.bounds(r).let { it.left >= room.left && it.top >= room.top && it.right <= room.right && it.bottom <= room.bottom }
        fun part(text: String?) = if (text == null) 0f else width(text) + pad * 2
        val main = candidates.take(maxPins)
        val flat = main.count { c -> tilted(c.x, c.y, part(c.name), part(c.name) + part(c.height), dp, inside).any(::fits) } * 2 < main.size
        val taken = Taken(dp); val out = ArrayList<Placed<T>>()
        for (c in candidates) {
            if (out.size >= maxPins) break
            for (height in listOf(c.height, null).distinct()) {
                val nameWidth = part(c.name); val length = nameWidth + part(height)
                val usual = if (flat) emptyList() else tilted(c.x, c.y, nameWidth, length, dp, inside).filter(::fits)
                // Where the usual look fits, a pin gives way to a more important one, as everywhere else in the app.
                val shape = if (usual.isNotEmpty()) usual.firstOrNull { taken.add(c.x, c.y, it) } ?: break
                    else level(c.x, c.y, nameWidth, length, dp, inside).firstOrNull { fits(it) && taken.add(c.x, c.y, it) } ?: continue
                val pill = shape.bounds(r)
                out += Placed(c, height, shape, Rect(min(pill.left, c.x - r), min(pill.top, c.y - 8 * dp), max(pill.right, c.x + r), max(pill.bottom, c.y + 8 * dp)))
                break
            }
        }
        return out
    }

    /** The usual pill, rising to the right of its stick, and its mirror image, falling to it from the left. */
    private fun tilted(x: Float, y: Float, nameWidth: Float, length: Float, dp: Float, inside: Rect): List<Shape> {
        val r = pillHeight.value * dp / 2
        // The usual stick, shortened as far as the top edge asks but never onto the dot.
        val stickTop = max(y - stickLength.value * dp, min(y - 8.5f * dp, inside.top + (length - r) * sinT + r))
        return listOf(Shape(stickTop, nameWidth, length, x, stickTop), Shape(stickTop, nameWidth, length, x - length * cosT, stickTop - length * sinT, -TILT))
    }

    /** Flat pills, moved sideways to stay inside: close above the summit, higher up, or hanging under a summit right at the top. */
    private fun level(x: Float, y: Float, nameWidth: Float, length: Float, dp: Float, inside: Rect): List<Shape> {
        val r = pillHeight.value * dp / 2
        val startX = (x - length / 2).coerceAtMost(inside.right - length).coerceAtLeast(inside.left)
        if (x !in startX..startX + length) return emptyList()
        val lowest = y - r - 8 * dp; val highest = inside.top + r
        val tops = if (lowest < highest) listOf(y + r + 12 * dp) else listOf(20f, 50f, 80f).map { max(lowest - (it - 8) * dp, highest) }.distinct()
        return tops.map { Shape(it, nameWidth, length, startX, it, 0f) }
    }

    private const val EDGE_DP = 4f

    /** Draws one pin with its dot at ([x], [y]); [top] is the highest y the pill may reach. Returns the tap area. */
    fun draw(scope: DrawScope, text: CanvasText, x: Float, y: Float, name: String, height: String?, style: PinStyle, textSizePx: Float, top: Float,
             heightEstimated: Boolean = false): Rect = draw(scope, text, x, y, name, height, style, textSizePx, scope.shape(text, textSizePx, x, y, name, height, top), heightEstimated)

    /** Draws a pin where [arrange] put it. */
    fun draw(scope: DrawScope, text: CanvasText, placed: Placed<*>, style: PinStyle, textSizePx: Float) {
        draw(scope, text, placed.pin.x, placed.pin.y, placed.pin.name, placed.height, style, textSizePx, placed.shape, placed.pin.heightEstimated)
    }

    private fun draw(scope: DrawScope, text: CanvasText, x: Float, y: Float, name: String, height: String?, style: PinStyle, textSizePx: Float, s: Shape,
                     heightEstimated: Boolean): Rect = with(scope) {
        val pad = padding.toPx(); val thick = pillHeight.toPx()
        val stickTop = s.stickTop; val nameWidth = s.nameWidth; val length = s.length
        drawLine(style.stick, Offset(x, y), Offset(x, stickTop), 1.5.dp.toPx(),
            pathEffect = if (style.dashedStick) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null)
        drawCircle(Color.Black.copy(alpha = .25f), 5.5.dp.toPx(), Offset(x, y))
        drawCircle(style.dot, 4.dp.toPx(), Offset(x, y))
        style.ring?.let { drawCircle(it, 6.dp.toPx(), Offset(x, y), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())) }

        val r = thick / 2
        translate(s.startX, s.startY) {
            rotate(-s.tilt, pivot = Offset.Zero) {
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
        val corners = pill(s, r, 0f)
        val xs = (0 until 4).map { corners[it * 2] }; val ys = (0 until 4).map { corners[it * 2 + 1] }
        return Rect(min(xs.min(), x - r), ys.min(), max(xs.max(), x + r), y + 8.dp.toPx())
    }
}
