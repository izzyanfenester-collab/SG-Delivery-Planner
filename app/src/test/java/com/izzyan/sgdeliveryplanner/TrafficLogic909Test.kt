package com.izzyan.sgdeliveryplanner

import org.junit.Assert.*
import org.junit.Test

class TrafficLogic909Test {
    private val a=GpsPoint(1.32,103.80)
    private val b=GpsPoint(1.32,103.809)
    private val p=GpsPoint(1.32,103.804)
    private val route=Edge909(a,b,"Pan Island Expressway",50.0)
    private val link=Link909("1","PIE",1,3,20.0,29.0,a,b)
    private val net=Network909(listOf(link))
    private val closure=Site909("c","Road Closure",p,"Road closed on PIE (towards Changi Airport)")
    private val current=Impact909(1200.0,600.0,4000.0,Flow909.HEAVY,distance=12000.0)
    private val alt=Impact909(1200.0,matched=1000.0,level=Flow909.SMOOTH)
    private fun pick(c:Impact909=current,other:Impact909=alt,t:Long=180000,fresh:Boolean=true,safe:Boolean=true)=
        choose909(c,listOf(other),t,fresh,safe)
    @Test fun heavyA(){
        assertEquals(0,pick())
        assertEquals("Faster route found. Rerouting. Estimated time saved 10 minutes.",switched909(current,alt))
        println("A 30 min -> 20 min, saved 10 min")
    }
    @Test fun minorB(){
        assertNull(pick(current.copy(base=900.0,delay=300.0),alt.copy(base=1140.0)))
        assertNull(pick(current,alt.copy(base=1680.0)))
        assertNull(pick(current.copy(base=400.0,delay=200.0),alt.copy(base=490.0)))
        println("B 20 min -> 19 min, retain")
    }
    @Test fun closureC(){
        val closed=evaluate909(listOf(route),net,listOf(closure),60.0)
        assertTrue(closed.blocked)
        assertEquals(0,pick(closed,alt,0))
        assertNull(pick(closed,closed,0))
        assertNull(pick(closed,alt.copy(uncertain=true),0))
        assertNull(pick(closed,alt,0,safe=false))
        assertEquals("Route changed to avoid a road closure.",switched909(closed,alt))
        println("C confirmed closure -> open route despite cooldown, no false saving")
    }
    @Test fun oppositeD(){
        val rev=link.copy(start=b,end=a)
        val score=evaluate909(listOf(route),Network909(listOf(rev)),listOf(closure.copy(message="Road closed on PIE westbound")),600.0)
        assertEquals(0.0,score.delay,0.0)
        assertFalse(score.blocked)
        assertNull(pick(score))
        println("D opposite direction ignored")
    }
    @Test fun staleE(){
        for(ttl in listOf(120000L,300000L)){
            assertTrue(fresh909(5000,4999+ttl,ttl))
            assertFalse(fresh909(5000,5000+ttl,ttl))
            assertFalse(fresh909(0,1,ttl))
        }
        assertNull(pick(fresh=false))
        assertNull(pick(current.copy(closures=listOf(a)),fresh=false))
        println("E expired data cannot switch")
    }
    @Test fun bordersG(){
        assertTrue(inSg909(GpsPoint(1.443183,103.768385)))
        assertTrue(inSg909(GpsPoint(1.348375,103.637221)))
        assertFalse(inSg909(GpsPoint(1.462,103.769)))
        assertFalse(inSg909(GpsPoint(1.362,103.610)))
        assertTrue(net.covers(p))
        assertFalse(net.covers(GpsPoint(1.30,103.79)))
        println("G both crossings leave coverage")
    }
    @Test fun longerFaster(){
        val options=listOf(alt.copy(base=1260.0,distance=15000.0),
            alt.copy(base=900.0,delay=1200.0,distance=10000.0,level=Flow909.SEVERE))
        assertEquals(0,choose909(current,options,300000,true,true))
        assertEquals(540.0,current.eta-options[0].eta,0.0)
        println("12 km / 30 min vs 15 km / 21 min vs 10 km / 35 min -> 15 km, 9 min saved")
    }
    @Test fun levels(){
        assertEquals(Flow909.SEVERE,link.copy(band=1,low=0.0,high=9.0).level)
        assertEquals(Flow909.HEAVY,link.level)
        assertEquals(Flow909.SLOW,link.copy(band=6,low=50.0,high=59.0).level)
        assertEquals(Flow909.SMOOTH,link.copy(band=8,low=70.0).level)
        assertEquals(Flow909.UNKNOWN,link.copy(band=0).level)
        assertEquals(Flow909.UNKNOWN,link.copy(category=7).level)
        val same=link.copy(band=5,low=40.0,high=49.0)
        assertEquals(Flow909.SMOOTH,same.copy(category=5).level)
        assertEquals(Flow909.HEAVY,same.level)
        assertEquals(listOf("#9CA3AF","#22C55E","#FF9800","#EF4444","#991B1B"),Flow909.entries.map{it.rgb})
    }
    @Test fun avoidParallelAndUncertainLinks(){
        for(other in listOf(link.copy(start=a.copy(lat=1.3202),end=b.copy(lat=1.3202)),link.copy(road="PIE Exit"),
            link.copy(start=GpsPoint(1.319,103.804),end=GpsPoint(1.321,103.804)))) {
            assertEquals(0.0,evaluate909(listOf(route),Network909(listOf(other)),emptyList(),65.0).matched,0.0)
        }
        val overlap=Network909(listOf(link,link.copy(category=8,id="2",band=1)))
        assertEquals(0.0,evaluate909(listOf(route),overlap,emptyList(),65.0).delay,0.0)
    }
    @Test fun speedChangesWinnerWithoutDoubleCounting(){
        val slow=link.copy(band=1,low=0.0,high=9.0)
        val heavy=evaluate909(listOf(route),Network909(listOf(slow)),emptyList(),50.0)
        val free=evaluate909(listOf(route),Network909(listOf(link.copy(band=8,low=70.0))),emptyList(),50.0)
        assertEquals(route.norm*3.6/4.5,heavy.eta,.01)
        assertEquals(route.norm*3.6/24.5,evaluate909(listOf(route),Network909(listOf(link,link.copy(id="2"))),emptyList(),50.0).eta,.01)
        assertEquals(0.0,evaluate909(listOf(route.copy(seconds=900.0)),net,emptyList(),900.0).delay,0.0)
        assertEquals(0,pick(heavy,alt.copy(base=300.0)))
        assertNull(pick(free,alt.copy(base=300.0)))
        println("Identical geometry and baseline 50s, speed band 1 ETA="+heavy.eta+", speed band 8 ETA="+free.eta)
    }
    @Test fun incidentChecks(){
        val site=Site909("x","Accident",p,"(29/3)18:22 Accident on PIE (towards Changi Airport) after Exit 4")
        assertEquals("PIE",site.road)
        assertEquals("Changi Airport",site.direction)
        assertEquals("(29/3)18:22",site.reported)
        assertEquals(Kind909.ACCIDENT,evaluate909(listOf(route),net,listOf(site),50.0).incident?.kind)
        assertNull(evaluate909(listOf(route.copy(a=p.copy(lon=103.805))),net,listOf(site),50.0).incident)
        assertFalse(site.copy(message="Accident on PIE. One lane closed.").kind==Kind909.CLOSURE)
        assertEquals(Kind909.BREAKDOWN,Site909("b","Vehicle breakdown",p,"Vehicle breakdown on PIE").kind)
        assertEquals(Kind909.WORKS,Site909("w","Roadworks",p,"Roadwork on PIE").kind)
        assertEquals(Kind909.DIVERSION,Site909("d","Diversion",p,"Diversion on PIE").kind)
        assertEquals(0,pick(current.copy(incident=site,level=Flow909.SMOOTH)))
    }
    @Test fun cooldownAndConfidence(){
        assertNull(pick(t=179999))
        assertNull(pick(safe=false))
        assertNull(pick(other=alt.copy(matched=0.0)))
        assertNull(pick(other=alt.copy(closures=listOf(p))))
        assertNull(pick(current.copy(uncertain=true)))
        assertNull(pick(current.copy(matched=0.0)))
    }
    @Test fun subMetreEdgesCountTowardsProgressWithoutAddingSpeedDelay(){
        val small=Edge909(a,a.copy(lon=a.lon+.000005),"PIE",.04)
        val score=evaluate909(listOf(small,route),net,emptyList(),50.04)
        assertTrue(small.norm in 0.5..0.6)
        assertEquals(route.norm+small.norm,score.distance,.0001)
        assertEquals(route.norm,score.matched,.0001)
    }
}
