package com.izzyan.sgdeliveryplanner

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class TomTomTraffic906Test {
    @Test fun parsesSpeedInSingaporeAndJohorAndSkipsLowConfidence() {
        fun payload(lat: Double, confidence: Double, closed: Boolean = false) =
            JsonParser.parseString("""{"flowSegmentData":{"currentSpeed":22,"freeFlowSpeed":70,
              "confidence":$confidence,"roadClosure":$closed,"coordinates":{"coordinate":[
              {"latitude":$lat,"longitude":103.76},{"latitude":${lat+.0005},"longitude":103.76}]}}}""").asJsonObject
        for (lat in listOf(1.32,1.48)) {
            val item = tomTomFlow906(payload(lat,.93)).single()
            assertEquals(2,item.band)
            assertEquals(lat,item.from.lat,.000001)
        }
        assertTrue(tomTomFlow906(payload(1.48,.3)).isEmpty())
        assertTrue(tomTomFlow906(payload(2.5,.99)).isEmpty())
    }

    @Test fun parsesGeoJsonWhileKeepingReportedCategory() {
        val body = JsonParser.parseString("""{"incidents":[
            {"geometry":{"type":"Point","coordinates":[103.76,1.48]},
             "properties":{"iconCategory":1,"events":[{"description":"Reported accident"}]}},
            {"geometry":{"type":"LineString","coordinates":[[103.76,1.482],[103.76,1.483]]},
             "properties":{"iconCategory":8}},
            {"geometry":{"type":"Point","coordinates":[1.48,103.76]},"properties":{"iconCategory":6}}]}""").asJsonObject
        val rows = tomTomReports906(body)
        assertEquals(3,rows.size)
        assertEquals("Reported accident",rows.first().message)
        assertEquals("Road closed",rows.last().type)
    }

    @Test fun capsCallsAcrossSessionsAndRollsForwardAtMonthBoundary() {
        assertEquals(1,tomTomQuota906("",1199,"2026-12"))
        assertEquals(TOMTOM_CAP_906,tomTomQuota906("2026-12",1199,"2026-12"))
        assertNull(tomTomQuota906("2026-12",1200,"2026-12"))
        assertNull(tomTomQuota906("2026-12",1200,"2026-11"))
        assertEquals(1,tomTomQuota906("2026-12",1200,"2027-01"))
    }

    @Test fun probesOnlyAheadAndDoesNotSendDestinationOrUnmatchedFix() {
        val shape = listOf(GpsPoint(1.470,103.76),GpsPoint(1.490,103.76))
        val gps = GpsPoint(1.474,103.76)
        val p = tomTomProbePoints906(shape,gps)
        assertEquals(3,p.size)
        assertTrue(p.all { it.lat > gps.lat && it.lat < shape.last().lat })
        assertTrue(tomTomProbePoints906(shape,gps.copy(lon=103.80)).isEmpty())
        assertTrue(tomTomProbePoints906(shape,GpsPoint(1.4899,103.76)).isEmpty())
    }
}
