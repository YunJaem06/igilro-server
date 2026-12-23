package com.igilro.server.route.application

import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.prediction.*
import com.igilro.server.route.domain.shade.*
import java.time.Clock
import java.time.Instant

interface ModelMapSource : PredictionSceneCatalog {
    fun map(info: PredictionSceneInfo, grid: MapGrid, center: Coordinate, sun: SolarPosition): ModeledMap
}

data class ModelMapQuery(val bounds: Bounds, val departureAt: Instant? = null, val cellSizeMeters: Double? = null,
    val predictionDataVersion: String? = null, val solarReference: Coordinate? = null, val areaId: String? = null)
data class ModelMapResult(val map: ModeledMap, val info: PredictionSceneInfo, val evaluatedAt: Instant,
    val solarReference: Coordinate, val sun: SolarPosition)

class GetModelMapUseCase(private val source: ModelMapSource, private val clock: Clock, private val admission: RouteSearchAdmission) {
    fun execute(query: ModelMapQuery): ModelMapResult {
        val grid = MapGrid.create(query.bounds, query.cellSizeMeters)
        if (query.predictionDataVersion != null && (query.predictionDataVersion.isBlank() || query.predictionDataVersion.length > 100))
            throw RouteFailure(RouteFailureReason.INVALID_MAP_QUERY)
        return admission.execute {
            val bounds = query.bounds
            val info = source.resolve(listOf(Coordinate(bounds.west,bounds.south),Coordinate(bounds.east,bounds.north)),query.areaId)
                ?: throw RouteFailure(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE)
            if (!info.graph.bounds.contains(Coordinate(bounds.west, bounds.south)) ||
                !info.graph.bounds.contains(Coordinate(bounds.east, bounds.north)))
                throw RouteFailure(RouteFailureReason.OUTSIDE_SUPPORTED_AREA)
            if (query.predictionDataVersion != null && query.predictionDataVersion != info.dataVersion)
                throw RouteFailure(RouteFailureReason.PREDICTION_VERSION_MISMATCH)
            val reference = query.solarReference ?: Coordinate((bounds.west + bounds.east) / 2, (bounds.south + bounds.north) / 2)
            if (!info.graph.bounds.contains(reference)) throw RouteFailure(RouteFailureReason.OUTSIDE_SUPPORTED_AREA)
            val at = query.departureAt ?: clock.instant()
            val sun = SolarPositionCalculator().calculate(reference, at)
            if (sun == null || sun.altitudeDegrees < 5) throw RouteFailure(RouteFailureReason.SHADE_TIME_UNSUPPORTED)
            ModelMapResult(source.map(info, grid, reference, sun), info, at, reference, sun)
        }
    }
}
