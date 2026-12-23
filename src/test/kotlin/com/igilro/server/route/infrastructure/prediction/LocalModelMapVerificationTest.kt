package com.igilro.server.route.infrastructure.prediction

import com.igilro.server.route.api.*
import com.igilro.server.route.application.*
import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.prediction.MapGrid
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.*
import kotlin.test.*

/** Opt-in, file-only verification. No Spring context, socket, provider, DB or Docker is used. */
@EnabledIfEnvironmentVariable(named="IGILRO_LOCAL_MAP_SCENE", matches=".+")
class LocalModelMapVerificationTest {
    @Test fun `loaded local scene renders its full pilot and zoomed viewport with route-aligned shadows`() {
        val source=FileModelPredictionSource(Path.of(System.getenv("IGILRO_LOCAL_MAP_SCENE")))
        val info=source.current()!!; val b=info.graph.bounds
        val clock=Clock.fixed(Instant.parse("2026-10-28T02:00:00Z"),ZoneOffset.UTC)
        val admission=RouteSearchAdmission(burstCapacity=10)
        val search=SearchModelPredictionUseCase(source,clock,admission)
        val query=RouteQuery(Coordinate(127.0374,37.5445),Coordinate(127.0430,37.5480),"walking","fastest",clock.instant())
        val route=search.execute(query)
        val shadeRoute=search.execute(query.copy(mode="shade"))
        assertTrue(shadeRoute.result.shade.ratio!! >= route.result.shade.ratio!!)
        val maps=GetModelMapUseCase(source,clock,admission)
        val reference=route.solarReference
        val mapQuery=ModelMapQuery(b,route.result.evaluatedAt,predictionDataVersion=info.dataVersion,solarReference=reference)
        val start=System.nanoTime()
        val full=maps.execute(mapQuery)
        val fullMillis=(System.nanoTime()-start)/1_000_000
        assertTrue(full.map.grid.columns*full.map.grid.rows<=MapGrid.MAX_CELLS)
        assertTrue(full.map.buildings.isNotEmpty()); assertTrue(full.map.shadedCellCount>0)
        // Check up to 40 shaded cell centres against the finer route sampler using tiny centred segments.
        val grid=full.map.grid
        val centers=full.map.shadowRuns.flatMap { run ->
            (run.fromColumn until run.toColumnExclusive).map { grid.coordinate(it+.5,run.row+.5) }
        }.let { cells -> cells.filterIndexed { index,_ -> index % (cells.size/40).coerceAtLeast(1)==0 }.take(40) }
        val measurements=source.measure(info,centers.map { c ->
            listOf(Coordinate(c.longitude-1e-8,c.latitude),Coordinate(c.longitude+1e-8,c.latitude))
        },reference,full.sun)
        assertTrue(measurements.isNotEmpty()); assertTrue(measurements.all { it.evaluation.ratio==1.0 })
        val zoomBounds=Bounds(127.0365,37.5435,127.0395,37.5465)
        val zoom=maps.execute(mapQuery.copy(bounds=zoomBounds))
        assertTrue(zoom.map.grid.targetCellSizeMeters < grid.targetCellSizeMeters)
        val response=ModelMapController(maps).map(ModelMapRequest(MapBoundsRequest(b.west,b.south,b.east,b.north),
            route.result.evaluatedAt.atOffset(ZoneOffset.UTC),predictionDataVersion=info.dataVersion,
            solarReference=CoordinateRequest(reference.longitude,reference.latitude))).body!!
        val mapper=JsonMapper.builder().findAndAddModules().build()
        val folder=Path.of("build/reports/model-map-local");Files.createDirectories(folder)
        Files.write(folder.resolve("full-map-response.json"),mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(response))
        val exampleBuilding=full.map.buildings.first { building ->
            val points=building.polygons.flatten().flatten()
            building.footprintRenderable && points.all(b::contains) &&
                points.maxOf { it.longitude }-points.minOf { it.longitude }<.0004 &&
                points.maxOf { it.latitude }-points.minOf { it.latitude }<.0004
        }.polygons.flatten().flatten()
        val longitude=(exampleBuilding.minOf { it.longitude }+exampleBuilding.maxOf { it.longitude })/2
        val latitude=(exampleBuilding.minOf { it.latitude }+exampleBuilding.maxOf { it.latitude })/2
        val exampleRequest=ModelMapRequest(MapBoundsRequest((longitude-.0003).coerceAtLeast(b.west),
            (latitude-.0003).coerceAtLeast(b.south),(longitude+.0003).coerceAtMost(b.east),(latitude+.0003).coerceAtMost(b.north)),
            route.result.evaluatedAt.atOffset(ZoneOffset.UTC),predictionDataVersion=info.dataVersion,
            solarReference=CoordinateRequest(reference.longitude,reference.latitude))
        val exampleResponse=ModelMapController(maps).map(exampleRequest).body!!
        Files.write(folder.resolve("example-map-request.json"),mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(exampleRequest))
        Files.write(folder.resolve("example-map-response.json"),mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(exampleResponse))
        val summary=mapOf("predictionDataVersion" to info.dataVersion,"evaluatedAt" to route.result.evaluatedAt,
            "loadedBuildingCount" to info.buildingCount,"visibleBuildingCount" to full.map.buildings.size,
            "unrenderableBuildingModelCount" to response.unrenderableBuildingModelCount,
            "columns" to grid.columns,"rows" to grid.rows,"targetCellSizeMeters" to grid.targetCellSizeMeters,
            "shadedCellCount" to full.map.shadedCellCount,"buildingCellCount" to full.map.buildingCellCount,
            "shadowPolygonCount" to full.map.shadowRuns.size,"fullMapCalculationMillis" to fullMillis,
            "routeAlignedShadedCentersChecked" to measurements.size,"responseBytes" to mapper.writeValueAsBytes(response).size,
            "zoomTargetCellSizeMeters" to zoom.map.grid.targetCellSizeMeters,
            "fastestModeledShadeRatio" to route.result.shade.ratio,"shadeModeledShadeRatio" to shadeRoute.result.shade.ratio)
        Files.write(folder.resolve("summary.json"),mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(summary))
    }
}
