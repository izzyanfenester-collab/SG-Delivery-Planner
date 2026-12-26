package com.izzyan.sgdeliveryplanner

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

class DeliveryLink914Test {
    private val origin="https://sg-delivery-link-testing.example-account.workers.dev"
    private val id="A".repeat(43)
    private val fp="a".repeat(64)
    private val now=1780000000000L
    private fun fixture(n:Int=50):JsonObject = JsonObject().apply {
        addProperty("schema",1);addProperty("batchId",id);addProperty("runnerFp",fp)
        addProperty("expires",now+3600000);addProperty("deliveryDate","2026-12-26")
        addProperty("start","WOODLANDS");addProperty("end","TUAS")
        add("orders",JsonArray().apply { repeat(n){i ->
            add(JsonObject().apply {
                addProperty("awb","S261226%03d".format(i+1));addProperty("orderId","ORD-261226-%03d".format(i+1))
                addProperty("postal","760144");addProperty("address","SYNTHETIC ADDRESS Singapore 760144")
                addProperty("customer","SYNTHETIC ${i+1}");addProperty("phone","+6580000000")
                addProperty("payment",listOf("COD","PAYNOW","PAYLATER")[i%3]);addProperty("amount","55.00")
                addProperty("seller","TEST");addProperty("notes","TEST ONLY")
                add("items",JsonArray().apply{add(JsonObject().apply{
                    addProperty("qty",2);addProperty("product","TEST PRODUCT");addProperty("variant","L / GREY")
                })})
            })
        }})
    }
    @Test fun importsFiftyParcelsDistinctIdsAndPreservesCustomerPayment() {
        val out=decodeDeliveryBatch914(fixture().toString(),id,fp,now)
        assertEquals(50,out.orders.size)
        assertEquals(50,out.orders.map{it.orderId}.distinct().size)
        assertEquals(1,out.orders.map{it.postalCode}.distinct().size)
        assertEquals("PAYLATER",out.orders[2].paymentStatus)
        assertEquals("PayLater",orderPayment(out.orders[2]))
        assertTrue(out.orders[0].originalMessage!!.contains("AWB: S261226001"))
        assertTrue(out.orders[0].originalMessage!!.contains("TEST PRODUCT"))
        assertEquals(woodlandsStartLocation,out.start)
        assertEquals(tuasEndLocation,out.end.location)
    }
    @Test fun onlyExactTrustedHttpsLinkAccepted() {
        assertEquals(id,deliveryBatchId914("$origin/d/$id",origin))
        for (bad in listOf("http://sg-delivery-link-testing.example-account.workers.dev/d/$id",
            "https://wrong.example/d/$id","$origin/d/$id?secret=x","$origin/d/$id#x","$origin.invalid/d/$id")) {
            assertTrue(runCatching{deliveryBatchId914(bad,origin)}.isFailure)
        }
    }
    @Test fun incomingAppLinkRequiresExactTrustedHostAndOpaqueId() {
        val link="https://sg-delivery-link-testing.izzyan-fenester.workers.dev/d/$id"
        assertEquals(link, verifiedIncomingDeliveryLink915(link))
        assertNull(verifiedIncomingDeliveryLink915(link+"?other=1"))
        assertNull(verifiedIncomingDeliveryLink915(link.replace("https:", "http:")))
        assertNull(verifiedIncomingDeliveryLink915(link.replace(".workers.dev", ".workers.dev.example")))
        assertNull(verifiedIncomingDeliveryLink915(link.dropLast(1)))
    }
    @Test fun wrongDeviceDuplicateExpiredAndMalformedOrdersFailClosed() {
        assertTrue(runCatching{decodeDeliveryBatch914(fixture().toString(),id,"b".repeat(64),now)}.isFailure)
        val expired=fixture().apply{addProperty("expires",now-1)}
        assertTrue(runCatching{decodeDeliveryBatch914(expired.toString(),id,fp,now)}.isFailure)
        val duplicate=fixture(2).apply{getAsJsonArray("orders")[1].asJsonObject.addProperty("awb","S261226001")}
        assertTrue(runCatching{decodeDeliveryBatch914(duplicate.toString(),id,fp,now)}.isFailure)
        val wrongPostal=fixture(1).apply{getAsJsonArray("orders")[0].asJsonObject.addProperty("postal","330068")}
        assertTrue(runCatching{decodeDeliveryBatch914(wrongPostal.toString(),id,fp,now)}.isFailure)
        assertTrue(runCatching{decodeDeliveryBatch914(fixture(51).toString(),id,fp,now)}.isFailure)
    }
}
