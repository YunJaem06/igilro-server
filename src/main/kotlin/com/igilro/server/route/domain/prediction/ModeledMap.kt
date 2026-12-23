package com.igilro.server.route.domain.prediction

import com.igilro.server.route.domain.*
import kotlin.math.ceil
import kotlin.math.max

/** Geographic, south-to-north rows. Every classification refers to the cell centre, not its whole area. */
class MapGrid private constructor(
    val bounds: Bounds, val columns: Int, val rows: Int, val targetCellSizeMeters: Double,
    val columnWidthMeters: Double, val rowHeightMeters: Double,
) {
    fun coordinate(column: Double, row: Double) = Coordinate(
        bounds.west + (bounds.east - bounds.west) * column / columns,
        bounds.south + (bounds.north - bounds.south) * row / rows,
    )

    companion object {
        const val MAX_CELLS = 16_384
        fun create(bounds: Bounds, requestedCellSizeMeters: Double? = null): MapGrid {
            if (requestedCellSizeMeters != null && (!requestedCellSizeMeters.isFinite() || requestedCellSizeMeters !in 1.0..50.0))
                throw RouteFailure(RouteFailureReason.INVALID_MAP_QUERY)
            val middleLatitude = (bounds.south + bounds.north) / 2
            val width = Coordinate(bounds.west, middleLatitude).distanceTo(Coordinate(bounds.east, middleLatitude))
            val height = Coordinate(bounds.west, bounds.south).distanceTo(Coordinate(bounds.west, bounds.north))
            // Auto resolution supports the entire loaded pilot, not just a tiny fixed-radius viewport.
            val target = requestedCellSizeMeters ?: max(2.0, ceil(max(width, height) / 127.0))
            val columns = max(1, ceil(width / target).toInt())
            val rows = max(1, ceil(height / target).toInt())
            if (columns.toLong() * rows > MAX_CELLS) throw RouteFailure(RouteFailureReason.INVALID_MAP_QUERY)
            return MapGrid(bounds, columns, rows, target, width / columns, height / rows)
        }
    }
}

data class MapBuilding(val id: String, val modelHeightMeters: Double, val baseElevationMeters: Double,
    val polygons: List<List<List<Coordinate>>>, val footprintRenderable: Boolean = true)
data class ShadowCellRun(val row: Int, val fromColumn: Int, val toColumnExclusive: Int, val ring: List<Coordinate>)
data class ModeledMap(val grid: MapGrid, val buildings: List<MapBuilding>, val shadowRuns: List<ShadowCellRun>,
    val shadedCellCount: Int, val buildingCellCount: Int)

/** Uses the same DEM receiver and prism ray test as route prediction; only the sampling resolution differs. */
internal class ModelMapRenderer(
    private val projection: SceneProjection,
    private val buildings: List<MapBuilding>,
    private val insideBuilding: (Point2) -> Boolean,
    private val shaded: (Coordinate, Point2) -> Boolean,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    fun render(grid: MapGrid, started: Long = nanoTime()): ModeledMap {
        fun checkBudget() {
            if (nanoTime() - started > 3_000_000_000L) throw RouteFailure(RouteFailureReason.MAP_DATA_LIMIT_EXCEEDED)
        }
        var vertexCount = 0
        // Conservative footprint bbox intersection. Return the full footprint, including holes and overhanging bounds.
        val visible = buildings.filter { building ->
            checkBudget()
            val points = building.polygons.flatten().flatten()
            val b = grid.bounds
            val intersects = points.minOf { it.longitude } <= b.east && points.maxOf { it.longitude } >= b.west &&
                points.minOf { it.latitude } <= b.north && points.maxOf { it.latitude } >= b.south
            if (intersects) vertexCount += points.size
            if (vertexCount > MAX_BUILDING_VERTICES) throw RouteFailure(RouteFailureReason.MAP_DATA_LIMIT_EXCEEDED)
            intersects
        }
        var shadedCount = 0
        var buildingCount = 0
        val runs = mutableListOf<ShadowCellRun>()
        for (row in 0 until grid.rows) {
            var start: Int? = null
            for (column in 0..grid.columns) {
                if (column % 32 == 0) checkBudget()
                val isShade = if (column == grid.columns) false else {
                    val coordinate = grid.coordinate(column + .5, row + .5)
                    val point = projection.project(coordinate)
                    if (insideBuilding(point)) { buildingCount++; false }
                    else shaded(coordinate, point).also { if (it) shadedCount++ }
                }
                if (isShade && start == null) start = column
                if (!isShade && start != null) {
                    runs += ShadowCellRun(row, start, column, listOf(
                        grid.coordinate(start.toDouble(), row.toDouble()), grid.coordinate(column.toDouble(), row.toDouble()),
                        grid.coordinate(column.toDouble(), row + 1.0), grid.coordinate(start.toDouble(), row + 1.0),
                        grid.coordinate(start.toDouble(), row.toDouble()),
                    ))
                    start = null
                }
            }
        }
        checkBudget()
        return ModeledMap(grid, visible, runs, shadedCount, buildingCount)
    }
    companion object { const val MAX_BUILDING_VERTICES = 250_000 }
}
