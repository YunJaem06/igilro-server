package com.igilro.server.route.infrastructure.prediction

import com.igilro.server.route.application.*
import com.igilro.server.route.domain.Coordinate
import com.igilro.server.route.domain.prediction.*
import com.igilro.server.route.domain.shade.SolarPosition
import java.nio.file.Path

/** Exposes both application ports from the same configured catalog and snapshot cache. */
class ConfiguredModelPredictionSource(file: Path?, manifest: Path?, maxCachedRegions: Int) : ModelPredictionSource, ModelMapSource {
    private val predictions: ModelPredictionSource
    private val maps: ModelMapSource
    init {
        require(maxCachedRegions in 1..4) { "Prediction region cache size must be 1..4" }
        require(file==null || manifest==null) { "Choose a prediction scene file or region catalog, not both" }
        if(manifest==null) {
            val source=FileModelPredictionSource(file); predictions=source; maps=source
        } else {
            val source=RegionalModelPredictionSource(manifest,maxCachedRegions); predictions=source; maps=source
        }
    }
    override fun current()=predictions.current()
    override fun regions()=predictions.regions()
    override fun resolve(points: List<Coordinate>,areaId: String?)=predictions.resolve(points,areaId)
    override fun measure(info: PredictionSceneInfo,paths: List<List<Coordinate>>,center: Coordinate,sun: SolarPosition)=predictions.measure(info,paths,center,sun)
    override fun trace(info: PredictionSceneInfo,path: List<Coordinate>,center: Coordinate,sun: SolarPosition)=predictions.trace(info,path,center,sun)
    override fun map(info: PredictionSceneInfo,grid: MapGrid,center: Coordinate,sun: SolarPosition)=maps.map(info,grid,center,sun)
}
