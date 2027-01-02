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

    @Test fun compactSellerCodAndPayNowReportsRetainPriceStampsProofAndSavedPayments() {
        val store = OrderProofStore(app)
        val source = File(app.cacheDir, "b925-synthetic-proof.png")
        val marker = Bitmap.createBitmap(160, 200, Bitmap.Config.ARGB_8888)
        marker.eraseColor(android.graphics.Color.CYAN)
        source.outputStream().use { assertTrue(marker.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        marker.recycle()
        val paymentProof = store.import(Uri.fromFile(source), ProofKind.PAYMENT)
        val deliveryProof = store.import(Uri.fromFile(source), ProofKind.DELIVERY)
        val at = "2027-01-02T02:00:00Z"
        try {
            for (mode in listOf("COD", "PAYNOW")) {
                val original = sample("460011", "DELIVERED", mode, "B925-$mode")
                val raw = original.order!!.copy(
                    sellerAwb = if (mode == "COD") "S270102001" else "S270102002",
                    sellerSequence = if (mode == "COD") 1 else 2,
                    parcelPrice = BigDecimal("55.00"),
                    paymentProofFileId = if (mode == "COD") paymentProof else null,
                    proofFileId = deliveryProof
                )
                for (received in listOf(null, 0L, 2000L)) {
                    val order = raw.copy(sellerPayment = received?.let {
                        SellerPaymentState(mode, 5500, it, false, at)
                    })
                    val stop = original.copy(order = order)
                    val plan = Plan("b925-$mode", timestamp, timestamp, 10, "Normal",
                        listOf(stop), Leg(0.0, 0.0, 0.0), timestamp, emptyList())
                    val before = PlanJson.encode(plan)
                    val restored = PlanJson.decode(before).stops.single()
                    val price = "Parcel Price : $55.00"
                    val text = singleDeliveryReportText(restored, 0, generated)
                    val expected = buildString {
                        appendLine("Delivery Report")
                        appendLine("460011")
                        appendLine("AWB : ${order.sellerAwb}")
                        appendLine("Customer : Sample Customer")
                        appendLine("Phone : +65 0000 0000")
                        appendLine("Address : ${raw.fullAddress}")
                        appendLine(price)
                        if (received != null) appendLine("Seller payment as last synced")
                        appendLine("Report generated: $generated (Singapore)")
                    }
                    assertEquals(expected, text)
                    for (forbidden in listOf("COD TO COLLECT", "PAYMENT PENDING", "Outstanding:")) {
                        assertFalse(text.contains(forbidden))
                    }
                    assertEquals(if (mode == "COD") "Cash On Delivery" else "PayNow", paymentModeBadge(order)?.label)
                    assertEquals(5500L - (received ?: 0L), sellerOutstanding(order))
                    assertFalse(sellerConfirmedPaid(order))
                    assertEquals(if (mode == "COD") 5500L - (received ?: 0L) else 0L, collectionSnapshot(order).cents)
                    assertEquals(order.proofFileId, restored.order!!.proofFileId)
                    assertEquals(order.paymentProofFileId, restored.order!!.paymentProofFileId)
                    if (received == null) {
                        // Exercise the actual PNG generation and FileProvider sharing, with
                        // the same synthetic proof for both preview and re-opened history.
                        val preview = generateSingleDeliveryReport(app, stop, 0)
                        val history = generateSingleDeliveryReport(app, restored, 0)
                        assertArrayEquals(preview.readBytes(), history.readBytes())
                        val intent = singleDeliveryShareIntent(app, history)
                        val uri = requireNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                        assertArrayEquals(preview.readBytes(), app.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
                        val image = requireNotNull(BitmapFactory.decodeFile(preview.absolutePath))
                        assertEquals(1080, image.width)
                        assertTrue(image.height > 600)
                        // Both reports must contain the cyan proof pixels in the actual bitmap.
                        assertTrue((0 until image.height step 8).any { y ->
                            (0 until image.width step 8).any { x -> image.getPixel(x, y).let { pixel -> android.graphics.Color.red(pixel) < 20 && android.graphics.Color.green(pixel) > 235 && android.graphics.Color.blue(pixel) > 235 } }
                        })
                        image.recycle()
                        preview.copyTo(File("build/reports/b925-${mode.lowercase()}-report.png"), overwrite = true)
                    }
                    assertEquals(before, PlanJson.encode(plan))
                }
            }
            val base = sample("460011", "DELIVERED", "COD", "QA")
            val confirmed = base.copy(order = base.order!!.copy(sellerAwb = "QA001",
                sellerPayment = SellerPaymentState("PAYNOW", 5000L, 5000L, true, at)))
            assertTrue(singleDeliveryReportText(confirmed, 0, generated).contains("Payment confirmed by seller; no collection."))
            assertEquals("PayNow", paymentModeBadge(confirmed.order)?.label)
            val later = base.copy(order = base.order!!.copy(sellerAwb = "QA002",
                sellerPayment = SellerPaymentState("PAYLATER", 5000L, 0L, false, at)))
            assertTrue(singleDeliveryReportText(later, 0, generated).contains("PAYLATER · seller collection pending"))
            assertTrue(singleDeliveryReportText(later, 0, generated).contains("Outstanding: S$50.00"))
        } finally {
            store.delete(paymentProof)
            store.delete(deliveryProof)
        }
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
