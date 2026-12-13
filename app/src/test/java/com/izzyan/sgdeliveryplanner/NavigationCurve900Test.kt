package com.izzyan.sgdeliveryplanner

import org.junit.Assert.*
import org.junit.Test

class NavigationCurve900Test {
    private val a=GpsPoint(1.35,103.8)
    private val b=GpsPoint(1.3501,103.8)
    @Test fun gentleExitKeepsEndpointsAndBounds() {
        val original=listOf(a,b,GpsPoint(1.3502,103.80004))
        val result=NavigationCurve900.render(original)
        assertEquals(original.first(),result.first())
        assertEquals(original.last(),result.last())
        assertTrue(result.size>original.size)
        assertTrue(result.all { distanceFromNavigationRoute(it,original) <= 0.7 })
    }
    @Test fun genuineTurnIsNotRounded() {
        val points=listOf(a,b,GpsPoint(1.3501,103.8001))
        assertEquals(points,NavigationCurve900.render(points))
    }
    @Test fun duplicateAndShortGeometryRemainValid() {
        val points=listOf(a,b,b)
        assertEquals(points,NavigationCurve900.render(points))
        assertEquals(listOf(a,b),NavigationCurve900.render(listOf(a,b)))
    }
}
