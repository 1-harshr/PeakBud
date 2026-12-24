package com.harsh.peakbud.feature.photo

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.PeakView
import com.harsh.peakbud.core.model.MountainScene
import com.harsh.peakbud.core.photo.PhotoAim
import com.harsh.peakbud.core.projection.CameraProjector
import com.harsh.peakbud.core.projection.toLabel
import com.harsh.peakbud.feature.panorama.PanoramaState
import com.harsh.peakbud.feature.panorama.pinCandidate
import com.harsh.peakbud.feature.panorama.pinName
import com.harsh.peakbud.feature.panorama.pinStyleFor
import com.harsh.peakbud.ui.text.TrailStrings
import com.harsh.peakbud.ui.theme.CanvasText
import com.harsh.peakbud.ui.theme.PeakPins
import com.harsh.peakbud.ui.theme.PinCandidate
import com.harsh.peakbud.ui.theme.PinStyle
import com.harsh.peakbud.ui.theme.TrailCameraColors
import kotlin.math.hypot

/**
 * Pins keep their size against the picture, not the screen: this many dp fit along the photo's diagonal. So the photo
 * that is saved looks exactly like the one being lined up, at any size.
 */
private const val DIAGONAL_DP = 780f
private const val TEXT_DP = 12.5f

/** The peaks that fall inside the photo, nearest priority first, with where their summits are on it. */
internal fun photoPins(scene: MountainScene, aim: PhotoAim, hidden: Set<String>, size: Size, state: PanoramaState, strings: TrailStrings): List<PinCandidate<PeakView>> {
    val lens = aim.lens(size.width.toDouble(), size.height.toDouble())
    return scene.peaks.toLabel(state.preferences.showUncertain, null, state.preferences.simpleMode).mapNotNull { peak ->
        if (peak.peak.id in hidden) return@mapNotNull null
        val at = CameraProjector.project(peak.bearingDeg, peak.elevationDeg ?: return@mapNotNull null, aim.pose, lens) ?: return@mapNotNull null
        if (at.x !in 0f..size.width || at.y !in 0f..size.height) null else pinCandidate(peak, at.x, at.y, pinName(peak, strings), state, strings)
    }
}

/** Draws the names over a photo filling this scope; with [guide], also the terrain's skyline, to line up with the photo's. Returns where each name is. */
internal fun DrawScope.drawPhotoLabels(scene: MountainScene, aim: PhotoAim, hidden: Set<String>, state: PanoramaState, strings: TrailStrings, text: CanvasText, guide: Boolean): List<Pair<Rect, PeakView>> {
    val area = size
    val names = ArrayList<Pair<Rect, PeakView>>()
    if (area.minDimension < 1f) return names
    val density = Density(hypot(area.width, area.height) / DIAGONAL_DP)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, drawContext.canvas, area) {
        if (guide) drawSkyline(scene, aim)
        val style = PinStyle(stick = Color.White, dot = Color.White, nameSurface = Color.White, nameText = Color(0xFF1B2B25),
            heightSurface = TrailCameraColors.pinHeight, heightText = Color.White)
        val textPx = TEXT_DP * density.density
        val top = 6 * density.density
        for (pin in PeakPins.place(this, text, photoPins(scene, aim, hidden, area, state, strings), textPx, top))
            names += PeakPins.draw(this, text, pin.x, pin.y, pin.name, pin.height, pinStyleFor(pin.item, style, false), textPx, top, pin.heightEstimated) to pin.item
    }
    return names
}

private fun DrawScope.drawSkyline(scene: MountainScene, aim: PhotoAim) {
    val lens = aim.lens(size.width.toDouble(), size.height.toDouble())
    val path = Path()
    var open = false
    // In order across the view, so the line never jumps from the right edge back to the left.
    for (sample in scene.horizon.sortedBy { Geography.wrap180(it.bearingDeg - aim.pose.heading) }) {
        val at = sample.elevationDeg?.takeIf { sample.complete }?.let { CameraProjector.project(sample.bearingDeg, it, aim.pose, lens) }
        if (at == null || at.x !in -size.width..size.width * 2) { open = false; continue }
        if (open) path.lineTo(at.x, at.y) else path.moveTo(at.x, at.y)
        open = true
    }
    val width = density * 1.6f
    drawPath(path, Color.Black.copy(alpha = .35f), style = Stroke(width * 2.2f, join = StrokeJoin.Round))
    drawPath(path, TrailCameraColors.alignedRing, style = Stroke(width, join = StrokeJoin.Round))
}

/** The names alone on a clear picture of the photo's size, to lay over it. */
internal fun photoLabelLayer(width: Int, height: Int, scene: MountainScene, aim: PhotoAim, hidden: Set<String>, state: PanoramaState, strings: TrailStrings, text: CanvasText): ImageBitmap =
    ImageBitmap(width, height).also { out ->
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(out), Size(width.toFloat(), height.toFloat())) {
            drawPhotoLabels(scene, aim, hidden, state, strings, text, guide = false)
        }
    }
