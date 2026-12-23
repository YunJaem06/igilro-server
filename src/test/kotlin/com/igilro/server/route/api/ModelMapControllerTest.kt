package com.igilro.server.route.api

import com.igilro.server.route.application.*
import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.prediction.*
import com.igilro.server.route.domain.shade.SolarPosition
import com.igilro.server.shared.api.RequestIdFilter
import com.igilro.server.shared.api.error.GlobalExceptionHandler
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import java.time.*

class ModelMapControllerTest {
    private val fixture=ModelMapTestScene()
    private val info=fixture.info()
    private val clock=Clock.fixed(Instant.parse("2026-10-28T03:00:00Z"),ZoneOffset.UTC)
    private var enabled=true
    private var invalidFootprint=false
    private var failure: RouteFailureReason?=null
    private val source=object : ModelMapSource {
        override fun current()=if(enabled) info else null
        override fun map(info: PredictionSceneInfo,grid: MapGrid,center: Coordinate,sun: SolarPosition): ModeledMap {
            failure?.let { throw RouteFailure(it) }
            val scene=if(invalidFootprint) fixture.scene(listOf(ScenePrism("degenerate",20.0,10.0,
                listOf(listOf(listOf(Point2(0.0,0.0),Point2(1.0,0.0),Point2(2.0,0.0),Point2(0.0,0.0))))))) else fixture.scene()
            return scene.map(grid,center,sun)
        }
    }
    private fun mvc(admission: RouteSearchAdmission=RouteSearchAdmission())=
        MockMvcBuilders.standaloneSetup(ModelMapController(GetModelMapUseCase(source,clock,admission)))
            .setControllerAdvice(RouteExceptionHandler(clock),GlobalExceptionHandler(clock))
            .addFilters<StandaloneMockMvcBuilder>(RequestIdFilter()).build()
    private val bounds=fixture.bounds(-30.0,-30.0,30.0,30.0)
    private val boundsJson="""{"west":${bounds.west},"south":${bounds.south},"east":${bounds.east},"north":${bounds.north}}"""
    private fun request(extra: String="",b: String=boundsJson)=post("/api/v1/routes/predictions/map")
        .contentType(MediaType.APPLICATION_JSON).content("""{"bounds":$b$extra}""")

