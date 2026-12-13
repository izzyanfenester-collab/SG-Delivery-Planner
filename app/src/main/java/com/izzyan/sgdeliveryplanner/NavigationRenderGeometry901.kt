package com.izzyan.sgdeliveryplanner

import kotlin.math.*

/**
 * Presentation-only cubic fillets. A conservative local corridor is inferred from
 * the supplied route centreline; it is not a surveyed road boundary. Do not feed
 * these samples to route matching, maneuvers, arrival or distance calculations.
 */
internal object NavigationRenderGeometry901 {
    private const val EARTH_METERS_PER_DEG = 111195.0
    private const val MAX_CORRIDOR_METERS = 0.65
    private const val MAX_TRIM_METERS = 7.0
    private const val MAX_EXTRA_VERTICES = 12000

    fun render(points: List<GpsPoint>): List<GpsPoint> {
        if (points.size < 3 || points.any { !it.valid() }) return points
        val out = ArrayList<GpsPoint>(points.size)
        out.add(points.first())
        for (i in 1 until points.lastIndex) {
            val a=points[i-1]; val b=points[i]; val c=points[i+1]
            val lonScale=EARTH_METERS_PER_DEG*cos(Math.toRadians(b.lat))
            val ux=(b.lon-a.lon)*lonScale; val uy=(b.lat-a.lat)*EARTH_METERS_PER_DEG
            val vx=(c.lon-b.lon)*lonScale; val vy=(c.lat-b.lat)*EARTH_METERS_PER_DEG
            val l1=hypot(ux,uy); val l2=hypot(vx,vy)
            if (l1 < 1.0 || l2 < 1.0 || out.size-i >= MAX_EXTRA_VERTICES) {
                out.add(b); continue
            }
            val angle=acos(((ux*vx+uy*vy)/(l1*l2)).coerceIn(-1.0,1.0))
            // Preserve real turns, U-turns and near-straight geometry. Neighbouring
            // fillets cannot overlap: each consumes at most a quarter of an edge.
            if (angle < Math.toRadians(3.0) || angle >= Math.toRadians(45.0)) {
                out.add(b); continue
            }
            val trim=minOf(MAX_TRIM_METERS, l1*0.24, l2*0.24,
                MAX_CORRIDOR_METERS/sin(angle))
            if (trim < 0.35) { out.add(b); continue }
            val start=lerp(b,a,trim/l1)
            val end=lerp(b,c,trim/l2)
            // Cubic control points lie on the original two road segments.
            // Convex-hull containment bounds all samples within the small corridor.
            val p1=lerp(start,b,0.62)
            val p2=lerp(end,b,0.62)
            val steps=ceil(trim*1.7).toInt().coerceIn(4,12)
            out.add(start)
            for (s in 1 until steps) {
                val t=s.toDouble()/steps
                val q0=lerp(start,p1,t); val q1=lerp(p1,p2,t); val q2=lerp(p2,end,t)
                out.add(lerp(lerp(q0,q1,t),lerp(q1,q2,t),t))
            }
            out.add(end)
        }
        out.add(points.last())
        return out
    }

    private fun lerp(a:GpsPoint,b:GpsPoint,t:Double)=
        GpsPoint(a.lat+(b.lat-a.lat)*t,a.lon+(b.lon-a.lon)*t)
}

/** Only deduplicate identical visual targets, never GPS fixes or route progress. */
internal class NavigationNativeTarget901 {
    private var last: List<Number?>? = null
    fun reset() { last=null }
    fun changed(lat:Double,lon:Double,bearing:Float?,accuracy:Float,speed:Float?):Boolean {
        val next=listOf(lat,lon,bearing,accuracy,speed)
        if (next==last) return false
        last=next
        return true
    }
}
