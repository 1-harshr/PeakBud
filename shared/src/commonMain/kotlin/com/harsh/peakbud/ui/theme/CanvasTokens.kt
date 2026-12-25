package com.harsh.peakbud.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

object TrailCanvas {
    val compassBand = 40.dp
    val footerClearance = 32.dp
    val anchorGap = 20.dp
    val labelMargin = 8.dp
    val labelPadding = 12.dp
    val labelCorner = 8.dp
    val marker = 4.dp
    val markerHalo = 6.dp
    val secondaryMarker = 3.dp
    val shadowRadius = 2.dp
}

/** Font metrics for one size, in pixels: [ascent] is negative (above the baseline), as android.graphics.Paint gives it. */
data class TextMetrics(val ascent: Float, val descent: Float)

/**
 * Single-line canvas text in the label face (medium weight), measured and drawn with Compose's TextMeasurer so the same
 * code runs on Android and iOS. Positions are baselines, as with Canvas.drawText.
 */
class CanvasText(private val measurer: TextMeasurer, private val density: Density) {
    private fun style(sizePx: Float, color: Color = Color.Unspecified, shadow: Shadow? = null): TextStyle =
        TextStyle(color = color, shadow = shadow, fontSize = with(density) { sizePx.toSp() }, fontWeight = FontWeight.Medium, lineHeight = TextUnit.Unspecified)

    fun layout(text: String, sizePx: Float, color: Color = Color.Unspecified, maxWidth: Float? = null, shadow: Shadow? = null): TextLayoutResult =
        measurer.measure(text, style(sizePx, color, shadow), overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
            constraints = if (maxWidth == null) Constraints() else Constraints(maxWidth = maxWidth.toInt().coerceAtLeast(0)))

    /** Advance width, like Paint.measureText. */
    fun width(text: String, sizePx: Float): Float = layout(text, sizePx).size.width.toFloat()

    fun metrics(sizePx: Float): TextMetrics = layout("Hg", sizePx).let { TextMetrics(-it.firstBaseline, it.size.height - it.firstBaseline) }

    /** [text] cut with an ellipsis to fit [maxWidth], like TextUtils.ellipsize. */
    fun ellipsize(text: String, sizePx: Float, maxWidth: Float): String {
        val full = layout(text, sizePx)
        // Half a pixel of slack: a card sized to its text can come back a rounding error narrower once it is placed.
        if (full.size.width <= maxWidth + .5f) return text
        val cut = layout(text, sizePx, maxWidth = maxWidth)
        val end = cut.getLineEnd(0, visibleEnd = true)
        return if (end <= 0) "" else text.substring(0, end).trimEnd() + "…"
    }

    /** Draws [text] with its left edge at [x] and its baseline at [baseline]. */
    fun draw(scope: DrawScope, text: String, x: Float, baseline: Float, sizePx: Float, color: Color, shadow: Shadow? = null) {
        val result = layout(text, sizePx, color, shadow = shadow)
        scope.drawText(result, topLeft = Offset(x, baseline - result.firstBaseline))
    }
}

@Composable
fun rememberCanvasText(): CanvasText {
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val density = LocalDensity.current
    return remember(measurer, density) { CanvasText(measurer, density) }
}

data class PeakLabelTypography(val titlePx: Float, val detailPx: Float, val axisPx: Float,
    val titleBaseline: Float, val detailBaseline: Float, val cardHeight: Float, val text: CanvasText)

/** Use the same scalable roles as Compose, then measure baselines before laying out labels. */
@Composable
fun peakLabelTypography(): PeakLabelTypography {
    val type = MaterialTheme.typography
    val density = LocalDensity.current
    val text = rememberCanvasText()
    return with(density) {
        val title = type.titleSmall.fontSize.toPx()
        val detail = type.bodySmall.fontSize.toPx()
        val titleLine = type.titleSmall.lineHeight.toPx()
        val detailLine = type.bodySmall.lineHeight.toPx()
        val padding = TrailSpace.xs.toPx()
        val gap = TrailSpace.xs.toPx()
        val titleMetrics = text.metrics(title)
        val detailMetrics = text.metrics(detail)
        PeakLabelTypography(title, detail, type.labelMedium.fontSize.toPx(),
            padding + (titleLine - (titleMetrics.descent - titleMetrics.ascent)) / 2 - titleMetrics.ascent,
            padding + titleLine + gap + (detailLine - (detailMetrics.descent - detailMetrics.ascent)) / 2 - detailMetrics.ascent,
            padding * 2 + titleLine + gap + detailLine, text)
    }
}
