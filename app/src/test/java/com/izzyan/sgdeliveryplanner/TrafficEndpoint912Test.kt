package com.izzyan.sgdeliveryplanner
import org.junit.Test
import org.junit.Assert.*

class TrafficEndpoint912Test {
    @Test fun registrationAndActivationFollowTrustedEndpoint() {
        for (base in listOf("https://sg-delivery-traffic-909.onrender.com",
                            "https://sg-delivery-lta-api.onrender.com",
                            "https://sg-delivery-recovery-next.onrender.com")) {
            assertEquals(base,trafficOrigin912(base))
            val status=registrationRequest912(base,null).build()
            assertEquals("$base/v1/registration",status.url.toString())
            assertEquals("GET",status.method)
            assertNull(status.header("X-Activation"))
            val code="a".repeat(32)
            val activate=registrationRequest912(base,code).build()
            assertEquals("$base/v1/activate",activate.url.toString())
            assertEquals("POST",activate.method)
            assertEquals(code,activate.header("X-Activation"))
        }
    }
    @Test fun rejectUntrustedOriginsBeforeAddingCode() {
        for (base in listOf("http://sg-delivery-lta-api.onrender.com",
                            "https://unrelated.onrender.com",
                            "https://sg-delivery-lta-api.onrender.com.evil.example",
                            "https://sg-delivery-lta-api.onrender.com:443",
                            "https://sg-delivery-lta-api.onrender.com/",
                            "https://sg-delivery-lta-api.onrender.com@evil.example",
                            "https://sg-delivery-lta-api.onrender.com?next=evil",
                            "https://sg-delivery-lta-api.onrender.com#evil")) {
            assertTrue(base,runCatching{registrationRequest912(base,"a".repeat(32))}.isFailure)
        }
    }
    @Test fun malformedActivationCodeNeverSent() {
        assertTrue(runCatching{registrationRequest912("https://sg-delivery-lta-api.onrender.com","abc")}.isFailure)
    }
}
