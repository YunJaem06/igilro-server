package com.igilro.server.route.domain.prediction

import org.junit.jupiter.api.Test
import kotlin.test.*

class ModelFootprintValidationTest {
    @Test fun `microscopic backtracking in emitted WGS84 rings is still a crossing`() {
        val points=listOf(
            127.0462609649573 to 37.54702134694223, 127.04629937196052 to 37.54709494390498,
            127.04617171184312 to 37.54713462307003, 127.04629937196674 to 37.54709494390559,
            127.04589535214365 to 37.547220520241844, 127.04586068251847 to 37.54715025539211,
            127.0462609649573 to 37.54702134694223,
        ).map { (longitude,latitude) -> Point2((longitude-127.046)*88000,(latitude-37.547)*111000) }
        assertFalse(ModelFootprintValidation.renderable(listOf(listOf(points))))
    }
    private val fixture=ModelMapTestScene()
    private fun ring(w: Double,s: Double,e: Double,n: Double)=fixture.ring(w,s,e,n)
    @Test fun `valid islands courtyard holes and an island inside a hole remain renderable`() {
        val courtyard=listOf(ring(0.0,0.0,20.0,20.0),ring(3.0,3.0,17.0,17.0))
        assertTrue(ModelFootprintValidation.renderable(listOf(courtyard)))
        assertTrue(ModelFootprintValidation.renderable(listOf(courtyard,listOf(ring(5.0,5.0,10.0,10.0)))))
        assertTrue(ModelFootprintValidation.renderable(listOf(listOf(ring(0.0,0.0,1.0,1.0)),listOf(ring(2.0,0.0,3.0,1.0)))))
    }
    @Test fun `degenerate duplicate and crossing rings never become invalid GeoJSON`() {
        val invalid=listOf(
            listOf(Point2(0.0,0.0),Point2(1.0,0.0),Point2(2.0,0.0),Point2(0.0,0.0)),
            listOf(Point2(0.0,0.0),Point2(1.0,0.0),Point2(1.0,0.0),Point2(0.0,1.0),Point2(0.0,0.0)),
            listOf(Point2(0.0,0.0),Point2(4.0,3.0),Point2(0.0,3.0),Point2(2.0,0.0),Point2(0.0,0.0)),
        )
        invalid.forEach { assertFalse(ModelFootprintValidation.renderable(listOf(listOf(it)))) }
    }
    @Test fun `outside nested touching holes and overlapping polygon members are rejected conservatively`() {
        val outer=ring(0.0,0.0,10.0,10.0)
        val bad=listOf(
            listOf(outer,ring(11.0,1.0,12.0,2.0)),
            listOf(outer,ring(1.0,1.0,9.0,9.0),ring(2.0,2.0,3.0,3.0)),
            listOf(outer,ring(0.0,1.0,3.0,3.0)),
        )
        bad.forEach { assertFalse(ModelFootprintValidation.renderable(listOf(it))) }
        assertFalse(ModelFootprintValidation.renderable(listOf(listOf(outer),listOf(ring(5.0,5.0,15.0,15.0)))))
        assertFalse(ModelFootprintValidation.renderable(listOf(listOf(outer),listOf(ring(10.0,10.0,15.0,15.0)))))
    }
}
