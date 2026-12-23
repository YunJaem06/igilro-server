package com.igilro.server.route.domain.prediction

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Conservative map-display validation in a local metre plane. Never repairs or invents a model footprint. */
internal object ModelFootprintValidation {
    private const val EPSILON = 1e-8
    private const val MAX_RING_POINTS = 2048

    fun renderable(polygons: List<List<List<Point2>>>, checkBudget: () -> Unit = {}): Boolean {
        if (polygons.isEmpty() || polygons.any { polygon ->
            checkBudget()
            polygon.isEmpty() || polygon.any { !simpleRing(it,checkBudget) } ||
                polygon.drop(1).any { hole -> ringsTouch(polygon.first(),hole) || !inside(hole.first(),polygon.first()) } ||
                polygon.drop(1).withIndex().any { (i,hole) -> polygon.drop(i+2).any { other ->
                    ringsTouch(hole,other) || inside(hole.first(),other) || inside(other.first(),hole)
                } }
        }) return false
        // Reject even point-touching members conservatively; separate islands inside a hole are allowed.
        return polygons.withIndex().none { (i,polygon) -> polygons.drop(i+1).any { other ->
            polygon.any { a -> other.any { b -> ringsTouch(a,b) } } ||
                contains(polygon.first().first(),other) || contains(other.first().first(),polygon)
        } }
    }

    private fun simpleRing(ring: List<Point2>,checkBudget: () -> Unit): Boolean {
        if (ring.size !in 4..MAX_RING_POINTS || ring.first()!=ring.last() || ring.zipWithNext().any { (a,b) -> a==b }) return false
        val origin=ring.first()
        val area=ring.zipWithNext().sumOf { (a,b) -> cross(origin,a,b) }
        if (abs(area)<1e-6) return false
        for (i in 0 until ring.lastIndex) {
            if (i%32==0) checkBudget()
            for (j in i+1 until ring.lastIndex) {
                if (j==i+1 || (i==0 && j==ring.lastIndex-1)) continue
                if (touch(ring[i],ring[i+1],ring[j],ring[j+1])) return false
            }
        }
        return true
    }
    private fun ringsTouch(a: List<Point2>,b: List<Point2>): Boolean {
        if (a.maxOf { it.x } < b.minOf { it.x } || a.minOf { it.x } > b.maxOf { it.x } ||
            a.maxOf { it.y } < b.minOf { it.y } || a.minOf { it.y } > b.maxOf { it.y }) return false
        return (0 until a.lastIndex).any { i -> (0 until b.lastIndex).any { j -> touch(a[i],a[i+1],b[j],b[j+1]) } }
    }
    private fun cross(a: Point2,b: Point2,c: Point2)=(b.x-a.x)*(c.y-a.y)-(b.y-a.y)*(c.x-a.x)
    private fun touch(a: Point2,b: Point2,c: Point2,d: Point2): Boolean {
        if (max(a.x,b.x)<min(c.x,d.x) || max(c.x,d.x)<min(a.x,b.x) ||
            max(a.y,b.y)<min(c.y,d.y) || max(c.y,d.y)<min(a.y,b.y)) return false
        val x=cross(a,b,c); val y=cross(a,b,d); val z=cross(c,d,a); val w=cross(c,d,b)
        fun straddles(p: Double,q: Double)=(p<=EPSILON && q>=-EPSILON) || (q<=EPSILON && p>=-EPSILON)
        return straddles(x,y) && straddles(z,w)
    }
    private fun inside(p: Point2,ring: List<Point2>): Boolean {
        var result=false
        for (i in 0 until ring.lastIndex) {
            val a=ring[i]; val b=ring[i+1]
            if ((a.y>p.y)!=(b.y>p.y) && p.x<(b.x-a.x)*(p.y-a.y)/(b.y-a.y)+a.x) result=!result
        }
        return result
    }
    private fun contains(p: Point2,polygon: List<List<Point2>>) = inside(p,polygon.first()) && polygon.drop(1).none { inside(p,it) }
}
