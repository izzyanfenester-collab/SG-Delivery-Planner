package com.izzyan.sgdeliveryplanner

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.math.BigDecimal
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Reconstruct only the old title line for comparison with the existing
// full-image B905 fingerprints. This helper is excluded from the APK.
internal fun renderReportWithOriginalHeader(app: Context, stop: Stop, index: Int): Bitmap {
    val time = deliveryReportGeneratedTime(stop, LocalDateTime.of(2026,12,20,11,11))
    val report = singleDeliveryReportText(stop,index,time)
    val prefix = "Delivery Report\n${stop.place.postal}\n"
    assertTrue(report.startsWith(prefix))
    val old = "Delivery Report\nStop ${index + 1} · ${stop.place.postal}\n" + report.removePrefix(prefix)
    val store = OrderProofStore(app)
    val payment = store.file(stop.order?.paymentProofFileId)?.let { store.decode(it,1024) }
    val delivery = store.file(stop.order?.proofFileId)?.let { store.decode(it,1024) }
    try {
        val view = SingleDeliveryReportView(app,old,reportStatusBadge(stop.status),
            paymentModeBadge(stop.order),payment,delivery)
        val bitmap = Bitmap.createBitmap(1080,view.reportHeight,Bitmap.Config.ARGB_8888)
        view.layout(0,0,bitmap.width,bitmap.height)
        view.draw(Canvas(bitmap))
        return bitmap
    } finally {
        payment?.recycle()
        delivery?.recycle()
    }
}

