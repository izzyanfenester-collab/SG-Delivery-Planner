package com.izzyan.sgdeliveryplanner

import org.maplibre.navigation.core.models.DirectionsRoute
import kotlin.math.*

/** Map SDK leg progress onto polyline6 and split individual edges at maneuver boundaries. */
internal class Path909(route:DirectionsRoute,shape:List<GpsPoint>) {
    val edges:List<Edge909>
    private val distance=route.distance
    init {
        val steps=route.legs.single().steps.filter{it.distance>0}
        val total=steps.sumOf{it.distance}
        val spans=shape.zipWithNext{a,b->navigationDistance(a,b)}
        val scale=total/spans.sum().coerceAtLeast(.1)
        var index=0
        var pending=steps.firstOrNull()?.distance?:0.0
        edges=buildList {
            for((i,span) in spans.withIndex()) {
                var done=0.0
                val length=span*scale
                val a=shape[i]
                val b=shape[i+1]
                fun point(at:Double)=GpsPoint(a.lat+(b.lat-a.lat)*at/length,a.lon+(b.lon-a.lon)*at/length)
                while(index<steps.size && done<length-.0001) {
                    val step=steps[index]
                    val part=min(pending,length-done)
                    if(part>.01)add(Edge909(point(done),point(done+part),step.name.orEmpty(),step.duration*part/step.distance))
                    done+=part
                    pending-=part
                    if(pending<=.0001)pending=steps.getOrNull(++index)?.distance?:0.0
                }
            }
        }
    }
    private val length=edges.sumOf{it.norm}
    fun ahead(remaining:Double):List<Edge909> {
        if(distance<=0 || remaining<=0)return emptyList()
        var skip=length*(1-remaining/distance).coerceIn(0.0,1.0)
        for((i,e) in edges.withIndex()) {
            if(skip<e.norm) {
                if(skip<=.01)return edges.subList(i,edges.size)
                val f=skip/e.norm
                val start=GpsPoint(e.a.lat+(e.b.lat-e.a.lat)*f,e.a.lon+(e.b.lon-e.a.lon)*f)
                return listOf(e.copy(a=start,seconds=e.seconds*(1-f)))+edges.subList(i+1,edges.size)
            }
            skip-=e.norm
        }
        return emptyList()
    }
}
internal fun safeOption909(result:NavigationRouteResult,fix:RerouteFix,target:GpsPoint,closures:List<GpsPoint>):Boolean {
    val shape=result.shape
    if(shape.size<2 || navigationDistance(shape.last(),target)>65 ||
        navigationDistance(shape.first(),fix.point)>30 || !routeFitsLatestFix(shape,fix))return false
    if(closures.any{distanceFromNavigationRoute(it,shape)<20})return false
    val steps=result.route.legs.single().steps
    if(steps.any{it.maneuver.modifier?.toString()?.lowercase()?.replace("_","")?.contains("uturn")==true})return false
    if(steps.first().distance<max(70.0,(fix.speed?:0f)*6.0))return false
    val q=shape.firstOrNull{navigationDistance(shape.first(),it)>15}?:return false
    val d=Edge909(shape.first(),q,"",0.0)
    if((fix.speed?:0f)>=3) {
        val heading=fix.bearing?:return false
        if(NavigationRoadMatcher.angleDifference(heading,Math.toDegrees(atan2(d.x,d.y)).toFloat())>50)return false
    }
    return true
}
internal data class Accepted909(val result:NavigationRouteResult,val impact:Impact909,val phrase:String)
