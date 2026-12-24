package com.harsh.peakbud.data.online

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.data.regions.ViewReachResult
import com.harsh.peakbud.data.terrain.Terrarium
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * The Terrarium tiles an online view from one spot reads, in the order to fetch them:
 * - [near]: full detail out to [OnlineDetail.nearM], the ground the view stands on and the closest ridges;
 * - [base]: one coarse layer over the whole view (a few dozen tiles), so every sight line has ground to read while the
 *   detailed tiles load, and ground no one can see is never fetched in detail;
 * - [far]: detail for the distant ground that may be seen ([ViewReach]), each at the zoom its distance can resolve,
 *   nearest first and at most [MAX_FAR_TILES].
 * [radiusM] is how far the view reaches. Keys are [TileKey]s; nothing is listed twice.
 */
data class OnlinePlan(val detail: OnlineDetail, val radiusM: Double, val near: List<Long>, val base: List<Long>, val far: List<Long>) {
    val all: List<Long> get() = near + base + far

    companion object {
        /** About 9 MB at Terrarium's mean 94 kB a tile: a cap on work, reached only from very high, very open spots. */
        const val MAX_FAR_TILES = 400
        /** The base layer is at most this many tiles; its zoom is the finest that fits. */
        const val MAX_BASE_TILES = 36
        /** Coarsest base layer (zoom 5 tiles are about 1,250 km wide at the equator). */
        private const val BASE_ZOOM_MIN = 5
        /** Sight lines are sampled at this many bearings when listing tiles, finer than the engine's 0.5°. */
        private const val AZIMUTHS = 1440

        /**
         * Plans the view from [observer]. [reach] says how far the view may reach ([ViewReach]), and [visible] where
         * ground may be seen from there (its [ViewReach.visibleTiles] samples): only that ground is fetched in detail;
         * hidden ground (behind a nearer ridge, or lost in haze) is read from the base layer. Without them (no relief
         * table) only the near ground and a base layer out to [fallbackRadiusM] are planned.
         */
        fun plan(observer: GeoPoint, reach: ViewReachResult?, visible: VisibleGround? = null, nearM: Double = OnlineDetail.NEAR_M,
                 pixelRad: Double = OnlineDetail.PIXEL_RAD, fallbackRadiusM: Double = 120_000.0,
                 maxFarTiles: Int = MAX_FAR_TILES): OnlinePlan {
            val radius = max(nearM, reach?.reachM ?: fallbackRadiusM)
            val baseZoom = baseZoom(observer, radius)
            val detail = OnlineDetail(observer, nearM, pixelRad, baseZoom)
            val seen = LinkedHashSet<Long>()
            val near = nearTiles(observer, nearM)
            seen += near
            // Base: the bounding box of the view at the base zoom.
            val base = boxTiles(observer, radius + 2_000.0, baseZoom).filter { seen.add(it) }
            // Far: the tile each piece of visible ground is read from, at the zoom its distance asks for.
            val farDistance = HashMap<Long, Double>()
            visible?.forEach { latitude, longitude, distance ->
                if (distance <= nearM) return@forEach
                val zoom = detail.zoomAt(detail.distanceM(latitude, longitude))
                if (zoom <= baseZoom) return@forEach  // the base layer already reads this ground at that detail
                val key = keyAt(GeoPoint(latitude, longitude), zoom)
                if (key in seen) return@forEach
                val previous = farDistance[key]
                if (previous == null || distance < previous) farDistance[key] = distance
            }
            val far = farDistance.entries.sortedBy { it.value }.map { it.key }.take(maxFarTiles)
            return OnlinePlan(detail, radius, near, base, far)
        }

        /** [near]: every bearing, every quarter tile out to the near radius plus the summit search margin. Known before the rest of the plan. */
        fun nearTiles(observer: GeoPoint, nearM: Double = OnlineDetail.NEAR_M): List<Long> {
            val near = LinkedHashSet<Long>()
            walk(observer, nearM + 1_000.0, tileWidthM(observer.latitude, OnlineDetail.NEAR_ZOOM) / 4, 0.0) { point, _ ->
                near += keyAt(point, OnlineDetail.NEAR_ZOOM)
            }
            return near.toList()
        }

        /** The finest zoom, at most [OnlineDetail.BASE_ZOOM_MAX], whose tiles over the view's box number at most [MAX_BASE_TILES]. */
        internal fun baseZoom(observer: GeoPoint, radiusM: Double): Int {
            for (zoom in OnlineDetail.BASE_ZOOM_MAX downTo BASE_ZOOM_MIN) {
                if (boxTiles(observer, radiusM + 2_000.0, zoom).size <= MAX_BASE_TILES) return zoom
            }
            return BASE_ZOOM_MIN
        }

        /** Every tile at [zoom] touching the box [radiusM] around [observer]. */
        internal fun boxTiles(observer: GeoPoint, radiusM: Double, zoom: Int): List<Long> {
            val box = Geography.viewingBounds(observer, radiusM)
            val count = 1 shl zoom
            fun column(longitude: Double) = (floor((longitude + 180) / 360 * count).toInt()).coerceIn(0, count - 1)
            fun row(latitude: Double) = (floor(mercatorY(latitude) * count).toInt()).coerceIn(0, count - 1)
            val north = row(box.north); val south = row(box.south)
            val west = column(box.west); val east = column(box.east)
            val columns = if (west <= east) (west..east).toList() else (west until count).toList() + (0..east).toList()
            return (north..south).flatMap { y -> columns.map { x -> TileKey.of(zoom, x, y) } }
        }

        fun keyAt(point: GeoPoint, zoom: Int): Long {
            val count = 1 shl zoom
            val x = floor((point.longitude + 180) / 360 * count).toInt().coerceIn(0, count - 1)
            val y = floor(mercatorY(point.latitude) * count).toInt().coerceIn(0, count - 1)
            return TileKey.of(zoom, x, y)
        }

        /** Ground width of one tile at [zoom] at [latitude]. */
        fun tileWidthM(latitude: Double, zoom: Int): Double =
            Terrarium.EQUATOR_M * cos(toRadians(latitude)) / (1 shl zoom)

        private fun mercatorY(latitude: Double): Double =
            (1 - asinh(tan(toRadians(latitude.coerceIn(-85.0, 85.0)))) / PI) / 2

        /** Visits points on [AZIMUTHS] bearings from [from] out to [toM], every [stepM]; with the distance along the bearing. */
        private inline fun walk(observer: GeoPoint, toM: Double, stepM: Double, fromM: Double, visit: (GeoPoint, Double) -> Unit) {
            visit(observer, 0.0)
            for (i in 0 until AZIMUTHS) {
                val bearing = i * 360.0 / AZIMUTHS
                var d = max(fromM, min(stepM, toM))
                while (d <= toM) {
                    visit(Geography.destination(observer, bearing, d), d)
                    d += stepM
                }
            }
        }

    }
}

/** Points where ground may be seen from a spot, with their distance; kept in flat arrays (a view can report 100,000). */
class VisibleGround {
    private var values = DoubleArray(3 * 4096)
    var size = 0
        private set
    fun add(point: GeoPoint, distanceM: Double) {
        if (size * 3 == values.size) values = values.copyOf(values.size * 2)
        values[size * 3] = point.latitude; values[size * 3 + 1] = point.longitude; values[size * 3 + 2] = distanceM
        size++
    }
    fun addAll(other: VisibleGround) {
        val needed = (size + other.size) * 3
        if (needed > values.size) values = values.copyOf(maxOf(needed, values.size * 2))
        other.values.copyInto(values, size * 3, 0, other.size * 3)
        size += other.size
    }
    inline fun forEach(visit: (latitude: Double, longitude: Double, distanceM: Double) -> Unit) {
        for (i in 0 until size) visit(at(i, 0), at(i, 1), at(i, 2))
    }
    fun at(index: Int, field: Int): Double = values[index * 3 + field]
}
