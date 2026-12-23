package com.igilro.server.route.domain.prediction

import com.igilro.server.route.domain.*
import kotlin.math.floor

/** Synthetic geometry only; it makes no claim about real Seoul Forest buildings. */
internal class ModelMapTestScene {
    val center=Coordinate(127.0374,37.5483)
    val projection=SceneProjection(center,listOf(listOf(88000.0,0.0),listOf(0.0,111000.0),listOf(0.0,0.0)))
    fun coordinate(x: Double,y: Double)=projection.inverse(Point2(x,y))
    fun bounds(west: Double=-10.0,south: Double=-5.0,east: Double=0.0,north: Double=5.0): Bounds {
        val a=coordinate(west,south); val b=coordinate(east,north)
        return Bounds(a.longitude,a.latitude,b.longitude,b.latitude)
    }
    fun ring(w: Double,s: Double,e: Double,n: Double)=listOf(Point2(w,s),Point2(e,s),Point2(e,n),Point2(w,n),Point2(w,s))
    fun building()=ScenePrism("synthetic-building",20.0,10.0,listOf(listOf(ring(5.0,-20.0,10.0,20.0))))
    fun scene(buildings: List<ScenePrism> = listOf(building()), elevation: Double=10.0): ModelScene {
        val size=36.0/(1 shl 15)
        val x=floor((center.longitude+180)/size).toInt(); val y=floor((center.latitude+90)/size).toInt()
        val terrain=(-1..1).flatMap { dx -> (-1..1).map { dy -> TerrainTile(15,x+dx,y+dy,List(4225) { elevation }) } }
        return ModelScene(projection,terrain,buildings)
    }
    fun info(): PredictionSceneInfo {
        val nodes=mapOf(1L to coordinate(-15.0,0.0),2L to coordinate(15.0,0.0))
        val graph=WalkingGraph("fixture-graph","fixture",bounds(-40.0,-40.0,40.0,40.0),nodes,listOf(WalkingEdge(1,1,2,30.0)))
        return PredictionSceneInfo("model-fixture",graph,"synthetic fixture",listOf("MODEL_HEIGHTS_ARE_NOT_ACTUAL_HEIGHTS","PARTIAL_PROVIDER_SCENE"),1,9,.01)
    }
}
