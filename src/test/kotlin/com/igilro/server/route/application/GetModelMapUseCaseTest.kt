package com.igilro.server.route.application

import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.prediction.*
import com.igilro.server.route.domain.shade.SolarPosition
import org.junit.jupiter.api.Test
import java.time.*
import kotlin.test.*

class GetModelMapUseCaseTest {
    private val fixture=ModelMapTestScene()
    private val info=fixture.info()
    private val clock=Clock.fixed(Instant.parse("2026-10-28T03:00:00Z"),ZoneOffset.UTC)
    private var enabled=true
    private var calls=0
    private var failure: RuntimeException?=null
    private val source=object : ModelMapSource {
        override fun current()=if(enabled) info else null
        override fun map(info: PredictionSceneInfo,grid: MapGrid,center: Coordinate,sun: SolarPosition): ModeledMap {
            calls++; failure?.let { throw it }
            return fixture.scene().map(grid,center,sun)
        }
    }
    private fun useCase(admission: RouteSearchAdmission=RouteSearchAdmission())=GetModelMapUseCase(source,clock,admission)
    private fun reason(expected: RouteFailureReason,block: () -> Unit) = assertEquals(expected,assertFailsWith<RouteFailure>(block=block).reason)

    @Test fun `defaults use the clock and viewport centre with the loaded snapshot`() {
        val query=ModelMapQuery(fixture.bounds())
        val result=useCase().execute(query)
        assertEquals(clock.instant(),result.evaluatedAt)
        assertEquals(fixture.coordinate(-5.0,0.0),result.solarReference)
        assertEquals(info,result.info); assertEquals(1,calls)
    }
    @Test fun `route time version and solar reference are reused even outside the viewport`() {
        val reference=fixture.coordinate(20.0,20.0)
        val at=OffsetDateTime.parse("2026-10-28T11:00:00+09:00").toInstant()
        val result=useCase().execute(ModelMapQuery(fixture.bounds(),at,2.0,info.dataVersion,reference))
        assertEquals(at,result.evaluatedAt); assertEquals(reference,result.solarReference)
        assertEquals(2.0,result.map.grid.targetCellSizeMeters)
    }
    @Test fun `missing snapshots stale versions night and outside support have distinct failures before rendering`() {
        val useCase=useCase(); val query=ModelMapQuery(fixture.bounds())
        enabled=false; reason(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE) { useCase.execute(query) }; enabled=true
        reason(RouteFailureReason.PREDICTION_VERSION_MISMATCH) { useCase.execute(query.copy(predictionDataVersion="old-version")) }
        reason(RouteFailureReason.SHADE_TIME_UNSUPPORTED) { useCase.execute(query.copy(departureAt=Instant.parse("2026-10-27T15:00:00Z"))) }
        reason(RouteFailureReason.OUTSIDE_SUPPORTED_AREA) { useCase.execute(query.copy(bounds=fixture.bounds(-45.0))) }
        assertEquals(0,calls)
        reason(RouteFailureReason.OUTSIDE_SUPPORTED_AREA) { useCase().execute(query.copy(solarReference=fixture.coordinate(100.0,0.0))) }
    }
    @Test fun `invalid precision and version input do not spend the shared admission budget`() {
        val admission=RouteSearchAdmission(burstCapacity=1,nanoTime={ 0L })
        val useCase=useCase(admission); val query=ModelMapQuery(fixture.bounds())
        reason(RouteFailureReason.INVALID_MAP_QUERY) { useCase.execute(query.copy(cellSizeMeters=Double.NaN)) }
        reason(RouteFailureReason.INVALID_MAP_QUERY) { useCase.execute(query.copy(predictionDataVersion=" ")) }
        reason(RouteFailureReason.INVALID_MAP_QUERY) { useCase.execute(query.copy(predictionDataVersion="x".repeat(101))) }
        assertEquals(1,useCase.execute(query).info.buildingCount)
        assertEquals(RouteSearchRejectionReason.RATE_LIMITED,assertFailsWith<RouteSearchRejected> { useCase.execute(query) }.reason)
        assertEquals(1,calls)
    }
    @Test fun `map rendering shares the search concurrency limit and releases its slot after errors`() {
        val admission=RouteSearchAdmission(maxConcurrentSearches=1,nanoTime={ 0L })
        val useCase=useCase(admission); val query=ModelMapQuery(fixture.bounds())
        admission.execute {
            assertEquals(RouteSearchRejectionReason.BUSY,assertFailsWith<RouteSearchRejected> { useCase.execute(query) }.reason)
        }
        assertEquals(0,calls)
        failure=RouteFailure(RouteFailureReason.MAP_DATA_LIMIT_EXCEEDED)
        reason(RouteFailureReason.MAP_DATA_LIMIT_EXCEEDED) { useCase.execute(query) }
        failure=null
        assertEquals(info,useCase.execute(query).info)
        assertEquals(2,calls)
    }
}
