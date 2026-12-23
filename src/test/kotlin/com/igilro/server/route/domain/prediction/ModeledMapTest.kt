package com.igilro.server.route.domain.prediction

import com.igilro.server.route.domain.*
import com.igilro.server.route.domain.shade.SolarPosition
import org.junit.jupiter.api.Test
import kotlin.test.*

class ModeledMapTest {
    private val fixture=ModelMapTestScene()
    private val eastSun=SolarPosition(45.0,90.0)

    @Test fun `offscreen caster shades ground with the same DEM and ray test as a route`() {
        val scene=fixture.scene(); val grid=MapGrid.create(fixture.bounds(),2.0)
        val result=scene.map(grid,fixture.center,eastSun)
        assertTrue(result.buildings.isEmpty()) // Its shadow enters from outside the viewport.
        assertEquals(grid.rows*grid.columns,result.shadedCellCount)
        assertEquals(0,result.buildingCellCount)
        assertEquals(grid.rows,result.shadowRuns.size)
        result.shadowRuns.forEach { run ->
            assertEquals(run.ring.first(),run.ring.last()); assertEquals(5,run.ring.size)
            assertTrue(run.ring.all(grid.bounds::contains))
            for (column in run.fromColumn until run.toColumnExclusive) {
                val c=grid.coordinate(column+.5,run.row+.5)
                val path=listOf(fixture.coordinate((c.longitude-fixture.center.longitude)*88000-.01,(c.latitude-fixture.center.latitude)*111000),
                    fixture.coordinate((c.longitude-fixture.center.longitude)*88000+.01,(c.latitude-fixture.center.latitude)*111000))
                assertEquals(1.0,scene.measure(listOf(path),fixture.center,eastSun,"fixture","synthetic").single().evaluation.ratio)
            }
        }
    }
    @Test fun `raised DEM receivers and opposite solar direction do not inherit flat-ground shadows`() {
        val grid=MapGrid.create(fixture.bounds(),2.0)
        assertEquals(0,fixture.scene(elevation=35.0).map(grid,fixture.center,eastSun).shadedCellCount)
        assertEquals(0,fixture.scene().map(grid,fixture.center,SolarPosition(45.0,270.0)).shadedCellCount)
    }
    @Test fun `building holes survive WGS84 output and courtyard ground remains separate from building cells`() {
        val outer=fixture.ring(-8.0,-8.0,8.0,8.0).reversed()
        val hole=fixture.ring(-3.0,-3.0,3.0,3.0)
        val building=ScenePrism("courtyard",20.0,10.0,listOf(listOf(outer,hole)))
        val result=fixture.scene(listOf(building)).map(MapGrid.create(fixture.bounds(-10.0,-10.0,10.0,10.0),2.0),fixture.center,SolarPosition(90.0,180.0))
        val rings=result.buildings.single().polygons.single()
        assertEquals(2,rings.size); assertTrue(result.buildingCellCount>0)
        assertTrue(result.buildingCellCount < result.grid.rows*result.grid.columns)
        assertEquals(0,result.shadedCellCount)
        fun area(ring: List<Coordinate>): Double {
            val o=ring.first()
            return ring.zipWithNext().sumOf { (a,b) -> (a.longitude-o.longitude)*(b.latitude-o.latitude)-(b.longitude-o.longitude)*(a.latitude-o.latitude) }
        }
        assertTrue(area(rings[0])>0); assertTrue(area(rings[1])<0)
        assertEquals(20.0,result.buildings.single().modelHeightMeters)
        assertEquals(10.0,result.buildings.single().baseElevationMeters)
    }
    @Test fun `automatic resolution covers the full pilot while explicit excessive precision fails early`() {
        val bounds=Bounds(127.0305,37.5385,127.0465,37.5515)
        val grid=MapGrid.create(bounds)
        assertTrue(grid.columns*grid.rows<=MapGrid.MAX_CELLS)
        assertTrue(grid.targetCellSizeMeters>2.0)
        assertEquals(Coordinate(bounds.west,bounds.south),grid.coordinate(0.0,0.0))
        assertEquals(Coordinate(bounds.east,bounds.north),grid.coordinate(grid.columns.toDouble(),grid.rows.toDouble()))
        listOf(0.0,Double.NaN,Double.POSITIVE_INFINITY,51.0,1.0).forEach { size ->
            assertEquals(RouteFailureReason.INVALID_MAP_QUERY,assertFailsWith<RouteFailure> { MapGrid.create(bounds,size) }.reason)
        }
    }
    @Test fun `zero-length edges are removed only from the display geometry without changing its shape`() {
        val ring=fixture.ring(-8.0,-8.0,8.0,8.0)
        val duplicate=listOf(ring[0],ring[1],ring[1],ring[2],ring[3],ring[4],ring[4])
        val building=ScenePrism("duplicates",20.0,10.0,listOf(listOf(duplicate)))
        val result=fixture.scene(listOf(building)).map(MapGrid.create(fixture.bounds(-10.0,-10.0,10.0,10.0)),fixture.center,eastSun)
        assertTrue(result.buildings.single().footprintRenderable)
        assertEquals(5,result.buildings.single().polygons.single().single().size)
        assertEquals(7,building.polygons.single().single().size)
    }
    @Test fun `missing DEM fails instead of returning invented sunlight or an empty success`() {
        val grid=MapGrid.create(Bounds(127.042,37.553,127.0421,37.5531),20.0)
        assertEquals(RouteFailureReason.PREDICTION_DATA_UNAVAILABLE,assertFailsWith<RouteFailure> {
            fixture.scene().map(grid,fixture.center,eastSun)
        }.reason)
    }
    @Test fun `bounded renderer rejects expired work and excessive building output without partial results`() {
        val grid=MapGrid.create(fixture.bounds(),2.0)
        var now=0L
        val renderer=ModelMapRenderer(fixture.projection,emptyList(),{ false },{ _,_ -> now=4_000_000_000; true },{ now })
        assertEquals(RouteFailureReason.MAP_DATA_LIMIT_EXCEEDED,assertFailsWith<RouteFailure> { renderer.render(grid) }.reason)
        val building=MapBuilding("large",20.0,10.0,listOf(listOf(List(250_001) { fixture.coordinate(-5.0,0.0) })))
        val oversized=ModelMapRenderer(fixture.projection,listOf(building),{ false },{ _,_ -> false })
        assertEquals(RouteFailureReason.MAP_DATA_LIMIT_EXCEEDED,assertFailsWith<RouteFailure> { oversized.render(grid) }.reason)
    }
}
