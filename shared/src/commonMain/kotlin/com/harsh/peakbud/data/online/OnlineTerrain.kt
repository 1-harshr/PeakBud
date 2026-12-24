package com.harsh.peakbud.data.online

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.model.Terrain
import com.harsh.peakbud.core.model.TerrainSample
import com.harsh.peakbud.core.model.VerticalDatum
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.data.regions.FarDetail
import com.harsh.peakbud.data.terrain.Terrarium
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.tan

/**
 * A Terrarium tile (Web Mercator [zoom], column [x], row [y]) packed into one Long, so tile maps need no key objects.
 * Zoom takes 5 bits and each index 25 (enough for zoom 15's 32,768 tiles a side).
 */
object TileKey {
    fun of(zoom: Int, x: Int, y: Int): Long = (zoom.toLong() shl 50) or (x.toLong() shl 25) or y.toLong()
    fun zoom(key: Long): Int = (key ushr 50).toInt()
    fun x(key: Long): Int = ((key ushr 25) and 0x1FFFFFF).toInt()
    fun y(key: Long): Int = (key and 0x1FFFFFF).toInt()
    fun url(key: Long): String = Terrarium.url(zoom(key), x(key), y(key))
    fun text(key: Long): String = "${zoom(key)}/${x(key)}/${y(key)}"
}

/**
 * Which detail the online view reads at each distance from the observer: the same rule for planning the tiles to fetch
 * ([OnlinePlan]) and for reading them ([OnlineTerrain]), so the plan holds exactly what the view asks for.
 *
 * Within [nearM] the view reads Terrarium zoom [NEAR_ZOOM] (about 38 m pixels at the equator, 33 m at 30°: the SRTM
 * 1″ detail a downloaded hiking area has). Farther out it reads the coarsest zoom whose pixels still stay under one
 * skyline pixel at that distance ([FarDetail], with [pixelRad]), never finer than [FAR_ZOOM_MAX]. Where a tile at the
 * wanted zoom isn't there, coarser ones stand in, down to the [baseZoom] layer that covers the whole view.
 *
 * Distance here is the flat-Earth approximation (equirectangular about the observer): it only picks a detail level,
 * and both planner and reader use the same one.
 */
class OnlineDetail(val observer: GeoPoint, val nearM: Double = NEAR_M, val pixelRad: Double = PIXEL_RAD, val baseZoom: Int = BASE_ZOOM_MAX) {
    private val latitude0 = observer.latitude
    private val longitude0 = observer.longitude
    private val metresPerDegreeLat = Geography.EARTH_RADIUS_M * PI / 180
    private val metresPerDegreeLon = metresPerDegreeLat * cos(toRadians(observer.latitude))

