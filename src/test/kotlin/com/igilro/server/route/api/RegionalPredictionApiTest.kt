package com.igilro.server.route.api

import com.igilro.server.route.application.*
import com.igilro.server.route.infrastructure.prediction.PredictionRegionFiles
import com.igilro.server.route.infrastructure.prediction.RegionalModelPredictionSource
import com.igilro.server.shared.api.RequestIdFilter
import com.igilro.server.shared.api.error.GlobalExceptionHandler
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import java.nio.file.Path
import java.time.*

class RegionalPredictionApiTest {
    @TempDir lateinit var folder: Path
    private val clock=Clock.fixed(Instant.parse("2026-10-28T03:00:00Z"),ZoneOffset.UTC)
    private fun mvc(): org.springframework.test.web.servlet.MockMvc {
        val files=PredictionRegionFiles(folder)
        val source=RegionalModelPredictionSource(files.catalog(listOf(files.scene("alpha"),files.scene("beta",127.0574))))
        val admission=RouteSearchAdmission(100,100,2)
        return MockMvcBuilders.standaloneSetup(ModelPredictionController(SearchModelPredictionUseCase(source,clock,admission)),
            ModelMapController(GetModelMapUseCase(source,clock,admission)))
            .setControllerAdvice(RouteExceptionHandler(clock),GlobalExceptionHandler(clock))
            .addFilters<StandaloneMockMvcBuilder>(RequestIdFilter()).build()
    }
    private fun search(origin: Double=127.0574,destination: Double=127.0576)=post("/api/v1/routes/predictions/search")
        .contentType(MediaType.APPLICATION_JSON).content("""{"origin":{"longitude":$origin,"latitude":37.5483},"destination":{"longitude":$destination,"latitude":37.5484}}""")
    @Test fun `regions discovery and selected coverage keep the old default coverage contract`() {
        val mvc=mvc()
        mvc.perform(get("/api/v1/routes/predictions/regions")).andExpect(status().isOk)
            .andExpect(jsonPath("$.defaultRegionId").value("alpha"))
            .andExpect(jsonPath("$.regions[1].areaId").value("beta"))
            .andExpect(jsonPath("$.regions[1].predictionDataVersion").isString)
        mvc.perform(get("/api/v1/routes/predictions/coverage")).andExpect(status().isOk)
            .andExpect(jsonPath("$.areaId").value("alpha"))
        mvc.perform(get("/api/v1/routes/predictions/coverage").param("areaId","beta")).andExpect(status().isOk)
            .andExpect(jsonPath("$.areaId").value("beta"))
            .andExpect(jsonPath("$.walkingNetwork.type").value("MultiLineString"))
    }
    @Test fun `search and map automatically select a second region and return the selected area ID`() {
        val mvc=mvc()
        mvc.perform(search()).andExpect(status().isOk)
            .andExpect(jsonPath("$.areaId").value("beta"))
            .andExpect(jsonPath("$.routes[0].guidance.status").value("AVAILABLE"))
            .andExpect(jsonPath("$.routes[0].shadeSegments[0].geometry.type").value("LineString"))
        mvc.perform(post("/api/v1/routes/predictions/map").param("areaId","beta").contentType(MediaType.APPLICATION_JSON)
            .content("""{"bounds":{"west":127.0574,"south":37.5482,"east":127.0575,"north":37.5483}}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.areaId").value("beta"))
            .andExpect(jsonPath("$.buildings.type").value("FeatureCollection"))
    }
    @Test fun `unknown regions and endpoints spanning independent datasets have explicit errors`() {
        val mvc=mvc()
        mvc.perform(search().param("areaId","missing")).andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("PREDICTION_REGION_NOT_FOUND"))
            .andExpect(jsonPath("$.requestId").isString)
        mvc.perform(search(127.0374,127.0576)).andExpect(status().`is`(422))
            .andExpect(jsonPath("$.code").value("OUTSIDE_SUPPORTED_AREA"))
        mvc.perform(search().param("areaId","alpha")).andExpect(status().`is`(422))
            .andExpect(jsonPath("$.code").value("OUTSIDE_SUPPORTED_AREA"))
    }
}