    @Test fun `map response contains separate WGS84 collections source-aware heights and sampled ground shadows`() {
        mvc().perform(request(",\"departureAt\":\"2026-10-28T12:00:00+09:00\",\"predictionDataVersion\":\"model-fixture\",\"cellSizeMeters\":2"))
            .andExpect(status().isOk).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.evaluatedAt").value("2026-10-28T03:00:00Z"))
            .andExpect(jsonPath("$.predictionDataVersion").value("model-fixture"))
            .andExpect(jsonPath("$.quality").value("EXPERIMENTAL_PARTIAL_MODEL"))
            .andExpect(jsonPath("$.physicalShadeCoverage").isEmpty)
            .andExpect(jsonPath("$.attribution").value("synthetic fixture"))
            .andExpect(jsonPath("$.buildings.type").value("FeatureCollection"))
            .andExpect(jsonPath("$.buildings.features[0].id").value("synthetic-building"))
            .andExpect(jsonPath("$.buildings.features[0].geometry.type").value("MultiPolygon"))
            .andExpect(jsonPath("$.buildings.features[0].geometry.coordinates[0][0][0][0]").value(fixture.coordinate(5.0,-20.0).longitude))
            .andExpect(jsonPath("$.buildings.features[0].properties.modelHeightMeters").value(20.0))
            .andExpect(jsonPath("$.buildings.features[0].properties.geometryStatus").value("AVAILABLE"))
            .andExpect(jsonPath("$.buildings.features[0].properties.heightSource").value("VWORLD_MODEL_ATTRIBUTE"))
            .andExpect(jsonPath("$.buildings.features[0].properties.baseMethod").value("DEM_AT_MODEL_INTERIOR_POINT"))
            .andExpect(jsonPath("$.shadows.type").value("FeatureCollection"))
            .andExpect(jsonPath("$.shadows.features[0].geometry.type").value("Polygon"))
            .andExpect(jsonPath("$.shadows.features[0].properties.state").value("MODEL_BASED_SHADE"))
            .andExpect(jsonPath("$.grid.sampling").value("CELL_CENTER"))
            .andExpect(jsonPath("$.grid.rowOrder").value("SOUTH_TO_NORTH"))
            .andExpect(jsonPath("$.solarReference.longitude").value(fixture.center.longitude))
            .andExpect(jsonPath("$.grid.targetCellSizeMeters").value(2.0))
    }
    @Test fun `unrenderable source footprints have null geometry and explicit quality metadata`() {
        invalidFootprint=true
        mvc().perform(request()).andExpect(status().isOk)
            .andExpect(jsonPath("$.unrenderableBuildingModelCount").value(1))
            .andExpect(jsonPath("$.buildings.features[0].id").value("degenerate"))
            .andExpect(jsonPath("$.buildings.features[0].geometry").isEmpty)
            .andExpect(jsonPath("$.buildings.features[0].properties.geometryStatus").value("UNSUPPORTED_MODEL_FOOTPRINT"))
            .andExpect(jsonPath("$.buildings.features[0].properties.modelHeightMeters").value(20.0))
    }
    @Test fun `malformed absent inverted and excessively precise input produces common JSON errors`() {
        val mvc=mvc()
        mvc.perform(request(b="""{"west":127.0,"south":37.0,"east":126.0,"north":38.0}"""))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("INVALID_MAP_QUERY"))
            .andExpect(jsonPath("$.requestId").isString).andExpect(header().exists("X-Request-Id"))
        mvc.perform(request(b="""{"west":127.0,"south":37.0,"east":127.01}"""))
            .andExpect(status().isBadRequest)
        mvc.perform(request(",\"cellSizeMeters\":0"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("INVALID_MAP_QUERY"))
        mvc.perform(request(",\"departureAt\":\"2026-10-28T12:00:00\""))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
        mvc.perform(post("/api/v1/routes/predictions/map").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest)
    }
    @Test fun `version conflict outside support night and missing data retain distinct HTTP codes`() {
        val mvc=mvc()
        mvc.perform(request(",\"predictionDataVersion\":\"old\""))
            .andExpect(status().isConflict).andExpect(jsonPath("$.code").value("PREDICTION_VERSION_MISMATCH"))
        mvc.perform(request(b="""{"west":127.0,"south":37.5,"east":127.001,"north":37.501}"""))
            .andExpect(status().`is`(422)).andExpect(jsonPath("$.code").value("OUTSIDE_SUPPORTED_AREA"))
        mvc.perform(request(",\"departureAt\":\"2026-10-28T00:00:00+09:00\""))
            .andExpect(status().`is`(422)).andExpect(jsonPath("$.code").value("SHADE_TIME_UNSUPPORTED"))
        enabled=false
        mvc.perform(request()).andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.code").value("PREDICTION_DATA_UNAVAILABLE"))
    }
    @Test fun `render budget failures return an error instead of partial GeoJSON`() {
        failure=RouteFailureReason.MAP_DATA_LIMIT_EXCEEDED
        mvc().perform(request()).andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.code").value("MAP_DATA_LIMIT_EXCEEDED"))
            .andExpect(jsonPath("$.buildings").doesNotExist())
    }
    @Test fun `rate and concurrency rejections include retry headers and request IDs`() {
        val admission=RouteSearchAdmission(burstCapacity=1,nanoTime={ 0L })
        val mvc=mvc(admission)
        mvc.perform(request()).andExpect(status().isOk)
        mvc.perform(request()).andExpect(status().isTooManyRequests)
            .andExpect(jsonPath("$.code").value("TOO_MANY_REQUESTS"))
            .andExpect(jsonPath("$.requestId").isString).andExpect(header().string("Retry-After","1"))
            .andExpect(header().string("Cache-Control","no-store"))
        val busy=RouteSearchAdmission(maxConcurrentSearches=1)
        busy.execute {
            mvc(busy).perform(request()).andExpect(status().isServiceUnavailable)
                .andExpect(jsonPath("$.code").value("ROUTE_SEARCH_BUSY"))
                .andExpect(header().string("Retry-After","1"))
        }
    }
}
