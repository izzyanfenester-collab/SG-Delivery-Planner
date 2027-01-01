package com.izzyan.sgdeliveryplanner
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import kotlinx.coroutines.runBlocking
class Upgrade923Test {
    @Test fun persist(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val id=runBlocking{LiveTraffic909(ctx).deviceId()}
        assertEquals(64,id.length)
        val db=androidx.room.Room.databaseBuilder(ctx,PlannerDb::class.java,"planner.db").build()
        val row=SavedRoute("upgrade911","{}", "2026-12-22")
        val prefs=ctx.getSharedPreferences("traffic909",0)
        if(InstrumentationRegistry.getArguments().getString("phase")=="before"){
            runBlocking{db.dao().save(row)}
            assertTrue(prefs.edit().putString("probe",id).putLong("last.$id",123456L).putBoolean("enabled",false).commit())
        }else{
            assertEquals(prefs.getString("probe",null),id)
            assertEquals(123456L,prefs.getLong("last.$id",0))
            assertFalse(LiveTraffic909(ctx).enabled)
            assertEquals(row,runBlocking{db.dao().route(row.id)})
        }
        db.close()
    }

    @Test fun pairingPaymentAndProofPersist(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val phase=InstrumentationRegistry.getArguments().getString("phase")
        val fixture=PaymentRecord("2026-10-26", 3, "10.00", "30.00", "3.00", "2.00", "35.00")
        val proofId="delivery_upgrade921.jpg"
        val proof=java.io.File(java.io.File(ctx.filesDir,"order_proofs"),proofId)
        val prefs=ctx.getSharedPreferences("upgrade921_probe",0)
        val storage=RunnerLiveStorage(ctx)
        if(phase=="before"){
            // This runs against the actual signed B922 APK, exercising its existing encrypted store.
            val raw="""{"config":{"project":"demo-upgrade921","apiKey":"synthetic-key"},"uid":"runner-old","refresh":"synthetic-refresh","seller":"seller-old","pendingInvite":"","cursor":"2027-01-01T00:00:00Z","seen":["packet-old"],"routes":{"route-old":"digest-old"},"sent":{"status-old":"sha-old"},"last":"2027-01-01T00:00:00Z","notice":"fixture","paymentCursor":"2027-01-01T00:03:00Z","paymentSeen":["payment-old"]}"""
            storage.save(sellerGson.fromJson(raw,RunnerLiveState::class.java))
            assertTrue(PaymentLedger(ctx).append(fixture))
            assertTrue(proof.parentFile!!.mkdirs() || proof.parentFile!!.isDirectory)
            val bitmap=android.graphics.Bitmap.createBitmap(4,4,android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.BLUE)
            proof.outputStream().use { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,90,it)) }
            bitmap.recycle()
            assertTrue(prefs.edit().putString("proofSha",sellerSHA(proof.readBytes())).commit())
        }
        val legacy=storage.load()
        assertEquals("runner-old",legacy.uid)
        assertEquals("seller-old",legacy.seller)
        assertEquals("synthetic-refresh",legacy.refresh)
        assertEquals("2027-01-01T00:00:00Z",legacy.cursor)
        assertEquals(setOf("packet-old"),legacy.seen)
        assertEquals(mapOf("route-old" to "digest-old"),legacy.routes)
        assertEquals(mapOf("status-old" to "sha-old"),legacy.sent)
        assertEquals(listOf(fixture),PaymentLedger(ctx).read())
        val storedProof=OrderProofStore(ctx).file(proofId)
        assertNotNull(storedProof)
        assertEquals(prefs.getString("proofSha",null),sellerSHA(storedProof!!.readBytes()))
        assertEquals("2027-01-01T00:03:00Z",legacy.paymentCursor)
        assertEquals(setOf("payment-old"),legacy.paymentSeen)
        if(phase!="before"){
            assertTrue(legacy.owners.isEmpty())
            assertFalse(legacy.unpairPending)
            val detached=detachedLiveState(legacy)
            assertEquals("seller-old",detached.owners["route-old"])
            assertEquals("",detached.seller)
            assertTrue(detached.sent.isEmpty())
            assertEquals(listOf(fixture),PaymentLedger(ctx).read())
            assertNotNull(OrderProofStore(ctx).file(proofId))
        }
    }
}
