package com.harsh.peakbud.data.regions

import com.harsh.peakbud.core.geo.Geography
import com.harsh.peakbud.core.geo.Horizon
import com.harsh.peakbud.core.model.GeoBounds
import com.harsh.peakbud.core.model.GeoPoint
import com.harsh.peakbud.core.toDegrees
import com.harsh.peakbud.core.toRadians
import com.harsh.peakbud.data.terrain.HgtTerrain
import kotlin.math.*

/** One 1° terrain tile, named by its south-west corner like the HGT file that holds it. */
data class TileCell(val lat: Int, val lon: Int) {
    init { require(lat in -90..89 && lon in -180..179) }
    val name: String get() = HgtTerrain.tileName(lat, lon)
    companion object {
        fun of(name: String): TileCell = FarView.tileCorner(name).let { (lat, lon) -> TileCell(lat, lon) }
        /** The tile a point lies in; 180° E is the same meridian as 180° W. */
        fun at(point: GeoPoint): TileCell = TileCell(floor(point.latitude).toInt().coerceAtMost(89),
            floor(if (point.longitude >= 180.0) -180.0 else point.longitude).toInt())
    }
}

/**
 * How the coverage map shows a tile. IN_USE: the current Home view reads it. DOWNLOADED: some pack holds it but the view
 * does not reach it. DOWNLOADABLE: nothing holds it yet. UNAVAILABLE: no pack may hold it.
 */
enum class CellState { IN_USE, DOWNLOADED, DOWNLOADABLE, UNAVAILABLE }

/** What a coverage-map selection would install. Sizes are estimates unless [exactSize]. */
sealed interface CoverageInstall {
    val tiles: List<String>
    val downloadBytes: Long
    val installedBytes: Long
    val exactSize: Boolean

    /** A new hiking area (1″, with peaks) the user can stand anywhere inside, like "Download an area". */
    data class Area(val area: DownloadArea) : CoverageInstall {
        override val tiles get() = area.tiles
        override val downloadBytes get() = tiles.size * FarView.ESTIMATED_DOWNLOAD_BYTES
        override val installedBytes get() = area.installedBytes
        override val exactSize get() = false
    }

    /** Distant terrain (3″ or coarser) and peaks lent to the view from [FarViewPlan.area], like "Extend view distance". */
    data class Far(val plan: FarViewPlan) : CoverageInstall {
        override val tiles get() = plan.tiles
        override val downloadBytes get() = plan.downloadBytes
        override val installedBytes get() = plan.installedBytes
        override val exactSize get() = plan.exactSize
    }
}

/** Why a selection cannot be installed as it stands. */
enum class CoverageProblem { NOTHING_SELECTED, CROSSES_ANTIMERIDIAN, NEEDS_AREA, OUT_OF_REACH, TOO_LARGE }

/** The ways to install a selection, recommended first; [problem] says why there are none. */
data class CoverageChoice(val options: List<CoverageInstall>, val problem: CoverageProblem? = null)

object Coverage {
    /**
     * Tile rows packs accept, as RegionStore.parse enforces: the elevation sources end at 60° N and 56° S. Skadi answers
     * for ocean tiles too (bathymetry or sea level), so there is no cheap "no data" signal beyond these rows.
     */
    val SUPPORTED_ROWS = -56..59
    /** Largest rectangle offered as one hiking area: 16 full-detail tiles are about 415 MB on the phone. */
    const val MAX_AREA_TILES = 16
    /** Areas narrower than this radius (a one-tile area far north) would hardly be worth standing in. */
    const val MIN_AREA_RADIUS_M = 5_000.0

    fun available(cell: TileCell): Boolean = cell.lat in SUPPORTED_ROWS

    /** Installed packs holding each tile name, hiking areas before far views. */
    fun holders(packs: List<RegionPack>): Map<String, List<RegionPack>> {
        val out = HashMap<String, MutableList<RegionPack>>()
        for (pack in packs.sortedBy { it.kind }) for (file in pack.files) {
            if (file.path.endsWith(".hgt")) out.getOrPut(file.path.removePrefix("terrain/")) { ArrayList() } += pack
        }
        return out
    }

    /** [inUse] comes from the view's own terrain pool (ViewTerrain.tiles), so the map matches what Home draws. */
    fun state(cell: TileCell, holders: Map<String, List<RegionPack>>, inUse: Set<String>): CellState = when {
        cell.name in inUse -> CellState.IN_USE
        holders[cell.name].orEmpty().isNotEmpty() -> CellState.DOWNLOADED
        !available(cell) -> CellState.UNAVAILABLE
        else -> CellState.DOWNLOADABLE
    }

    /**
     * Every cell of the rectangle with corners [from] and [to]. Longitude takes the shorter way round, so a drag from
     * 179° E to 179° W selects two columns across the antimeridian rather than 358 the other way.
     */
    fun rectangle(from: TileCell, to: TileCell): List<TileCell> {
        val east = (to.lon - from.lon + 360) % 360
        val (start, width) = if (east <= 180) from.lon to east else to.lon to 360 - east
        return (min(from.lat, to.lat)..max(from.lat, to.lat)).flatMap { lat ->
            (0..width).map { step -> TileCell(lat, (start + step + 180).mod(360) - 180) }
        }
    }

