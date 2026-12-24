package com.harsh.peakbud.ui.simple.theme

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.harsh.peakbud.ui.theme.CanvasText
import com.harsh.peakbud.ui.theme.PinCandidate

/**
 * Simple UI peak labels: a small dot on the summit, a thin vertical stick and an upright white card above it with the
 * name and, in a quieter colour, the height. When two cards would overlap the later (less important) one is lifted one
 * row; if that does not help it is left out. Layout ([layout]) is pure so it can be tested without drawing.
 */
object SimplePins {
    /** A label to place: summit at ([x], [y]) and a card of [width] × [height]. */
    data class Box<T>(val item: T, val x: Float, val y: Float, val width: Float, val height: Float)
    /** A placed label: the card rectangle; the stick runs from the summit up to [card]'s bottom edge. */
    data class Placement<T>(val item: T, val x: Float, val y: Float, val card: Rect)

    /**
     * Places [boxes] in priority order. Cards stay within [start, end] horizontally and below [top]; a card sits [stick]
     * above its summit, or [rowStep] higher per lift (up to [levels] rows). The stick is never shorter than [minStick].
     */
    fun <T> layout(boxes: List<Box<T>>, top: Float, width: Float, stick: Float, rowStep: Float, gap: Float,
                   minStick: Float = gap * 2, levels: Int = 3, maxPins: Int = 12, start: Float = 0f, end: Float = width): List<Placement<T>> {
        val kept = ArrayList<Placement<T>>()
        for (b in boxes) {
            if (kept.size >= maxPins) break
            if (b.x < start || b.x > end) continue  // summit under the navigation rail or a camera cutout
            val left = if (b.width >= end - start) start else (b.x - b.width / 2).coerceIn(start, end - b.width)
            for (level in 0 until levels) {
                var bottom = b.y - stick - level * rowStep
                if (bottom - b.height < top) bottom = top + b.height
                if (bottom > b.y - minStick) break  // no room above this summit
                val card = Rect(left, bottom - b.height, left + b.width, bottom)
                val grown = Rect(card.left - gap, card.top - gap, card.right + gap, card.bottom + gap)
                val clash = kept.any { k ->
                    k.card.overlaps(grown) ||
                        // this stick through a kept card, or a kept stick through this card
                        (b.x in k.card.left..k.card.right && k.card.bottom > card.bottom && k.card.top < b.y) ||
                        (k.x in grown.left..grown.right && card.bottom > k.card.bottom && card.top < k.y)
                }
                if (!clash) { kept += Placement(b.item, b.x, b.y, card); break }
                if (bottom == top + b.height) break  // already against the top: lifting cannot help
            }
        }
        return kept
    }

    /** Size of the secondary detail relative to the name. */
    private const val DETAIL = .85f
    /** The eye-line label is smaller than the axis text: it is context, not content. */
    private const val EYE_LABEL = .9f

