package com.izzyan.sgdeliveryplanner
import org.junit.Test
import org.junit.Assert.*
class Route910Test {
    @Test fun coloursAndDirection(){
        val points=(0..4).map{GpsPoint(1.33,103.8+it*.001)}
        val edges=points.zipWithNext{a,b->Edge909(a,b,"Pan Island Expressway",5.0)}
        val links=edges.mapIndexed{i,e->
            val band=listOf(8,6,4,1)[i]
            Link909("$i","PIE",1,band,(band-1)*10.0,band*10.0,e.a,e.b)
        }
        val end=edges.sumOf{navigationDistance(it.a,it.b)}
        val spans=bands910(edges,Network909(links))
        assertEquals(listOf(BLUE910,"#FFC107","#EF4444","#991B1B"),split910(points,0.0,end,spans).filter{it.second.zipWithNext{a,b->navigationDistance(a,b)}.sum()>1}.map{it.first})
        assertTrue(bands910(edges,Network909(links.map{it.copy(start=it.end,end=it.start)})).isEmpty())
        assertEquals(BLUE910,split910(points,0.0,end,emptyList()).single().first)
        assertEquals("#991B1B",split910(points.takeLast(2),end*.8,end,spans).first().first)
    }
}