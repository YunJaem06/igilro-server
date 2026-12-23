package com.igilro.server.route.infrastructure.prediction

import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.prediction.MapGrid
import com.igilro.server.route.domain.shade.SolarPosition
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class RegionalModelPredictionSourceTest {
    @TempDir lateinit var folder: Path
    private val a=Coordinate(127.0374,37.5483)
    private val b=Coordinate(127.0574,37.5483)
    @Test fun `concurrent first requests load one shared immutable snapshot`() {
        val files=PredictionRegionFiles(folder)
        val loads=AtomicInteger()
        val source=RegionalModelPredictionSource(files.catalog(listOf(files.scene("alpha"))),1) {
            loads.incrementAndGet();FileModelPredictionSource(it)
        }
        val pool=Executors.newFixedThreadPool(2);val ready=CountDownLatch(2);val start=CountDownLatch(1)
        try {
            val futures=(1..2).map { pool.submit<com.igilro.server.route.domain.prediction.PredictionSceneInfo> {
                ready.countDown();check(start.await(5,TimeUnit.SECONDS));source.resolve(listOf(a))
            } }
            assertTrue(ready.await(5,TimeUnit.SECONDS));start.countDown()
            assertSame(futures[0].get(10,TimeUnit.SECONDS),futures[1].get(10,TimeUnit.SECONDS))
            assertEquals(1,loads.get())
        } finally { start.countDown();pool.shutdownNow() }
    }
    @Test fun `catalog discovery is lazy and point selection uses a bounded LRU with snapshot identity`() {
        val files=PredictionRegionFiles(folder);val alpha=files.scene("alpha");val beta=files.scene("beta",b.longitude)
        var loads=0
        val source=RegionalModelPredictionSource(files.catalog(listOf(alpha,beta)),1) { file -> loads++;FileModelPredictionSource(file) }
        assertEquals(listOf("alpha","beta"),source.regions().map { it.areaId });assertEquals(0,loads)
        val first=source.resolve(listOf(a));assertEquals("alpha",first.graph.areaId)
        assertEquals(first,source.current());assertEquals(1,loads)
        assertEquals("beta",source.resolve(listOf(b)).graph.areaId);assertEquals(2,loads)
        assertEquals(first.dataVersion,source.resolve(listOf(a)).dataVersion);assertEquals(3,loads)
        val prediction=source.measure(first,listOf(listOf(a,Coordinate(a.longitude+.0002,37.5484))),a,SolarPosition(45.0,90.0))
        assertEquals(1,prediction.size)
        assertEquals(RouteFailureReason.PREDICTION_VERSION_MISMATCH,assertFailsWith<RouteFailure> {
            source.map(first.copy(dataVersion="old"),MapGrid.create(Bounds(127.0374,37.5482,127.0375,37.5483)),a,SolarPosition(45.0,90.0))
        }.reason)
    }
    @Test fun `unknown regions and cross-region endpoints fail without fabricated joins`() {
        val files=PredictionRegionFiles(folder)
        val source=RegionalModelPredictionSource(files.catalog(listOf(files.scene("alpha"),files.scene("beta",b.longitude))))
        assertEquals(RouteFailureReason.OUTSIDE_SUPPORTED_AREA,assertFailsWith<RouteFailure> { source.resolve(listOf(a,b)) }.reason)
        assertEquals(RouteFailureReason.OUTSIDE_SUPPORTED_AREA,assertFailsWith<RouteFailure> { source.resolve(listOf(b),"alpha") }.reason)
        assertEquals(RouteFailureReason.PREDICTION_REGION_NOT_FOUND,assertFailsWith<RouteFailure> { source.resolve(emptyList(),"missing") }.reason)
    }
    @Test fun `overlapping regions prefer default and explicit selection can pin the other dataset`() {
        val files=PredictionRegionFiles(folder)
        val source=RegionalModelPredictionSource(files.catalog(listOf(files.scene("alpha"),files.scene("beta"))))
        assertEquals("alpha",source.resolve(listOf(a)).graph.areaId)
        assertEquals("beta",source.resolve(listOf(a),"beta").graph.areaId)
    }
    @Test fun `file tampering after catalog validation and metadata mismatch never become partial successes`() {
        val files=PredictionRegionFiles(folder);val alpha=files.scene("alpha")
        val catalog=files.catalog(listOf(alpha))
        val source=RegionalModelPredictionSource(catalog)
        Files.writeString(alpha,Files.readString(alpha)+" ")
        assertEquals(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE,assertFailsWith<RouteFailure> { source.current() }.reason)
        assertFailsWith<IllegalArgumentException> { RegionalModelPredictionSource(catalog) }
        val valid=files.scene("alpha")
        val wrong=files.catalog(listOf(valid)) { list -> list.map { it+("name" to "wrong-name") } }
        assertEquals(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE,assertFailsWith<RouteFailure> { RegionalModelPredictionSource(wrong).current() }.reason)
    }
    @Test fun `escaping paths duplicate IDs absent defaults and excessive cache sizes are rejected`() {
        val files=PredictionRegionFiles(folder);val alpha=files.scene("alpha")
        assertFailsWith<IllegalArgumentException> { RegionalModelPredictionSource(files.catalog(listOf(alpha)) { list -> list.map { it+("sceneFile" to "../outside.json") } }) }
        assertFailsWith<IllegalArgumentException> { RegionalModelPredictionSource(files.catalog(listOf(alpha,alpha))) }
        assertFailsWith<IllegalArgumentException> { RegionalModelPredictionSource(files.catalog(listOf(alpha),"missing")) }
        assertFailsWith<IllegalArgumentException> { RegionalModelPredictionSource(files.catalog(listOf(alpha)),5) }
        assertFailsWith<IllegalArgumentException> { ConfiguredModelPredictionSource(alpha,files.catalog(listOf(alpha)),2) }
    }
    @Test fun `connected region schema explicitly enables wider bounds while old pilot budgets remain intact`() {
        val files=PredictionRegionFiles(folder)
        val wide=files.scene("regional",schema=3,west=127.0305,east=127.0665)
        assertEquals(.036,FileModelPredictionSource(wide).current()!!.graph.bounds.east-127.0305,.000001)
        val old=files.scene("pilot",schema=2,west=127.0305,east=127.0665)
        assertFailsWith<IllegalArgumentException> { FileModelPredictionSource(old) }
    }
    @Test fun `malformed or unreadable scene loading returns a data availability error`() {
        val files=PredictionRegionFiles(folder);val alpha=files.scene("alpha")
        val source=RegionalModelPredictionSource(files.catalog(listOf(alpha)),1) { throw IllegalStateException("malformed scene") }
        assertEquals(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE,assertFailsWith<RouteFailure> { source.current() }.reason)
    }
}
