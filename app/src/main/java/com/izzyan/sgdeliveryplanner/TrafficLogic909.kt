package com.izzyan.sgdeliveryplanner

import kotlin.math.*

internal enum class Flow909(val rgb:String) {
    UNKNOWN("#9CA3AF"), SMOOTH("#22C55E"), SLOW("#FF9800"), HEAVY("#EF4444"), SEVERE("#991B1B")
}
internal data class Link909(val id:String,val road:String,val category:Int,val band:Int,
    val low:Double,val high:Double,val start:GpsPoint,val end:GpsPoint) {
    // Free-flow reference speeds for display and delay estimation only.
    val expected=when(category){1->85;2->60;3->50;4->45;5->35;6->40;8->65;else->0}
    val speed=when(band){in 1..7->(low+high)/2;8->low;else->0.0}
    val level=when {
        speed<=0 || expected==0 -> Flow909.UNKNOWN
        speed/expected < .25 -> Flow909.SEVERE
        speed/expected < .55 -> Flow909.HEAVY
        speed/expected < .8 -> Flow909.SLOW
        else -> Flow909.SMOOTH
    }
    val name=road909(road)
}
internal enum class Kind909(val icon:String,val alert:String) {
    CLOSURE("×","Road closure ahead. Finding an alternative route."),
    ACCIDENT("!","Accident reported ahead."), BREAKDOWN("B","Vehicle breakdown reported ahead."),
    WORKS("W","Roadworks ahead."), DIVERSION("↱","Road diversion ahead."),
    OTHER("i","Traffic incident ahead."), CAMERA("C","")
}
internal data class Site909(val id:String,val type:String,val point:GpsPoint,val message:String,val image:String?=null) {
    private val info=("$type $message").lowercase()
    val kind=when {
        image!=null -> Kind909.CAMERA
        !Regex("""\b(?:reopened|cleared|lifted|may close|not closed)\b""").containsMatchIn(info) &&
            (type.equals("Road Closure",true) || Regex("""\b(?:all lanes (?:are )?(?:blocked|closed)|road (?:is )?closed|full road closure|closed to all traffic)\b""").containsMatchIn(info)) -> Kind909.CLOSURE
        "accident" in info -> Kind909.ACCIDENT
        "breakdown" in info -> Kind909.BREAKDOWN
        "roadwork" in info || "road work" in info -> Kind909.WORKS
        "diversion" in info -> Kind909.DIVERSION
        else -> Kind909.OTHER
    }
    val road=Regex("""\b(?:on|along|at)\s+(.+?)(?=\s*(?:\(|\b(?:before|after|near|towards|between|from|exit|[a-z]+bound)\b|[.,]|$))""",RegexOption.IGNORE_CASE)
        .find(message)?.groupValues?.get(1)?.trim()
    val direction=Regex("""\btowards?\s+([^().,]+)""",RegexOption.IGNORE_CASE).find(message)?.groupValues?.get(1)
    val reported=Regex("""\(\d+/\d+\)\s*\d{1,2}:\d{2}""").find(message)?.value
    val key get()=kind.name+id
}
private val names909=mapOf("ROAD" to "RD","STREET" to "ST","AVENUE" to "AVE","DRIVE" to "DR",
    "CRESCENT" to "CRES","JALAN" to "JLN","LORONG" to "LOR","HIGHWAY" to "HWY")
private val aliases909=mapOf("PAN ISLAND EXPRESSWAY" to "PIE","CENTRAL EXPRESSWAY" to "CTE",
    "TAMPINES EXPRESSWAY" to "TPE","EAST COAST PARKWAY" to "ECP","BUKIT TIMAH EXPRESSWAY" to "BKE",
    "KALLANG PAYA LEBAR EXPRESSWAY" to "KPE","AYER RAJAH EXPRESSWAY" to "AYE",
    "SELETAR EXPRESSWAY" to "SLE","KALLANG PAYA LEBAR EXPWY" to "KPE",
    "MARINA COASTAL EXPRESSWAY" to "MCE","KRANJI EXPRESSWAY" to "KJE")
private val split909=Regex("[^A-Z0-9]+")
private fun road909(raw:String):String {
    val name=raw.substringBefore(';').uppercase().split(split909).filter(String::isNotEmpty)
        .joinToString(" "){names909[it]?:it}
    return aliases909[name]?:name.takeUnless { it=="UNNAMED" || it=="UNKNOWN" }.orEmpty()
}

