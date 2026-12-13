package com.izzyan.sgdeliveryplanner

import kotlin.math.*

/** Display-only corner rounding; never modifies the routed shape or its endpoints.
 * Small deflection only, with a sub-metre deviation bound and genuine turns retained.
 * This is not proof of road boundaries; disable rounding when geometry is ambiguous. */
internal object NavigationCurve900 {
    private fun mix(a: GpsPoint,b: GpsPoint,t: Double) =
        GpsPoint(a.lat+(b.lat-a.lat)*t,a.lon+(b.lon-a.lon)*t)
    fun render(points: List<GpsPoint>): List<GpsPoint> {
        if(points.size < 3 || points.any { !it.valid() }) return points
        return buildList {
            add(points.first())
            for(i in 1 until points.lastIndex) {
                val a=points[i-1]; val b=points[i]; val c=points[i+1]
                val ab=navigationDistance(a,b); val bc=navigationDistance(b,c)
                val scale=cos(Math.toRadians(b.lat))
                val x=(b.lon-a.lon)*scale; val y=b.lat-a.lat
                val u=(c.lon-b.lon)*scale; val v=c.lat-b.lat
                val angle=atan2(abs(x*v-y*u),x*u+y*v)
                if(ab < 2.0 || bc < 2.0 || angle < 0.08 || angle > Math.toRadians(40.0)) {
                    add(b); continue
                }
                // Quadratic fillet within a tiny neighbourhood of the original vertex.
                // Disjoint corner ranges, with the original road and progress endpoints fixed.
                val trim=minOf(2.0,ab*0.22,bc*0.22)
                val entry=mix(b,a,trim/ab); val exit=mix(b,c,trim/bc)
                add(entry)
                for(j in 1..6) {
                    val t=j/6.0
                    add(mix(mix(entry,b,t),mix(b,exit,t),t))
                }
            }
            add(points.last())
        }
    }
}
