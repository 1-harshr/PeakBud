package com.harsh.peakbud.feature.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.data.regions.TileCell
import kotlin.math.*

/** A slippy-map tile: zoom [z], column [x] (wraps round the world) and row [y], both 0 until 2^z. */
data class TileKey(val z: Int, val x: Int, val y: Int) {
    /** The tile one zoom level out that contains this one, for a blurry stand-in while this one loads. */
    val parent: TileKey? get() = if (z == 0) null else TileKey(z - 1, x / 2, y / 2)
}

/**
 * Spherical Web Mercator in world fractions: x and y run 0..1 from the antimeridian and the northern cut-off (85.05° N),
 * the projection every slippy-map tile server uses.
 */
object WebMercator {
    const val MAX_LATITUDE = 85.0511287798066
    fun x(longitude: Double): Double = (longitude + 180) / 360
    fun y(latitude: Double): Double {
        val phi = toRadians(latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE))
        return (1 - ln(tan(phi) + 1 / cos(phi)) / PI) / 2
    }
    fun longitude(x: Double): Double = (x - floor(x)) * 360 - 180
    fun latitude(y: Double): Double = toDegrees(atan(sinh(PI * (1 - 2 * y))))
    /** The tile holding a point at zoom [z]. */
    fun tile(point: GeoPoint, z: Int): TileKey {
        val n = 1 shl z
        return TileKey(z, floor(x(point.longitude) * n).toInt().mod(n), floor(y(point.latitude) * n).toInt().coerceIn(0, n - 1))
    }
}

/**
 * What the map shows: centre ([x], [y] in world fractions) and a continuous [zoom]. [tilePx] is how many screen pixels a
 * 256-pixel tile covers at a whole zoom (256 dp), so maps look the same on every screen density.
 */
data class MapCamera(val x: Double, val y: Double, val zoom: Double) {
    fun worldPx(tilePx: Float): Double = tilePx * 2.0.pow(zoom)

    /** Screen position of a point. Longitude takes the copy of the world nearest the centre. */
    fun toScreen(point: GeoPoint, width: Float, height: Float, tilePx: Float): Offset {
        val world = worldPx(tilePx)
        val dx = wrapHalf(WebMercator.x(point.longitude) - x)
        return Offset((width / 2 + dx * world).toFloat(), (height / 2 + (WebMercator.y(point.latitude) - y) * world).toFloat())
    }

    /** The point under a screen position; null above or below the map's latitude cut-off. */
    fun fromScreen(position: Offset, width: Float, height: Float, tilePx: Float): GeoPoint? {
        val world = worldPx(tilePx)
        val wy = y + (position.y - height / 2) / world
        if (wy !in 0.0..1.0) return null
        return GeoPoint(WebMercator.latitude(wy), WebMercator.longitude(x + (position.x - width / 2) / world))
    }

    /** Moves the map with a finger drag of [dx], [dy] pixels. */
    fun panBy(dx: Float, dy: Float, tilePx: Float): MapCamera {
        val world = worldPx(tilePx)
        return copy(x = (x - dx / world).let { it - floor(it) }, y = (y - dy / world).coerceIn(0.0, 1.0))
    }

    /** Zooms by [factor] keeping the point under [focus] still, as a pinch does. */
    fun zoomAround(factor: Float, focus: Offset, width: Float, height: Float, tilePx: Float, minZoom: Double, maxZoom: Double): MapCamera {
        val target = (zoom + log2(factor.toDouble())).coerceIn(minZoom, maxZoom)
        val before = worldPx(tilePx)
        val after = tilePx * 2.0.pow(target)
        val fx = focus.x - width / 2; val fy = focus.y - height / 2
        val nx = x + fx / before - fx / after
        val ny = (y + fy / before - fy / after).coerceIn(0.0, 1.0)
        return MapCamera(nx - floor(nx), ny, target)
    }

