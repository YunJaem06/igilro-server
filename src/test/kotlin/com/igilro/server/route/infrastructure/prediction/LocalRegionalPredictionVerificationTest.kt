package com.igilro.server.route.infrastructure.prediction

import com.igilro.server.route.api.*
import com.igilro.server.route.application.*
import com.igilro.server.route.domain.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.*
import kotlin.test.*

/** Opt-in file-only verification: no Spring context, sockets, providers, DB or Docker. */
@EnabledIfEnvironmentVariable(named="IGILRO_LOCAL_REGION_MANIFEST",matches=".+")
class LocalRegionalPredictionVerificationTest {
    @Test fun `Seoul Forest and Seongsu share original connected roads and regional map predictions`() {
        val source=ConfiguredModelPredictionSource(null,Path.of(System.getenv("IGILRO_LOCAL_REGION_MANIFEST")),1)
        val clock=Clock.fixed(Instant.parse("2026-10-28T02:00:00Z"),ZoneOffset.UTC)
        val admission=RouteSearchAdmission(100,100,2)
        val search=SearchModelPredictionUseCase(source,clock,admission)
        val info=search.coverage("seoul-forest-seongsu");val graph=info.graph
        assertEquals(1,graph.connectedComponents.size)
        assertTrue(graph.bounds.east>127.06)
        // Use actual graph nodes nearest these reference markers; do not fabricate a footpath through a station.
        val forestMarker=Coordinate(127.0374,37.5445);val seongsuMarker=Coordinate(127.0559,37.5446)
        val origin=graph.nodes.values.minBy { it.distanceTo(forestMarker) }
        val destination=graph.nodes.values.minBy { it.distanceTo(seongsuMarker) }
        assertTrue(origin.distanceTo(forestMarker)<50);assertTrue(destination.distanceTo(seongsuMarker)<100)
        val query=RouteQuery(origin,destination,departureAt=clock.instant())
        val results=listOf(query,query.copy(mode="shade"),query.copy(origin=destination,destination=origin),
            query.copy(origin=destination,destination=origin,mode="shade")).map { search.execute(it) }
        results.forEach { prediction ->
            assertEquals("seoul-forest-seongsu",prediction.info.graph.areaId)
            assertTrue(prediction.result.route.distanceMeters>1000)
            assertTrue(prediction.result.route.coordinates.any { it.longitude>127.05 })
            assertTrue(prediction.result.route.traversals.isNotEmpty())
            assertTrue(prediction.result.route.traversals.all { traversal -> graph.edges.any { it.id==traversal.edgeId } })
            assertTrue(prediction.sections.isNotEmpty());assertNotNull(prediction.result.guidance)
            assertTrue(prediction.result.shade.ratio!! in 0.0..1.0)
        }
        for ((fastest,shade) in listOf(results[0] to results[1],results[2] to results[3])) {
            assertTrue(shade.result.route.durationSeconds<=fastest.result.route.durationSeconds*1.3+1)
            assertTrue(shade.result.route.durationSeconds*(1-shade.result.shade.ratio!!) <=
                fastest.result.route.durationSeconds*(1-fastest.result.shade.ratio!!)+1)
        }
        val maps=GetModelMapUseCase(source,clock,admission)
        val chosen=results[1]
        val map=maps.execute(ModelMapQuery(Bounds(127.0548,37.5438,127.0568,37.5458),clock.instant(),
            predictionDataVersion=info.dataVersion,solarReference=chosen.solarReference,areaId=graph.areaId))
        assertTrue(map.map.buildings.isNotEmpty());assertTrue(map.map.shadedCellCount>0)
        val full=maps.execute(ModelMapQuery(graph.bounds,clock.instant(),predictionDataVersion=info.dataVersion,
            solarReference=chosen.solarReference,areaId=graph.areaId))
        assertTrue(full.map.grid.columns*full.map.grid.rows<=16_384)
        // Selecting an older registered scene still works after the one-entry cache evicts the expanded scene.
        val old=source.regions().firstOrNull { !it.defaultRegion }
        if(old!=null) assertEquals(old.areaId,search.coverage(old.areaId).graph.areaId)
        assertEquals(info.dataVersion,search.coverage(graph.areaId).dataVersion)
        val folder=Path.of("build/reports/prediction-regions");Files.createDirectories(folder)
        val mapper=JsonMapper.builder().findAndAddModules().build()
        fun write(name: String,value: Any)=Files.write(folder.resolve(name),mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(value))
        val controller=ModelPredictionController(search)
        val request=RouteSearchRequest(CoordinateRequest(origin.longitude,origin.latitude),CoordinateRequest(destination.longitude,destination.latitude),
            mode="shade",departureAt=clock.instant().atOffset(ZoneOffset.UTC))
        write("route-request.json",request)
        write("shade-response.json",controller.search(request,graph.areaId))
        write("regions-response.json",controller.regions())
        val mapRequest=ModelMapRequest(MapBoundsRequest(127.0548,37.5438,127.0568,37.5458),clock.instant().atOffset(ZoneOffset.UTC),
            predictionDataVersion=info.dataVersion,solarReference=CoordinateRequest(chosen.solarReference.longitude,chosen.solarReference.latitude))
        write("map-request.json",mapRequest)
        write("seongsu-map-response.json",ModelMapController(maps).map(mapRequest,graph.areaId).body!!)
        write("summary.json",mapOf("areaId" to graph.areaId,"bounds" to graph.bounds,"predictionDataVersion" to info.dataVersion,
            "sourceComponentCount" to info.sourceComponentCount,"excludedDisconnectedNodes" to info.excludedDisconnectedNodeCount,
            "nodes" to graph.nodes.size,"edges" to graph.edges.size,"buildingModels" to info.buildingCount,"terrainTiles" to info.terrainTileCount,
            "origin" to origin,"destination" to destination,"seongsuReferenceDistanceMeters" to destination.distanceTo(seongsuMarker),
            "results" to results.map { prediction -> mapOf("mode" to prediction.result.mode,"distanceMeters" to prediction.result.route.distanceMeters,
                "durationSeconds" to prediction.result.route.durationSeconds,"modeledShadeRatio" to prediction.result.shade.ratio,
                "shadeSegmentCount" to prediction.sections.size) },
            "seongsuMapBuildings" to map.map.buildings.size,"seongsuMapShadowPolygons" to map.map.shadowRuns.size,
            "fullRegionGridCells" to full.map.grid.columns*full.map.grid.rows,"fullRegionTargetCellSizeMeters" to full.map.grid.targetCellSizeMeters))
    }
}