    /** Adds the cell, or removes it if it is already selected. */
    fun toggle(selection: Set<TileCell>, cell: TileCell): Set<TileCell> = if (cell in selection) selection - cell else selection + cell

    /** True when the cells straddle 180°: packs keep west < east, so such a selection cannot be one pack. */
    fun crossesAntimeridian(cells: Collection<TileCell>): Boolean = cells.isNotEmpty() && cells.maxOf { it.lon } - cells.minOf { it.lon } >= 180

    /**
     * How to install [selection]. A complete rectangle of at most [MAX_AREA_TILES] becomes a hiking area; cells within the
     * farthest possible view of [active] ([Horizon.limitM]) can extend it as a far view. When both are possible the area comes first if the user
     * ([here]) stands in it or nothing is active, and the far view first otherwise: distant cells around the current
     * area are usually meant to widen its view, not to become a place to stand.
     */
    fun plan(selection: Set<TileCell>, active: RegionPack?, catalog: List<CatalogRegion>, here: GeoPoint?, areaName: String): CoverageChoice {
        if (selection.isEmpty()) return CoverageChoice(emptyList(), CoverageProblem.NOTHING_SELECTED)
        if (crossesAntimeridian(selection)) return CoverageChoice(emptyList(), CoverageProblem.CROSSES_ANTIMERIDIAN)
        val cells = selection.sortedWith(compareBy({ it.lat }, { it.lon }))
        val area = area(cells, here, areaName)?.let { CoverageInstall.Area(it) }
        // Without the terrain at hand, the bound is geometric: the farthest any ground could be seen from anywhere.
        val limit = Horizon.limitM(Horizon.HIGHEST_GROUND_M)
        val reach = active?.takeIf { it.kind == PackKind.AREA }?.let { FarView.tilesAround(it.observerBounds, limit).toSet() }
        val far = if (active != null && reach != null && cells.all { it.name in reach })
            CoverageInstall.Far(FarView.forTiles(active, cells.map { it.name }, catalog, limit)) else null
        val standing = here != null && area != null && cells.any { it == TileCell.at(here) }
        val options = if (standing || active == null) listOfNotNull(area, far) else listOfNotNull(far, area)
        if (options.isNotEmpty()) return CoverageChoice(options)
        return CoverageChoice(emptyList(), when {
            isRectangle(cells) && cells.size > MAX_AREA_TILES -> CoverageProblem.TOO_LARGE
            active == null -> CoverageProblem.NEEDS_AREA
            else -> CoverageProblem.OUT_OF_REACH
        })
    }

    private fun isRectangle(cells: List<TileCell>): Boolean {
        val lats = cells.maxOf { it.lat } - cells.minOf { it.lat } + 1
        val lons = cells.maxOf { it.lon } - cells.minOf { it.lon } + 1
        return cells.toSet().size == lats * lons
    }

    /**
     * A hiking area covering exactly [cells]: viewpoints inset from the rectangle's edges by the viewing radius, so the
     * store's rule (terrain covers every viewpoint plus its radius) holds with no extra tile. The radius is 30 km, or
     * less where the rectangle is too narrow for that. Null when the cells are not such an area.
     */
    internal fun area(cells: List<TileCell>, here: GeoPoint?, name: String): DownloadArea? {
        if (cells.size > MAX_AREA_TILES || !isRectangle(cells) || cells.any { !available(it) }) return null
        val s = cells.minOf { it.lat }.toDouble(); val n = cells.maxOf { it.lat } + 1.0
        val w = cells.minOf { it.lon }.toDouble(); val e = cells.maxOf { it.lon } + 1.0
        val metresPerDegree = Geography.EARTH_RADIUS_M * PI / 180
        val poleward = max(abs(s), abs(n))
        val radius = min(DownloadArea.RADIUS_M, 0.4 * min((n - s) * metresPerDegree, (e - w) * metresPerDegree * cos(toRadians(poleward))))
        if (radius < MIN_AREA_RADIUS_M) return null
        // The store widens the viewpoints by the radius (plus 1″) and must land inside these tiles: keep a hair inside.
        val angular = toDegrees(radius / Geography.EARTH_RADIUS_M) + 1.0 / 3600 + 1e-6
        val margin = angular / cos(toRadians(poleward)) + 1e-6
        val observer = runCatching { GeoBounds(s + angular, w + margin, n - angular, e - margin) }.getOrNull() ?: return null
        if (observer.south >= observer.north || observer.west >= observer.east || observer.south <= -55 || observer.north >= 59) return null
        val centre = GeoPoint((observer.south + observer.north) / 2, (observer.west + observer.east) / 2)
        val point = here?.takeIf { observer.contains(it) } ?: centre
        val rectangle = GeoBounds(s, w, n, e)
        return DownloadArea(point, name.trim().take(100).ifBlank { return null }, observer, rectangle, rectangle, cells.map { it.name }, radius)
    }
}