// Conservative crossing prefilter. Live status also requires a nearby LTA link.
internal fun inSg909(p:GpsPoint):Boolean {
    if(p.lat !in 1.20..1.478 || p.lon !in 103.60..104.10)return false
    val north=when {
        p.lon<103.63 -> 1.346
        p.lon<103.64 -> 1.36
        p.lon<103.68 -> 1.405
        p.lon<103.74 -> 1.449
        p.lon<103.78 -> 1.450
        p.lon<103.88 -> 1.478
        p.lon<103.94 -> 1.445
        else -> 1.425
    }
    return p.lat<north
}
internal data class Edge909(val a:GpsPoint,val b:GpsPoint,val name:String,val seconds:Double) {
    val road=road909(name)
    val x=(b.lon-a.lon)*111165
    val y=(b.lat-a.lat)*111195
    val norm=hypot(x,y).coerceAtLeast(.01)
    fun along(p:GpsPoint)=((p.lon-a.lon)*111165*x+(p.lat-a.lat)*111195*y)/norm
    fun offset(p:GpsPoint)=abs((p.lon-a.lon)*111165*y-(p.lat-a.lat)*111195*x)/norm
    fun near(p:GpsPoint,radius:Double):Boolean {
        val d=along(p)
        return hypot(offset(p),d-d.coerceIn(0.0,norm))<=radius
    }
    fun overlap(link:Link909):ClosedFloatingPointRange<Double>? {
        if(road.isEmpty() || road!=link.name || norm<1)return null
        val s=along(link.start)
        val e=along(link.end)
        if(e<=s || e<0 || s>norm || (e-s)<.94*navigationDistance(link.start,link.end))return null
        val from=max(0.0,s)
        val to=min(norm,e)
        if(to-from<1)return null
        for(m in listOf(from,to)) {
            val f=(m-s)/(e-s)
            val q=GpsPoint(link.start.lat+(link.end.lat-link.start.lat)*f,link.start.lon+(link.end.lon-link.start.lon)*f)
            if(offset(q)>7.5)return null
        }
        return from..to
    }
}
internal class Network909(val links:List<Link909>) {
    private fun cell(n:Double)=floor(n*200).toInt()
    private val buckets=HashMap<Int,MutableList<Link909>>()
    private fun cells(a:GpsPoint,b:GpsPoint,visit:(Int)->Unit) {
        for(i in cell(min(a.lat,b.lat)-.0003)..cell(max(a.lat,b.lat)+.0003))
            for(j in cell(min(a.lon,b.lon)-.0003)..cell(max(a.lon,b.lon)+.0003))visit(i*100000+j)
    }
    init {
        for(l in links) if(navigationDistance(l.start,l.end)<5000)
            cells(l.start,l.end){buckets.getOrPut(it){arrayListOf()}.add(l)}
    }
    fun around(a:GpsPoint,b:GpsPoint):Collection<Link909> = buildSet {
        cells(a,b){buckets[it]?.let(::addAll)}
    }
    fun covers(p:GpsPoint)=inSg909(p) && around(GpsPoint(p.lat-.004,p.lon-.004),GpsPoint(p.lat+.004,p.lon+.004))
        .any{it.level!=Flow909.UNKNOWN && Edge909(it.start,it.end,it.road,0.0).near(p,400.0)}
}
internal data class Impact909(val base:Double,val delay:Double=0.0,val matched:Double=0.0,
    val level:Flow909=Flow909.UNKNOWN,val incident:Site909?=null,val closures:List<GpsPoint> = emptyList(),
    val uncertain:Boolean=false,val distance:Double=0.0) {
    val eta get()=base+delay
    val blocked get()=closures.isNotEmpty()
    val affected get()=blocked || incident!=null || level>=Flow909.HEAVY || delay>=120
    val alert get()=incident?.kind?.alert ?: when(level) {
        Flow909.SEVERE -> "Severe traffic congestion ahead."
        Flow909.HEAVY -> "Heavy traffic ahead."
        Flow909.SLOW -> "Slow traffic ahead."
        else -> null
    }
    val key get()=incident?.key?:level.name
    val spoken get()=alert?.let { if(!blocked && delay>=60) "$it Estimated delay "+minutes909(delay)+"." else it }
}

