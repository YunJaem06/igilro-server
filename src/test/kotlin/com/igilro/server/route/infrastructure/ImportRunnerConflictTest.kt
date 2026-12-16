package com.igilro.server.route.infrastructure

import com.igilro.server.route.application.ImportBuildingShadeUseCase
import com.igilro.server.route.application.ImportWalkingGraphUseCase
import com.igilro.server.route.domain.Bounds
import com.igilro.server.route.domain.GraphImportSummary
import com.igilro.server.route.domain.shade.BuildingShadeImportSummary
import com.igilro.server.route.infrastructure.data.*
import com.igilro.server.route.infrastructure.osm.OsmGraphImportRunner
import com.igilro.server.route.infrastructure.osm.OsmGraphReader
import com.igilro.server.route.infrastructure.shade.BuildingShadeImportRunner
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.mock.env.MockEnvironment
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class ImportRunnerConflictTest {
    @TempDir lateinit var directory: Path
    private val bounds = Bounds(127.02, 37.53, 127.05, 37.56)
    private val source = "https://example.com/public.osm"
    private val writes = mutableListOf<String>()
    private lateinit var graphFile: Path
    private lateinit var buildingFile: Path
    private lateinit var prepared: PreparedRouteData

    @BeforeEach
    fun fixtures() {
        graphFile = directory.resolve("walking.osm")
        buildingFile = directory.resolve("buildings.geojson")
        javaClass.getResourceAsStream("/osm/walking-network.osm")!!.use { Files.copy(it, graphFile) }
        javaClass.getResourceAsStream("/shade/buildings.geojson")!!.use { Files.copy(it, buildingFile) }
        val graph = OsmGraphReader().read(graphFile, "fixture", "Fixture", bounds, source)
        prepared = PreparedRouteData(directory, RouteDataManifest(emptyMap(),
            RouteDataGraph(graph.areaId, graph.areaName, bounds, source, graph.dataVersion)))
    }

    private fun environment(vararg modes: String) = MockEnvironment()
        .withProperty("spring.main.web-application-type", "none").apply {
            if ("graph" in modes) setProperty("igilro.graph-import.file", graphFile.toString())
            if ("building" in modes) setProperty("igilro.building-import.file", buildingFile.toString())
            if ("pinned" in modes) setProperty("igilro.route-data.import-graph", "true")
        }

    private fun runners(environment: MockEnvironment, missingFiles: Boolean = false): Map<String, ApplicationRunner> {
        val walking = ImportWalkingGraphUseCase { graph, policy ->
            writes.add("walking:$policy")
            GraphImportSummary(graph.dataVersion, graph.nodes.size, graph.edges.size, false)
        }
        val buildings = ImportBuildingShadeUseCase { dataset ->
            writes.add("building")
            BuildingShadeImportSummary(dataset.dataVersion, dataset.buildings.size,
                dataset.buildings.count { it.heightMeters != null }, false)
        }
        return mapOf(
            "graph" to OsmGraphImportRunner(walking,
                (if (missingFiles) directory.resolve("missing.osm") else graphFile).toString(),
                "fixture", "Fixture", bounds.west, bounds.south, bounds.east, bounds.north, source, environment),
            "building" to BuildingShadeImportRunner(buildings,
                (if (missingFiles) directory.resolve("missing.geojson") else buildingFile).toString(), environment),
            "pinned" to RouteDataImportRunner(if (missingFiles) RouteDataFiles() else RouteDataFiles(prepared), walking, environment),
        )
    }

    private fun <T> permutations(values: List<T>): List<List<T>> =
        if (values.isEmpty()) listOf(emptyList())
        else values.flatMap { first -> permutations(values - first).map { listOf(first) + it } }

    @Test
    fun `conflicting imports reject before any repository write in every runner order`() {
        val combinations = listOf(listOf("graph", "building"), listOf("graph", "pinned"),
            listOf("building", "pinned"), listOf("graph", "building", "pinned"))
        for (modes in combinations) {
            val active = runners(environment(*modes.toTypedArray()))
            for (order in permutations(modes)) {
                writes.clear()
                assertFailsWith<IllegalArgumentException>("Expected rejection for $order") {
                    order.forEach { active.getValue(it).run(DefaultApplicationArguments()) }
                }
                assertTrue(writes.isEmpty(), "Conflicting $order must not change either repository: $writes")
            }
        }
    }

    @Test
    fun `every runner rejects conflicting options before opening a file or requiring a snapshot`() {
        val active = runners(environment("graph", "building", "pinned"), missingFiles = true)
        for ((mode, runner) in active) {
            val failure = assertFailsWith<IllegalArgumentException>(mode) { runner.run(DefaultApplicationArguments()) }
            assertEquals("Run graph, building and pinned route data imports separately", failure.message, mode)
        }
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `each valid standalone import still writes once with its original import policy`() {
        for ((mode, expected) in mapOf("graph" to "walking:REPLACE_ALLOWED", "building" to "building",
            "pinned" to "walking:INITIALIZE_OR_REUSE")) {
            writes.clear()
            runners(environment(mode)).getValue(mode).run(DefaultApplicationArguments())
            assertEquals(listOf(expected), writes, mode)
        }
    }

    @Test
    fun `disabled pinned initialization does not block either standalone local import`() {
        for ((mode, expected) in mapOf("graph" to "walking:REPLACE_ALLOWED", "building" to "building")) {
            writes.clear()
            val env = environment(mode).withProperty("igilro.route-data.import-graph", "false")
            runners(env).getValue(mode).run(DefaultApplicationArguments())
            assertEquals(listOf(expected), writes, mode)
        }
    }
}