internal fun assertOnlyPostalRowChanged(before: Bitmap, after: Bitmap) {
    assertEquals(before.width,after.width)
    assertEquals(before.height,after.height)
    val a = IntArray(before.width)
    val b = IntArray(after.width)
    var changed = 0
    for (y in 0 until before.height) {
        before.getPixels(a,0,a.size,0,y,a.size,1)
        after.getPixels(b,0,b.size,0,y,b.size,1)
        if (a.contentEquals(b)) continue
        for (x in a.indices) if (a[x] != b[x]) {
            // Only the old "p" descender casts a shadow below the header.
            // The B905 API 35 render shows a fading 1-3 level difference there.
            val header = x in 52..455 && y in 140..198
            val shadow = x in 128..149 && y in 199..204 && (0..24 step 8).all { shift ->
                val old = (a[x] ushr shift) and 255
                val new = (b[x] ushr shift) and 255
                new - old in 0..4
            }
            if (!header && !shadow) fail("Unexpected change at ($x,$y)")
            changed++
        }
    }
    assertTrue("Old header still visible", changed > 0)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="w400dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeliveryReportPostal906Test {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val cases = mapOf(1 to "544311",2 to "681234",10 to "012345",25 to "750321",50 to "820456")
    private val timestamp = "2026-12-20T11:11:00"
    private val generated = "20 Dec 2026, 11:11 AM"
    private val output = File("build/reports/b906").apply { mkdirs() }

    @Before fun resetTestFileProvider() {
        // Robolectric creates a new application cache directory per test.
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible=true }
        (cache.get(null) as MutableMap<*,*>).clear()
    }

    private fun sample(postal: String, status: String, mode: String?, id: String): Stop {
        val address = "Blk 100 Sample Street #01-01 S($postal)"
        val order = CustomerOrder(orderId=id,postalCode=postal,customerName="Sample Customer",
            phoneNumber="+6500000000",fullAddress=address,parcelPrice=BigDecimal("50.00"),paymentStatus=mode)
        return Stop(Place(postal,1.35,103.8,"100","Test",address),
            Leg(1.0,120.0,0.0),timestamp,timestamp,1.0,status=status,
            completedAt=if (status=="DELIVERED") timestamp else null,reviewedAt=timestamp,
            holdReason=if (normalizedStatus(status)=="ON_HOLD") "No answer" else null,
            holdNote=if (normalizedStatus(status)=="ON_HOLD") "Retry tomorrow" else null,
            orderId=id,order=order)
    }

    @Test fun allStatusesAndModesKeepOnlyPostalOnTheSecondLine() {
        var count=0
        for ((number,postal) in cases) for (status in listOf("DELIVERED","ON_HOLD","PENDING","SKIPPED","COMPLETED","ON HOLD"))
            for (mode in listOf("PAYNOW","COD",null)) {
                val s=sample(postal,status,mode,"order-$number")
                val text=singleDeliveryReportText(s,number-1,generated)
                val expected=buildString {
                    appendLine("Delivery Report")
                    appendLine(postal)
                    appendLine("Customer : Sample Customer")
                    appendLine("Phone : +65 0000 0000")
                    appendLine("Address : Blk 100 Sample Street #01-01 S($postal)")
                    appendLine("Parcel Price : $50.00")
                    if (status=="ON_HOLD" || status=="ON HOLD") appendLine("On hold: No answer • Retry tomorrow")
                    appendLine("Report generated: $generated (Singapore)")
                }
                assertEquals(expected,text)
                assertEquals(text,singleDeliveryReportText(s,99,generated))
                assertEquals(postal,singleDeliveryReportText(s.copy(order=null),number-1,generated).lines()[1])
                count++
            }
        assertEquals(90,count)
        println("B906 postal-only text checks: $count")
    }

    @Test fun sellerAwbUsesExactParcelAndAppearsInPreviewHistoryAndSharedPng() {
        val raw = requireNotNull(javaClass.getResourceAsStream("/b916-demo-seller-route.json")).use { it.readBytes() }
        val imported = readSellerRoute(raw)
        val plan = createSellerPlan(imported, LocalDateTime.parse("2027-01-01T09:00:00"), 8, "Normal", "3.60")
        val checked = plan.copy(stops = plan.stops.map { it.copy(status="DELIVERED", completedAt=timestamp) })
        val saved = PlanJson.decode(PlanJson.encode(checked))
        assertTrue(saved.stops.groupBy { it.place.postal }.values.any { it.size > 1 })
        for ((i, s) in saved.stops.withIndex()) {
            val awb = imported.route.parcels[i].awb
            val text = singleDeliveryReportText(s, i, generated)
            assertEquals(listOf("Delivery Report", s.place.postal, "AWB : $awb"), text.lines().take(3))
            assertEquals(1, text.lines().count { it.startsWith("AWB :") })
            assertFalse(singleDeliveryReportText(s.copy(order=s.order!!.copy(sellerAwb=null)),i,generated).contains("AWB :"))
            val preview = generateSingleDeliveryReport(app,checked.stops[i],i)
            val history = generateSingleDeliveryReport(app,s,i)
            assertArrayEquals(preview.readBytes(),history.readBytes())
            val share = singleDeliveryShareIntent(app,history)
            val uri = requireNotNull(share.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertArrayEquals(history.readBytes(),requireNotNull(app.contentResolver.openInputStream(uri)).use { it.readBytes() })
            val rendered = BitmapFactory.decodeFile(history.absolutePath)
            val withoutAwb = BitmapFactory.decodeFile(generateSingleDeliveryReport(app,s.copy(order=s.order!!.copy(sellerAwb=null)),i).absolutePath)
            assertEquals(1080,rendered.width)
            assertTrue("AWB line should enlarge or preserve layout", rendered.height >= withoutAwb.height)
            assertFalse("AWB must change rendered image", rendered.sameAs(withoutAwb))
            if (i==0) history.copyTo(File("build/reports/b917-awb-report.png"),overwrite=true)
            rendered.recycle(); withoutAwb.recycle()
        }
        assertEquals(PlanJson.encode(checked),PlanJson.encode(saved))
    }

    @Test fun historyAndShareUseIdenticalPngWithoutChangingSavedStops() {
        // Public CI uses a bundled image as test proof. No customer photos or personal details.
        val file=File(app.cacheDir,"sample-proof.png")
        app.resources.openRawResource(R.drawable.delivery_icon).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        val store=OrderProofStore(app)
        val proof=store.import(Uri.fromFile(file),ProofKind.DELIVERY)
        val stops=(1..50).map { n ->
            val postal=cases[n] ?: (310000+n).toString()
            val status=when(n) {2 -> "ON_HOLD"; 25 -> "PENDING"; 50 -> "SKIPPED"; else -> "DELIVERED"}
            val s=sample(postal,status,if (n==1 || n==25) "PAYNOW" else "COD","order-$n")
            val order=requireNotNull(s.order)
            when (n) {
                1 -> s.copy(order=order.copy(proofFileId=proof))
                2 -> s.copy(order=order.copy(paymentProofFileId=proof))
                10 -> s.copy(order=order.copy(paymentProofFileId=proof,proofFileId=proof))
                else -> s
            }
        }
        val plan=Plan("report-test",timestamp,timestamp,10,"Normal",stops,Leg(0.0,0.0,0.0),timestamp,emptyList())
        val saved=PlanJson.encode(plan)
        val restored=PlanJson.decode(saved)
        val snapshot=PlanJson.encode(restored)
        val summary=buildSummaryReport(restored)
        for ((n,postal) in cases) {
            val i=n-1
            val stop=restored.stops[i]
            assertEquals("order-$n",stop.orderId)
            assertEquals(postal,stop.place.postal)
            val preview=generateSingleDeliveryReport(app,plan.stops[i],i)
            val history=generateSingleDeliveryReport(app,stop,i)
            val png=preview.readBytes()
            assertArrayEquals(png,history.readBytes())
            val share=singleDeliveryShareIntent(app,history)
            assertEquals(Intent.ACTION_SEND,share.action)
            assertEquals("image/png",share.type)
            val uri=requireNotNull(share.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertEquals(uri,share.clipData!!.getItemAt(0).uri)
            val shared=requireNotNull(app.contentResolver.openInputStream(uri)).use { it.readBytes() }
            assertArrayEquals(png,shared)
            val actual=BitmapFactory.decodeFile(history.absolutePath)
            val prior=renderReportWithOriginalHeader(app,stop,i)
            assertOnlyPostalRowChanged(prior,actual)
            assertEquals(1080,actual.width)
            File(output,"Delivery-Report-$postal.png").writeBytes(png)
            File(output,"Original-$postal.png").outputStream().use {
                assertTrue(prior.compress(Bitmap.CompressFormat.PNG,100,it))
            }
            println("B906 stop=$n postal=$postal preview=history=share pixelsOutsideHeader=unchanged size=${actual.width}x${actual.height}")
            prior.recycle()
            actual.recycle()
        }
        assertEquals(snapshot,PlanJson.encode(restored))
        assertEquals(saved,PlanJson.encode(plan))
        assertEquals(summary,buildSummaryReport(restored))
        store.delete(proof)
    }
}
