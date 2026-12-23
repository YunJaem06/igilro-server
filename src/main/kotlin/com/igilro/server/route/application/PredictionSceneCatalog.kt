package com.igilro.server.route.application

import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.prediction.PredictionSceneInfo

data class PredictionRegion(val areaId: String, val name: String, val bounds: Bounds,
    val predictionDataVersion: String, val defaultRegion: Boolean)

/** Region discovery does not require materialising every region's terrain and building meshes. */
interface PredictionSceneCatalog {
    fun current(): PredictionSceneInfo?
    fun regions(): List<PredictionRegion> = current()?.let {
        listOf(PredictionRegion(it.graph.areaId,it.areaName,it.graph.bounds,it.dataVersion,true))
    } ?: emptyList()
    fun resolve(points: List<Coordinate>, areaId: String? = null): PredictionSceneInfo? = current()?.also {
        if(areaId!=null && areaId!=it.graph.areaId) throw RouteFailure(RouteFailureReason.PREDICTION_REGION_NOT_FOUND)
    }
}
