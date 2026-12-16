package com.izzyan.sgdeliveryplanner

import org.junit.Assert.*
import org.junit.Test

class LtaTraffic905Test {
    @Test fun parsesV4AndIgnoresInvalidOrUnsupportedRows() {
        val rows = ltaRows905("""{"value":[{"SpeedBand":"2","StartLat":1.32,"StartLon":103.8,
            "EndLat":1.321,"EndLon":103.8},{"SpeedBand":9,"StartLat":1.32,"StartLon":103.8,
            "EndLat":1.321,"EndLon":103.8},{"SpeedBand":3,"StartLat":103.8,"StartLon":1.32}]}""")
        assertEquals(listOf(LtaSpeed905(GpsPoint(1.32,103.8),GpsPoint(1.321,103.8),2)),ltaSpeeds905(rows))
    }

    @Test fun matchesSameDirectionNotOppositeParallelOrUnknown() {
        val a = GpsPoint(1.3200,103.8000)
        val b = GpsPoint(1.3206,103.8000)
        assertEquals(listOf(LtaBand905(a,b,2)),matchLta905(listOf(a,b),listOf(LtaSpeed905(a,b,2))))
        assertTrue(matchLta905(listOf(a,b),listOf(LtaSpeed905(b,a,8))).isEmpty())
        assertTrue(matchLta905(listOf(a,b),listOf(LtaSpeed905(a.copy(lon=103.801),b.copy(lon=103.801),8))).isEmpty())
        assertTrue(matchLta905(listOf(a,b),emptyList()).isEmpty())
        assertTrue(matchLta905(listOf(a,b),listOf(LtaSpeed905(a,b,2),LtaSpeed905(a,b,8))).isEmpty())
    }

    @Test fun findsNearestReportedIncidentAheadNotBehindOrOffRoute() {
        val a = GpsPoint(1.3200,103.8000)
        val current = GpsPoint(1.3210,103.8000)
        val end = GpsPoint(1.3260,103.8000)
        val rows = ltaRows905("""{"value":[
            {"Type":"Accident","Latitude":1.3203,"Longitude":103.8,"Message":"Behind"},
            {"Type":"Obstacle","Latitude":1.3214,"Longitude":103.801,"Message":"Other road"},
            {"Type":"Road Block","Latitude":1.322,"Longitude":103.8,"Message":"Ahead"},
            {"Type":"Accident","Latitude":1.325,"Longitude":103.8,"Message":"Farther"}]}""")
        val incidents = ltaIncidents905(rows)
        assertEquals("Ahead",ltaNearbyAhead905(listOf(a,end),current,incidents)?.incident?.message)
        assertNull(ltaNearbyAhead905(listOf(a,end),current.copy(lon=103.81),incidents))
        assertNull(ltaNearbyAhead905(listOf(a,end),end,incidents))
    }

    @Test fun demoProducesColorsWithoutNetwork() {
        val route=(0..9).map { GpsPoint(1.32+it*.0002,103.8) }
        assertEquals(setOf(8,4,2),ltaDemo905(route).map { it.band }.toSet())
        assertTrue(ltaDemo905(emptyList()).isEmpty())
    }
}