    /**
     * The dashed "your height" line from [start] to [end] (eye level, 0°), with [label] just above its left end in small
     * light text with a thin dark halo (no pill), so it reads quietly on sky and rock. Peaks above the line are higher
     * than you, below it lower. [inset] keeps the label clear of a side cutout or navigation bar.
     */
    fun drawEyeLine(scope: DrawScope, text: CanvasText, start: Offset, end: Offset, label: String?, colors: EyeLineColors, sizePx: Float,
                    inset: Float = 0f) = with(scope) {
        val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx()))
        val drop = Offset(0f, 1.dp.toPx())
        drawLine(colors.shadow, start + drop, end + drop, 1.5.dp.toPx(), pathEffect = dash)
        drawLine(colors.line, start, end, 1.5.dp.toPx(), pathEffect = dash)
        if (label == null) return@with
        val px = sizePx * EYE_LABEL
        val x = inset + 12.dp.toPx()
        val t = (end.y - start.y) / (end.x - start.x).let { if (it == 0f) 1f else it }
        val baseline = start.y + (x - start.x) * t - text.metrics(px).descent - 4.dp.toPx()
        drawQuietText(this, text, label, x, baseline, px, colors)
    }

    /** Small light text with a thin dark halo (eight 0.75 dp offsets) and a soft shadow: reads on sky and rock, no pill. */
    fun drawQuietText(scope: DrawScope, text: CanvasText, label: String, x: Float, baseline: Float, px: Float, colors: EyeLineColors) = with(scope) {
        val r = .75.dp.toPx()
        for (dx in -1..1) for (dy in -1..1) if (dx != 0 || dy != 0) text.draw(this, label, x + dx * r, baseline + dy * r, px, colors.labelHalo)
        text.draw(this, label, x, baseline, px, colors.labelText,
            androidx.compose.ui.graphics.Shadow(colors.labelHalo.copy(alpha = .5f), Offset(0f, 1.dp.toPx()), 4.dp.toPx()))
    }

    /** The eight compass letters' bearings, N first. */
    val COMPASS_BEARINGS = List(8) { it * 45.0 }

    private val padH = 10.dp
    private val padV = 6.dp
    private val space = 6.dp
    private val corner = 8.dp

    /**
     * Lays out and draws [candidates] (priority order). [stickColor] lets the skyline use a darker stick than the camera.
     * Returns the tap area of each drawn label.
     */
    fun <T> draw(scope: DrawScope, text: CanvasText, candidates: List<PinCandidate<T>>, sizePx: Float, top: Float, colors: SimplePinColors,
                 stickColor: Color = colors.stick, scale: (T) -> Float = { 1f }, start: Float = 0f, /** Kept clear at the right edge. */ endInset: Float = 0f, focused: (T) -> Boolean = { false },
                 /** Peaks seen only in clear air: the name is drawn in the quieter detail colour. */
                 faded: (T) -> Boolean = { false }): List<Pair<Rect, T>> = with(scope) {
        fun detail(c: PinCandidate<T>) = c.height?.let { if (c.heightEstimated) "~$it" else it }
        fun cardHeight(px: Float) = text.metrics(px).let { (it.descent - it.ascent) } + padV.toPx() * 2
        val boxes = candidates.map { c ->
            val px = sizePx * scale(c.item)
            val d = detail(c)
            val w = padH.toPx() * 2 + text.width(c.name, px) + (d?.let { space.toPx() + text.width(it, px * DETAIL) } ?: 0f)
            Box(c, c.x, c.y, minOf(w, size.width - start - endInset), cardHeight(px))
        }
        val placed = layout(boxes, top, size.width, stick = 28.dp.toPx(), rowStep = cardHeight(sizePx) + 6.dp.toPx(), gap = 3.dp.toPx(), start = start, end = size.width - endInset)
        placed.map { p ->
            val c = p.item
            val sizePx = sizePx * scale(c.item)
            val metrics = text.metrics(sizePx)
            val isFocused = focused(c.item)
            drawLine(stickColor, Offset(p.x, p.y), Offset(p.x, p.card.bottom), 1.5.dp.toPx())
            drawCircle(colors.rim, 5.dp.toPx(), Offset(p.x, p.y))
            drawCircle(colors.dot, 3.5.dp.toPx(), Offset(p.x, p.y))
            val r = CornerRadius(corner.toPx())
            drawRoundRect(colors.shadow, Offset(p.card.left, p.card.top + 1.dp.toPx()), Size(p.card.width, p.card.height), r)
            drawRoundRect(colors.card, p.card.topLeft, p.card.size, r)
            if (isFocused) drawRoundRect(colors.focus, p.card.topLeft, p.card.size, r, style = Stroke(2.dp.toPx()))
            val baseline = p.card.top + padV.toPx() - metrics.ascent
            val maxName = p.card.width - padH.toPx() * 2
            val d = detail(c)
            val dPx = sizePx * DETAIL
            val name = text.ellipsize(c.name, sizePx, if (d != null) maxName - space.toPx() - text.width(d, dPx) else maxName)
            text.draw(this, name, p.card.left + padH.toPx(), baseline, sizePx, if (faded(c.item)) colors.detail else colors.name)
            // Secondary detail (the height difference): smaller, quieter, on the same baseline.
            if (d != null) text.draw(this, d, p.card.right - padH.toPx() - text.width(d, dPx), baseline, dPx, colors.detail)
            Rect(p.card.left, p.card.top, p.card.right, p.y + 8.dp.toPx()) to c.item
        }
    }
}
