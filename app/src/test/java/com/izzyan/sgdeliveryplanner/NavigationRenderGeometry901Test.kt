package com.izzyan.sgdeliveryplanner

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class NavigationRenderGeometry901Test {
    private fun p(x:Double,y:Double)=GpsPoint(1.35+y/111195.0,103.8+x/(111195.0*cos(Math.toRadians(1.35))))
    private fun distance(p:GpsPoint,a:GpsPoint,b:GpsPoint):Double {
        val k=111195.0; val l=k*cos(Math.toRadians(a.lat))
        val x=(p.lon-a.lon)*l; val y=(p.lat-a.lat)*k
        val dx=(b.lon-a.lon)*l; val dy=(b.lat-a.lat)*k
        val t=if(dx*dx+dy*dy==0.0) 0.0 else ((x*dx+y*dy)/(dx*dx+dy*dy)).coerceIn(0.0,1.0)
        return hypot(x-t*dx,y-t*dy)
    }
    @Test fun gentleLeftAndRightStayInCorridor() {
        for(sign in listOf(-1.0,1.0)) {
            val original=listOf(p(0.0,0.0),p(0.0,50.0),p(sign*20.0,100.0))
            val result=NavigationRenderGeometry901.render(original)
            assertTrue(result.size>original.size)
            assertEquals(original.first(),result.first()); assertEquals(original.last(),result.last())
            assertFalse(result.contains(original[1]))
            assertTrue(result.all { q -> original.zipWithNext().minOf { (a,b) -> distance(q,a,b) } <= 0.66 })
        }
    }
    @Test fun genuineTurnsAndStraightLinesStayExact() {
        for (end in listOf(p(50.0,50.0),p(0.0,0.0),p(0.0,100.0))) {
            val raw=listOf(p(0.0,0.0),p(0.0,50.0),end)
            assertEquals(raw,NavigationRenderGeometry901.render(raw))
        }
    }
    @Test fun duplicatesAndShortSectionsAreSafe() {
        val raw=listOf(p(0.0,0.0),p(0.0,0.0),p(0.0,50.0))
        assertEquals(raw,NavigationRenderGeometry901.render(raw))
        assertEquals(raw.take(2),NavigationRenderGeometry901.render(raw.take(2)))
    }
    @Test fun sBendAndSplitKeepEndpointsAndOriginalImmutable() {
        val raw=listOf(p(0.0,0.0),p(0.0,40.0),p(15.0,80.0),p(15.0,120.0),p(0.0,160.0))
        val before=raw.toList()
        val result=NavigationRenderGeometry901.render(raw)
        assertTrue(result.size>raw.size)
        assertTrue(result.all { q -> raw.zipWithNext().minOf { (a,b) -> distance(q,a,b) } <= 0.66 })
        val left=NavigationRenderGeometry901.render(raw.take(3))
        val right=NavigationRenderGeometry901.render(raw.drop(2))
        assertEquals(left.last(),right.first())
        assertEquals(before,raw)
    }
    @Test fun stationaryIdenticalTargetDoesNotRestartAnimation() {
        val gate=NavigationNativeTarget901()
        assertTrue(gate.changed(1.35,103.8,359f,5f,0f))
        assertFalse(gate.changed(1.35,103.8,359f,5f,0f))
        assertTrue(gate.changed(1.35,103.8,1f,5f,0f))
        assertTrue(gate.changed(1.35,103.8,1f,15f,0f))
        gate.reset()
        assertTrue(gate.changed(1.35,103.8,1f,15f,0f))
    }
}