    fun distanceM(latitude: Double, longitude: Double): Double {
        val dy = (latitude - latitude0) * metresPerDegreeLat
        var dLon = longitude - longitude0
        if (dLon > 180) dLon -= 360 else if (dLon < -180) dLon += 360
        val dx = dLon * metresPerDegreeLon
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    /** The zoom read at [distanceM] from the observer. */
    fun zoomAt(distanceM: Double): Int {
        if (distanceM <= nearM) return NEAR_ZOOM
        return FarDetail.zoom(FarDetail.postingArcSec(distanceM, pixelRad)).coerceIn(baseZoom, FAR_ZOOM_MAX)
    }

    companion object {
        /** Full detail around the observer: the 30 km a downloaded hiking area holds at 1″. */
        const val NEAR_M = 30_000.0
        const val NEAR_ZOOM = 12
        /** Distant tiles are never fetched finer than this (about 76 m pixels at the equator; a far pack's 3″). */
        const val FAR_ZOOM_MAX = 11
        /** Finest zoom the base layer may use; [OnlinePlan.baseZoom] picks a coarser one for wide views. */
        const val BASE_ZOOM_MAX = 9
        /**
         * Angle under which distant detail stops mattering: two default skyline pixels (FarDetail's reference is one).
         * A ridge drawn to within two pixels is indistinguishable at a glance, and it needs about a quarter of the
         * tiles, which is what keeps an online view quick on a phone connection.
         */
        val PIXEL_RAD: Double = FarDetail.PIXEL_RAD * 2
    }
}

/**
 * Terrain read straight from decoded Terrarium tiles in Web Mercator, without resampling them into 1° grids first.
 * [tiles] maps [TileKey]s to heights (metres, rows from the north, [Terrarium.TILE_PX] square); it is a snapshot and
 * never changes under a calculation. Each sample reads the zoom [detail] asks for at its distance and falls back to
 * coarser tiles that are present, down to [OnlineDetail.baseZoom], so a missing or still-loading tile only makes that
 * ground coarser instead of cutting a sight line short.
 *
 * Not thread-safe (it keeps a cursor on the last tiles read): give each calculation its own instance.
 */
class OnlineTerrain(val detail: OnlineDetail, private val tiles: Map<Long, ShortArray>,
                    /** When set, only ground within this distance is answered (for planning from near terrain alone). */
                    private val limitM: Double? = null) : Terrain {
    override val datum = VerticalDatum.EGM96
    override val resolutionM = 30.0
    override val heightErrorM = 15.0
    val tileCount: Int get() = tiles.size

    private var lastKey = Long.MIN_VALUE
    private var lastTile: ShortArray? = null
    private var otherKey = Long.MIN_VALUE
    private var otherTile: ShortArray? = null

    override fun sample(point: GeoPoint): TerrainSample {
        val distance = detail.distanceM(point.latitude, point.longitude)
        if (limitM != null && distance > limitM) return TerrainSample.OutsideCoverage
        val mx = (point.longitude + 180) / 360
        val my = (1 - asinh(tan(toRadians(point.latitude.coerceIn(-85.0, 85.0)))) / PI) / 2
        var zoom = detail.zoomAt(distance)
        while (zoom >= detail.baseZoom) {
            val height = heightAt(mx, my, zoom)
            if (!height.isNaN()) return TerrainSample.Valid(height)
            zoom--
        }
        return TerrainSample.TileMissing
    }

    /** Bilinear height between pixel centres at [zoom], or NaN when any of the four pixels' tiles is absent. */
    private fun heightAt(mx: Double, my: Double, zoom: Int): Double {
        val size = Terrarium.TILE_PX shl zoom
        val px = mx * size - 0.5
        val py = my * size - 0.5
        val left = floor(px).toInt(); val top = floor(py).toInt()
        val fx = px - left; val fy = py - top
        val a = pixel(left, top, zoom, size); if (a == MISSING) return Double.NaN
        val b = pixel(left + 1, top, zoom, size); if (b == MISSING) return Double.NaN
        val c = pixel(left, top + 1, zoom, size); if (c == MISSING) return Double.NaN
        val d = pixel(left + 1, top + 1, zoom, size); if (d == MISSING) return Double.NaN
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy
    }

    private fun pixel(globalX: Int, globalY: Int, zoom: Int, size: Int): Int {
        val x = globalX.mod(size)
        val y = globalY.coerceIn(0, size - 1)
        val tileX = x / Terrarium.TILE_PX; val tileY = y / Terrarium.TILE_PX
        val key = TileKey.of(zoom, tileX, tileY)
        val tile = when (key) {
            lastKey -> lastTile
            otherKey -> otherTile
            else -> tiles[key].also {
                // Two cursors: a bilinear read at a tile edge alternates between two tiles.
                otherKey = lastKey; otherTile = lastTile
                lastKey = key; lastTile = it
            }
        } ?: return MISSING
        return tile[(y - tileY * Terrarium.TILE_PX) * Terrarium.TILE_PX + (x - tileX * Terrarium.TILE_PX)].toInt()
    }

    companion object {
        private const val MISSING = Int.MIN_VALUE

        /**
         * Heights of one Terrarium tile from its PNG, as whole metres. Terrarium includes sea-floor depths; below sea
         * level is stored as 0, since the sea surface is what a sight line meets (as [Terrarium.resample] does).
         */
        fun decode(png: ByteArray): ShortArray {
            val heights = Terrarium.decode(png)
            return ShortArray(heights.size) { i -> heights[i].coerceIn(0f, Short.MAX_VALUE.toFloat()).let { kotlin.math.round(it) }.toInt().toShort() }
        }

        /** Sea level everywhere: stands in for tiles the service has none of (open ocean). */
        val SEA: ShortArray = ShortArray(Terrarium.TILE_PX * Terrarium.TILE_PX)
    }
}
