package com.harsh.peakbud.data.online

import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.data.terrain.Relief
import kotlin.math.floor

/** Where to look for the names of distant peaks: the map [tiles] over ground that may be seen, and nothing off that ground. */
class FarNames private constructor(val tiles: List<Long>, private val cells: Set<Int>) {
    /** Whether [point] lies in a relief cell that may be seen, or right beside one. */
    fun maySee(point: GeoPoint): Boolean {
        for (dy in -1..1) for (dx in -1..1) if (cell(point.latitude, point.longitude, dy, dx) in cells) return true
        return false
    }

    companion object {
        /** The most detailed level that needs no more than [MAX_TILES]; the coarsest holds each region's highest peaks. */
        private val ZOOMS = listOf(9, 8, 7)
        private const val MAX_TILES = 40

        /** The names to ask for beyond [fromM], or null when no distant ground may be seen. */
        fun of(visible: VisibleGround, fromM: Double = OnlinePeaks.RADIUS_M): FarNames? {
            val cells = HashSet<Int>()
            val levels = ZOOMS.map { LinkedHashSet<Long>() }
            visible.forEach { latitude, longitude, distance ->
                if (distance > fromM && cells.add(cell(latitude, longitude, 0, 0))) {
                    val point = GeoPoint(latitude, longitude)
                    ZOOMS.forEachIndexed { i, zoom -> levels[i] += OnlinePlan.keyAt(point, zoom) }
                }
            }
            if (cells.isEmpty()) return null
            return FarNames((levels.firstOrNull { it.size <= MAX_TILES } ?: levels.last()).toList(), cells)
        }

        private fun cell(latitude: Double, longitude: Double, dy: Int, dx: Int): Int {
            val columns = 360 * Relief.CELLS
            val row = floor((latitude + 90) * Relief.CELLS).toInt() + dy
            val column = (floor((longitude + 180) * Relief.CELLS).toInt() + dx).mod(columns)
            return row * columns + column
        }
    }
}
