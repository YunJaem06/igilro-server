package com.igilro.server.route.api

import com.igilro.server.route.application.*
import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.prediction.ModelScene
import com.igilro.server.shared.api.error.ApiErrorResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import java.time.Instant
import java.time.OffsetDateTime

data class MapBoundsRequest(
    @field:NotNull val west: Double?, @field:NotNull val south: Double?,
    @field:NotNull val east: Double?, @field:NotNull val north: Double?,
)
data class ModelMapRequest(
    @field:Valid val bounds: MapBoundsRequest,
    @field:Schema(description="오프셋 포함 시각. 경로 표시 시 검색 응답의 evaluatedAt을 그대로 전달")
    val departureAt: OffsetDateTime? = null,
    @field:Schema(description="1~50m. 생략 시 최소 2m, 최대 16,384셀을 만족하는 자동 해상도. 과도한 셀 수는 400", minimum="1", maximum="50")
    val cellSizeMeters: Double? = null,
    @field:Schema(description="경로 응답의 predictionDataVersion. 불일치 시 409")
    val predictionDataVersion: String? = null,
    @field:Valid @field:Schema(description="경로 응답의 solarReference. 생략 시 지도 범위 중심으로 태양을 계산")
    val solarReference: CoordinateRequest? = null,
)

data class MapFeatureCollection<T>(val features: List<T>, val type: String = "FeatureCollection")
data class MapMultiPolygon(val coordinates: List<List<List<List<Double>>>>, val type: String = "MultiPolygon")
data class MapPolygon(val coordinates: List<List<List<Double>>>, val type: String = "Polygon")
data class MapBuildingProperties(val modelHeightMeters: Double, val baseElevationMeters: Double,
    val geometryStatus: String,
    val heightSource: String = "VWORLD_MODEL_ATTRIBUTE", val baseMethod: String = "DEM_AT_MODEL_INTERIOR_POINT")
data class MapBuildingFeature(val id: String, val geometry: MapMultiPolygon?, val properties: MapBuildingProperties,
    val type: String = "Feature")
data class MapShadowProperties(val row: Int, val fromColumn: Int, val toColumnExclusive: Int,
    val state: String = "MODEL_BASED_SHADE")
data class MapShadowFeature(val id: String, val geometry: MapPolygon, val properties: MapShadowProperties,
    val type: String = "Feature")
data class MapGridResponse(val columns: Int, val rows: Int, val targetCellSizeMeters: Double,
    val columnWidthMeters: Double, val rowHeightMeters: Double, val sampledCellCount: Int,
    val shadedCellCount: Int, val buildingCellCount: Int, val sampling: String = "CELL_CENTER",
    val rowOrder: String = "SOUTH_TO_NORTH")
data class ModelMapResponse(val bounds: List<Double>, val evaluatedAt: Instant, val predictionDataVersion: String,
    val modelVersion: String, val solarReference: CoordinateResponse, val sunAltitudeDegrees: Double, val sunAzimuthDegrees: Double,
    val buildings: MapFeatureCollection<MapBuildingFeature>, val shadows: MapFeatureCollection<MapShadowFeature>,
    val grid: MapGridResponse, val attribution: String, val limitations: List<String>, val buildingModelCount: Int,
    val omittedBuildingModelCount: Int, val sceneBufferMetersApprox: Double, val projectionMaxErrorMeters: Double,
    val unrenderableBuildingModelCount: Int,val areaId: String,
    val quality: String = "EXPERIMENTAL_PARTIAL_MODEL", val physicalShadeCoverage: Double? = null,
    val mapModelVersion: String = "public-3d-ground-shadow-grid-v1")