    /** Tile zoom for this camera: the nearest whole level, so tiles are drawn between 0.71× and 1.41× their size. */
    fun tileZoom(maxZoom: Int): Int = zoom.roundToInt().coerceIn(0, maxZoom)

    /** Tiles covering a [width] × [height] screen, nearest the centre first, with where each is drawn. */
    fun visibleTiles(width: Float, height: Float, tilePx: Float, maxZoom: Int): List<Pair<TileKey, Rect>> {
        val z = tileZoom(maxZoom)
        val n = 1 shl z
        val size = worldPx(tilePx) / n
        val left = width / 2 - x * n * size
        val top = height / 2 - y * n * size
        val firstColumn = floor(-left / size).toInt(); val lastColumn = ceil((width - left) / size).toInt() - 1
        val firstRow = floor(-top / size).toInt().coerceAtLeast(0); val lastRow = (ceil((height - top) / size).toInt() - 1).coerceAtMost(n - 1)
        val out = ArrayList<Pair<TileKey, Rect>>()
        for (row in firstRow..lastRow) for (column in firstColumn..lastColumn) {
            val l = (left + column * size).toFloat(); val t = (top + row * size).toFloat()
            out += TileKey(z, column.mod(n), row) to Rect(l, t, (left + (column + 1) * size).toFloat(), (top + (row + 1) * size).toFloat())
        }
        return out.sortedBy { (_, rect) -> (rect.center - Offset(width / 2, height / 2)).getDistanceSquared() }
    }

    /** Screen rectangle of one 1° terrain cell, clipped to the map's latitude cut-off. */
    fun cellRect(cell: TileCell, width: Float, height: Float, tilePx: Float): Rect {
        val northWest = toScreen(GeoPoint(min(cell.lat + 1.0, WebMercator.MAX_LATITUDE), cell.lon.toDouble()), width, height, tilePx)
        val south = toScreen(GeoPoint(max(cell.lat.toDouble(), -WebMercator.MAX_LATITUDE), cell.lon.toDouble()), width, height, tilePx).y
        // One degree east, measured from the west edge so a cell at 179° E does not jump to the far side of the world.
        return Rect(northWest.x, northWest.y, northWest.x + (worldPx(tilePx) / 360).toFloat(), south)
    }

    /** The terrain cell under a screen position, or null off the map. */
    fun cellAt(position: Offset, width: Float, height: Float, tilePx: Float): TileCell? = fromScreen(position, width, height, tilePx)?.let(TileCell::at)

    /** Screen pixels per metre on the ground at [latitude]. */
    fun pxPerMetre(latitude: Double, tilePx: Float): Double = worldPx(tilePx) / (2 * PI * Geography.EARTH_RADIUS_M * cos(toRadians(latitude)))

    companion object {
        /** Wraps a world-fraction difference into -0.5..0.5. */
        fun wrapHalf(value: Double): Double = value - round(value)

        /** The smallest zoom at which one world fills the screen, so nothing is drawn twice. */
        fun minZoom(width: Float, height: Float, tilePx: Float): Double = log2(max(width, height) / tilePx.toDouble()).coerceAtLeast(0.0)

        /**
         * A camera showing all of [bounds] on a [width] × [height] screen, within [minZoom]..[maxZoom], leaving
         * [padding] pixels at each side.
         */
        fun fit(bounds: GeoBounds, width: Float, height: Float, tilePx: Float, padding: Float, minZoom: Double, maxZoom: Double): MapCamera {
            val west = WebMercator.x(bounds.west); val east = WebMercator.x(bounds.east)
            val north = WebMercator.y(bounds.north); val south = WebMercator.y(bounds.south)
            val spanX = max(east - west, 1e-9); val spanY = max(south - north, 1e-9)
            val zoom = min(log2(max(width - 2 * padding, 1f) / (spanX * tilePx)), log2(max(height - 2 * padding, 1f) / (spanY * tilePx)))
            return MapCamera((west + east) / 2, (north + south) / 2, zoom.coerceIn(minZoom, maxZoom))
        }
    }
}
