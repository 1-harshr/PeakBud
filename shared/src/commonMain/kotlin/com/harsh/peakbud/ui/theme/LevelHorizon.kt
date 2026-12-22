package com.harsh.peakbud.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.harsh.peakbud.core.projection.ScreenLine

/**
 * A quiet, outlined dashed reference, visible over sky, dark terrain and live camera imagery. Its caption is small text
 * near the left edge with a soft halo, never a box in the middle of the view.
 */
internal fun DrawScope.drawLevelHorizon(line: ScreenLine, color: Color, backing: Color, label: String, textSize: Float, canvasText: CanvasText,
                                        startInset: Float = 0f) {
    val start = Offset(line.start.x, line.start.y); val end = Offset(line.end.x, line.end.y)
    val dash = PathEffect.dashPathEffect(floatArrayOf(TrailSpace.md.toPx(), TrailSpace.sm.toPx()))
    drawLine(backing.copy(alpha = backing.alpha * .7f), start, end, TrailStroke.heavy.toPx(), pathEffect = dash)
    drawLine(color.copy(alpha = .8f), start, end, TrailStroke.thin.toPx(), pathEffect = dash)
    val x = startInset + TrailSpace.md.toPx()
    val available = size.width - x - TrailSpace.lg.toPx()
    if (available <= 0) return
    val text = canvasText.ellipsize(label, textSize, available)
    val metrics = canvasText.metrics(textSize)
    val slope = (end.y - start.y) / (end.x - start.x).let { if (it == 0f) 1f else it }
    val baseline = start.y + (x - start.x) * slope - metrics.descent - TrailSpace.xs.toPx()
    // Do not move the horizon to keep its caption on-screen: a clipped caption is simply omitted.
    if (baseline + metrics.ascent < TrailSpace.xs.toPx() || baseline > size.height) return
    canvasText.draw(this, text, x, baseline, textSize, color,
        shadow = androidx.compose.ui.graphics.Shadow(backing, Offset.Zero, TrailSpace.xs.toPx()))
}