internal fun evaluate909(edges:List<Edge909>,net:Network909,events:List<Site909>,base:Double):Impact909 {
    var level=Flow909.UNKNOWN
    var extra=0.0
    var matched=0.0
    var ahead=0.0
    var warning:Site909?=null
    val closures=mutableSetOf<GpsPoint>()
    var uncertain=false
    for(edge in edges) {
        // Even a sub-metre edge advances the route. Its heading alone is too noisy for matching.
        if(edge.norm<1){
            ahead+=edge.norm
            continue
        }
        val raw=net.around(edge.a,edge.b)
        val candidates=raw.mapNotNull { link ->
            if(link.level==Flow909.UNKNOWN)null else edge.overlap(link)?.let { it to link }
        }.sortedBy{it.first.start}
        var end=0.0
        for((span,l) in candidates) {
            // Never stack conflicting links on different levels.
            if(candidates.any { (s,other) -> l!==other && (other.category!=l.category || other.band!=l.band) &&
                    min(span.endInclusive,s.endInclusive)-max(span.start,s.start)>3 })continue
            val metres=span.endInclusive-max(span.start,end)
            if(metres<=0)continue
            end=span.endInclusive
            matched+=metres
            level=maxOf(level,l.level)
            val baseline=max(edge.seconds/edge.norm,3.6/l.expected)
            extra+=metres*max(0.0,3.6/l.speed-baseline)
        }
        for(event in events) {
            val p=event.point
            if(!edge.near(p,18.0) || ahead+edge.along(p)<2)continue
            val name=road909(event.road.orEmpty())
            val named=edge.road.isNotEmpty() && (name==edge.road || (name.isBlank() && " "+edge.road+" " in " "+road909(event.message)+" "))
            val aligned=candidates.any{ (s,l) -> edge.along(p) in (s.start-5)..(s.endInclusive+5) && l.name==edge.road }
            val compass=Regex("""\b(north|south|east|west)[ -]?bound\b""",RegexOption.IGNORE_CASE)
                .find(event.message)?.groupValues?.get(1)?.lowercase()
            val direction=when(compass) {
                "north"->edge.y; "south"->-edge.y; "east"->edge.x; "west"->-edge.x; else->null
            }
            if(direction!=null && direction<0)continue
            val opposite=raw.any{ l->l.name==edge.road && edge.along(l.end)<edge.along(l.start) &&
                Edge909(l.start,l.end,l.road,0.0).near(p,edge.offset(p)+3) }
            if(!named || !edge.near(p,8.0) || (direction==null && (opposite || !aligned))) {
                if(event.kind==Kind909.CLOSURE && (name.isEmpty() || named))uncertain=true
                continue
            }
            if(event.kind==Kind909.CLOSURE)closures+=p
            if(warning==null || event.kind<warning.kind)warning=event
        }
        ahead+=edge.norm
    }
    return Impact909(base,extra,matched,level,warning,closures.toList(),uncertain,ahead)
}
internal data class Limits909(val seconds:Double=120.0,val fraction:Double=.10,val cooldown:Long=180000)
internal fun choose909(current:Impact909,candidates:List<Impact909>,elapsed:Long,fresh:Boolean,safe:Boolean,
    limits:Limits909=Limits909()):Int? {
    if(!fresh || !safe || !current.affected)return null
    if(!current.blocked && (elapsed<limits.cooldown || current.uncertain || current.matched<30))return null
    return candidates.indices.filter{ index->
        val alt=candidates[index]
        val saved=current.eta-alt.eta
        !alt.blocked && !alt.uncertain && alt.eta.isFinite() && alt.eta>0 &&
            (current.blocked || (alt.matched>=min(200.0,max(30.0,alt.distance*.15)) &&
                saved>=limits.seconds && saved>=current.eta*limits.fraction))
    }.minByOrNull{candidates[it].eta}
}
internal fun minutes909(seconds:Double):String {
    val n=(seconds/60).roundToInt()
    return if(n==1)"one minute" else "$n minutes"
}
internal fun switched909(current:Impact909,next:Impact909):String =
    if(current.blocked)"Route changed to avoid a road closure."
    else "Faster route found. Rerouting. Estimated time saved "+minutes909(current.eta-next.eta)+"."
internal fun fresh909(stamp:Long,now:Long,ttl:Long)=stamp>0 && now-stamp in 0 until ttl
