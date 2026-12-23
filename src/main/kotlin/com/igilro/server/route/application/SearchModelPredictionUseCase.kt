package com.igilro.server.route.application

import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.prediction.*
import com.igilro.server.route.domain.shade.*
import java.time.Clock

interface ModelPredictionSource : PredictionSceneCatalog {
    fun measure(info: PredictionSceneInfo, paths: List<List<Coordinate>>, center: Coordinate, sun: SolarPosition): List<ShadePathMeasurement>
    fun trace(info: PredictionSceneInfo,path: List<Coordinate>,center: Coordinate,sun: SolarPosition): ModeledPathPrediction
}

data class ModelPredictionResult(val result: RouteSearchResult,val info: PredictionSceneInfo,val baselineModeledShadeRatio: Double,
    val sections: List<ModeledShadeSection>,val solarReference: Coordinate)

class SearchModelPredictionUseCase(
    private val source: ModelPredictionSource,
    private val clock: Clock,
    private val admission: RouteSearchAdmission,
) {
    fun execute(query: RouteQuery,areaId: String?=null): ModelPredictionResult {
        if(query.travelMode!="walking" || query.mode !in setOf("fastest","shade","sunlight") || query.origin==query.destination)
            throw RouteFailure(RouteFailureReason.INVALID_QUERY)
        return admission.execute { search(query,areaId) }
    }

    private fun search(query: RouteQuery,areaId: String?): ModelPredictionResult {
        val info=source.resolve(listOf(query.origin,query.destination),areaId) ?: throw RouteFailure(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE)
        val graph=info.graph
        if(!graph.bounds.contains(query.origin) || !graph.bounds.contains(query.destination)) throw RouteFailure(RouteFailureReason.OUTSIDE_SUPPORTED_AREA)
        val at=query.departureAt ?: clock.instant()
        val baseline=DijkstraRoutePlanner().find(graph,query.origin,query.destination,MAXIMUM_SNAP_METERS)
        val center=Coordinate((baseline.coordinates.minOf { it.longitude }+baseline.coordinates.maxOf { it.longitude })/2,
            (baseline.coordinates.minOf { it.latitude }+baseline.coordinates.maxOf { it.latitude })/2)
        val sun=SolarPositionCalculator().calculate(center,at)
        if(sun==null || sun.altitudeDegrees<5) throw RouteFailure(RouteFailureReason.SHADE_TIME_UNSUPPORTED)
        val optimizer=ShadeRouteOptimizer()
        val network=if(query.mode!="fastest") optimizer.prepare(graph,baseline) else null
        val measurements=source.measure(info,listOf(baseline.coordinates)+(network?.paths ?: emptyList()),center,sun)
        val result=if(network==null) RouteSearchResult(baseline,graph.dataVersion,at,measurements.first().evaluation)
        else {
            val minimize = if (query.mode == "sunlight") ShadeRouteOptimizer.Exposure.SHADE
                else ShadeRouteOptimizer.Exposure.SUNLIGHT
            val optimized = optimizer.find(network, measurements, minimize)
            RouteSearchResult(optimized.route, graph.dataVersion, at, optimized.shade, query.mode, baseline.durationSeconds)
        }
        val trace=source.trace(info,result.route.coordinates,center,sun)
        return ModelPredictionResult(result.copy(shade=trace.measurement.evaluation,guidance=RouteGuidanceGenerator().generate(graph,result.route)),info,
            if(network==null) trace.measurement.evaluation.ratio!! else measurements.first().evaluation.ratio!!,trace.sections,center)
    }
    fun coverage(areaId: String?=null)=source.resolve(emptyList(),areaId) ?: throw RouteFailure(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE)
    fun regions()=source.regions().also { if(it.isEmpty()) throw RouteFailure(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE) }
    companion object { const val MAXIMUM_SNAP_METERS=50.0 }
}