@RestController
@RequestMapping("/api/v1/routes/predictions")
@Tag(name="Route predictions")
class ModelMapController(private val maps: GetModelMapUseCase) {
    @PostMapping("/map", consumes=[MediaType.APPLICATION_JSON_VALUE], produces=[MediaType.APPLICATION_JSON_VALUE])
    @Operation(summary="지도용 건물 모델과 지면 예측 그늘", operationId="getModelPredictionMap",
        description="coverage 내부 bounds를 요청합니다. 건물은 bbox가 겹치는 원본 전체 MultiPolygon, 표시 불가 형상은 geometry=null/UNSUPPORTED_MODEL_FOOTPRINT입니다. 그늘은 DEM·건물 광선 판정의 셀 중심 근사를 행별 Polygon으로 제공합니다. 건물 내부 셀은 제외합니다. 경로와 일치시키려면 evaluatedAt, predictionDataVersion, solarReference를 전달합니다. 경로의 0.5m 그늘 구간보다 거친 지도 표시용 결과입니다.")
    @ApiResponse(responseCode="200", description="WGS84 건물과 예측 그늘 GeoJSON FeatureCollection")
    @ApiResponse(responseCode="400", description="INVALID_REQUEST / INVALID_MAP_QUERY", content=[Content(schema=Schema(implementation=ApiErrorResponse::class))])
    @ApiResponse(responseCode="409", description="PREDICTION_VERSION_MISMATCH", content=[Content(schema=Schema(implementation=ApiErrorResponse::class))])
    @ApiResponse(responseCode="404", description="PREDICTION_REGION_NOT_FOUND", content=[Content(schema=Schema(implementation=ApiErrorResponse::class))])
    @ApiResponse(responseCode="422", description="OUTSIDE_SUPPORTED_AREA / SHADE_TIME_UNSUPPORTED", content=[Content(schema=Schema(implementation=ApiErrorResponse::class))])
    @ApiResponse(responseCode="429", description="TOO_MANY_REQUESTS: 경로 검색과 한도 공유", headers=[Header(name="Retry-After", schema=Schema(type="integer"))], content=[Content(schema=Schema(implementation=ApiErrorResponse::class))])
    @ApiResponse(responseCode="503", description="PREDICTION_DATA_UNAVAILABLE / MAP_DATA_LIMIT_EXCEEDED / ROUTE_SEARCH_BUSY", headers=[Header(name="Retry-After", description="BUSY 응답에서 제공", schema=Schema(type="integer"))], content=[Content(schema=Schema(implementation=ApiErrorResponse::class))])
    fun map(@Valid @RequestBody request: ModelMapRequest,@RequestParam(name="areaId",required=false) areaId: String?=null): ResponseEntity<ModelMapResponse> {
        val query = try {
            val b=request.bounds
            ModelMapQuery(Bounds(requireNotNull(b.west),requireNotNull(b.south),requireNotNull(b.east),requireNotNull(b.north)),
                request.departureAt?.toInstant(),request.cellSizeMeters,request.predictionDataVersion,
                request.solarReference?.let { Coordinate(it.longitude,it.latitude) },areaId)
        } catch (_: IllegalArgumentException) { throw RouteFailure(RouteFailureReason.INVALID_MAP_QUERY) }
        val result=maps.execute(query); val map=result.map; val info=result.info; val grid=map.grid; val b=grid.bounds
        fun point(c: Coordinate)=listOf(c.longitude,c.latitude)
        val response=ModelMapResponse(listOf(b.west,b.south,b.east,b.north),result.evaluatedAt,info.dataVersion,
            ModelScene.MODEL_VERSION,CoordinateResponse(result.solarReference.longitude,result.solarReference.latitude),
            result.sun.altitudeDegrees,result.sun.azimuthDegrees,
            MapFeatureCollection(map.buildings.map { building -> MapBuildingFeature(building.id,
                if(building.footprintRenderable) MapMultiPolygon(building.polygons.map { polygon -> polygon.map { ring -> ring.map(::point) } }) else null,
                MapBuildingProperties(building.modelHeightMeters,building.baseElevationMeters,
                    if(building.footprintRenderable) "AVAILABLE" else "UNSUPPORTED_MODEL_FOOTPRINT")) }),
            MapFeatureCollection(map.shadowRuns.map { run -> MapShadowFeature("shade-${run.row}-${run.fromColumn}-${run.toColumnExclusive}",
                MapPolygon(listOf(run.ring.map(::point))),MapShadowProperties(run.row,run.fromColumn,run.toColumnExclusive)) }),
            MapGridResponse(grid.columns,grid.rows,grid.targetCellSizeMeters,grid.columnWidthMeters,grid.rowHeightMeters,
                grid.columns*grid.rows,map.shadedCellCount,map.buildingCellCount),info.attribution,
            (info.limitations+listOf("CELL_CENTER_SHADOW_MASK_NOT_EXACT_BOUNDARY","BUILDING_INTERIOR_CELLS_EXCLUDED",
                "BUILDING_FOOTPRINT_BBOX_SELECTION_UNCLIPPED","UNSUPPORTED_FOOTPRINT_GEOMETRY_IS_NULL_CASTERS_RETAINED")).distinct(),info.buildingCount,info.omittedBuildingCount,
            info.sceneBufferMetersApprox,info.projectionErrorMeters,map.buildings.count { !it.footprintRenderable },info.graph.areaId)
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response)
    }
}
