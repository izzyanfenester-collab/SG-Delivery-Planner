package com.izzyan.sgdeliveryplanner

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class TrafficRouting909Test {
    private val recorded=requireNotNull(javaClass.getResource("/navigation/valhalla-singapore.json")).readText()
    private val origin=GpsPoint(1.35,103.80)
    private val target=GpsPoint(1.36,103.81)

    @Test fun valhallaUsesTwoLocationsAndExcludesClosures()=runBlocking {
        MockWebServer().use { service ->
            val data=JsonParser.parseString(recorded).asJsonObject
            val routes=data.getAsJsonArray("routes")
            routes.add(routes[0].deepCopy())
            service.enqueue(MockResponse().setBody(data.toString()))
            val closure=GpsPoint(1.355,103.807)
            val options=ValhallaClient(service.url("/route").toString())
                .alternatives909(origin,target,90f,listOf(closure))
            assertEquals(1,options.size)
            val body=JsonParser.parseString(service.takeRequest().body.readUtf8()).asJsonObject
            assertEquals("auto",body["costing"].asString)
            assertEquals(2,body["locations"].asJsonArray.size())
            assertEquals(2,body["alternates"].asInt)
            assertEquals(closure.lon,body["exclude_locations"].asJsonArray[0].asJsonObject["lon"].asDouble,.000001)
            val result=options.single()
            assertTrue(result.signs.isNotEmpty())
            assertEquals("en-US",result.route.routeOptions!!.language)
            val routeFix=RerouteFix(result.shape.first(),6f,0f,null,1000L)
            assertTrue(safeOption909(result,routeFix,result.shape.last(),emptyList()))
            assertFalse(safeOption909(result,routeFix,result.shape.last(),listOf(result.shape[result.shape.size/2])))
            assertFalse(safeOption909(result,routeFix,origin,emptyList()))
        }
    }

    @Test fun onlyUntraveledSectionsAffectEta(){
        val r=parseNavigationRoute(recorded,origin,target)
        val path=Path909(r,decodeNavigationGeometry(r.geometry))
        val pie=path.edges.first{it.road=="PIE" && it.norm>10}
        val link=Link909("9","PIE",1,1,0.0,9.0,pie.a,pie.b)
        val net=Network909(listOf(link))
        val full=evaluate909(path.ahead(r.distance),net,emptyList(),r.duration)
        val half=evaluate909(path.ahead(r.distance/2),net,emptyList(),r.duration/2)
        assertTrue(full.eta>r.duration)
        assertEquals(0.0,half.delay,.01)
        assertEquals(full.distance/2,half.distance,.1)
        assertTrue(path.ahead(0.0).isEmpty())
        assertTrue(navigationEta(10000,full.eta)>navigationEta(10000,r.duration))
        println("Recorded route with simulated PIE band 1: leg="+r.distance+" m, matched="+full.matched+
            " m, provider="+r.duration+" s, adjusted="+full.eta+" s, residual delay after passing="+half.delay)
    }
    @Test fun throttleResponseCannotTriggerFallbackSwitch()=runBlocking {
        MockWebServer().use { service ->
            service.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After","123"))
            try{
                ValhallaClient(service.url("/route").toString()).alternatives909(origin,target,null,emptyList())
                fail("Throttled response must be rejected")
            }catch(e:NavigationRateLimited){assertEquals(123000L,e.retryMs)}
            assertEquals(1,service.requestCount)
        }
    }
}
