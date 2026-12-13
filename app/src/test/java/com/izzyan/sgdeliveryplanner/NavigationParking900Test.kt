package com.izzyan.sgdeliveryplanner

import org.junit.Assert.*
import org.junit.Test
class NavigationParking900Test {
    private val building=GpsPoint(1.35,103.8)
    private val parking=GpsPoint(1.3502,103.8)
    private val shape=listOf(GpsPoint(1.3495,103.8),parking)
    @Test fun confirmedPointMustBeNearBlockAndDistinct() {
        assertTrue(NavigationParking900.candidateAllowed(building,parking))
        assertFalse(NavigationParking900.candidateAllowed(building,building))
        assertFalse(NavigationParking900.candidateAllowed(building,GpsPoint(1.36,103.8)))
    }
    @Test fun noArrivalOnWrongEndpointOrFastRoad() {
        assertFalse(NavigationParking900.endpointMatches(parking,listOf(building)))
        assertFalse(NavigationParking900.arrivalAllowed(parking,parking,shape,5f,12f,0.0))
        assertFalse(NavigationParking900.arrivalAllowed(parking,parking,shape,25f,0f,0.0))
        assertFalse(NavigationParking900.arrivalAllowed(parking,parking,shape,5f,0f,null))
        assertTrue(NavigationParking900.arrivalAllowed(parking,parking,shape,5f,0f,0.0))
    }
    @Test fun blockRequiresAccessButNamedCheckpointDoesNot() {
        assertTrue(NavigationParking900.requiresAccess(Place("821102",1.35,103.8,"102A","","Block 102A")))
        assertFalse(NavigationParking900.requiresAccess(Place("738203",1.35,103.8,"Woodlands Checkpoint","","21 Woodlands Crossing")))
    }
}
