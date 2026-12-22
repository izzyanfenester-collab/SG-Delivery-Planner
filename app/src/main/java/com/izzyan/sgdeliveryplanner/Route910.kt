package com.izzyan.sgdeliveryplanner

internal const val BLUE910 = "#0084FF"
internal data class Span910(val start:Double,val end:Double,val color:String)
internal fun bands910(edges:List<Edge909>, net:Network909):List<Span910> {
    val spans=mutableListOf<Span910>()
    var pos=0.0
    for(edge in edges){
        val length=navigationDistance(edge.a,edge.b)
        val hits=net.around(edge.a,edge.b).mapNotNull { l ->
            if(l.level==Flow909.UNKNOWN || navigationDistance(l.start,l.end)>500) null
            else edge.overlap(l)?.let { it to l }
        }.sortedBy{it.first.start}
        for((r,l) in hits){
            if(hits.any{(s,o)->o!==l && (o.category!=l.category || o.level!=l.level) &&
                minOf(s.endInclusive,r.endInclusive)>maxOf(s.start,r.start)}) continue
            val color=when(l.level){
                Flow909.SLOW->"#FFC107"
                Flow909.SEVERE,Flow909.HEAVY->l.level.rgb
                else->continue
            }
            val a=pos+length*r.start/edge.norm
            val b=pos+length*r.endInclusive/edge.norm
            val last=spans.lastOrNull()
            if(last!=null && last.color==color && a<=last.end+.01)
                spans[spans.lastIndex]=last.copy(end=maxOf(last.end,b))
            else spans.add(Span910(a,b,color))
        }
        pos+=length
    }
    return spans
}

internal fun split910(points:List<GpsPoint>, progress:Double, end:Double, bands:List<Span910>):List<Pair<String,List<GpsPoint>>> {
    if(points.size<2)return emptyList()
    if(bands.isEmpty() || end<=progress)return listOf(BLUE910 to points)
    val total=points.zipWithNext{a,b->navigationDistance(a,b)}.sum()
    if(total<=0)return listOf(BLUE910 to points)
    val out=mutableListOf<Pair<String,List<GpsPoint>>>()
    var part=mutableListOf(points.first())
    var i=0
    var pos=progress
    while(i<bands.size && bands[i].end<=pos)i++
    var color=if(i<bands.size && bands[i].start<=pos)bands[i].color else BLUE910
    for(j in 1 until points.size){
        val a=points[j-1]
        val b=points[j]
        val next=pos+navigationDistance(a,b)*(end-progress)/total
        while(i<bands.size && next>pos){
            val span=bands[i]
            val cut=if(color==BLUE910)span.start else span.end
            if(cut>next)break
            val f=((cut-pos)/(next-pos)).coerceIn(0.0,1.0)
            val q=GpsPoint(a.lat+(b.lat-a.lat)*f,a.lon+(b.lon-a.lon)*f)
            if(part.last()!=q)part.add(q)
            if(part.size>1)out.add(color to part)
            part=mutableListOf(q)
            if(color==BLUE910)color=span.color else {i++;color=BLUE910}
        }
        if(part.last()!=b)part.add(b)
        pos=next
    }
    if(part.size>1)out.add(color to part)
    return out
}