package com.izzyan.sgdeliveryplanner

import android.app.Application
import android.content.*
import android.content.pm.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import com.google.gson.JsonParser
import java.io.File
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrderProofAndReportTest {
    @org.junit.Before fun resetProviderRoots() {
        // Robolectric assigns a new app cache directory per test, unlike an Android process.
        val cache=androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply {isAccessible=true}
        (cache.get(null) as MutableMap<*,*>).clear()
    }
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun plan(): Plan {
        val place=Place("650417",1.35,103.8,"417","Area","OneMap address")
        val p=schedule(listOf(place,place),List(3){Leg(1.0,120.0,0.0)},LocalDateTime.of(2026,10,10,10,0),8,"Normal",emptyList())
        return p.copy(stops=p.stops.mapIndexed { i,s -> s.copy(orderId="order-$i",order=CustomerOrder(orderId="order-$i",postalCode=place.postal,customerName=if(i==0) "Helen" else "OtherCustomer",phoneNumber=if(i==0) "+6583836087" else "+6581984289",fullAddress=if(i==0) "Helen Unit #10-288" else "Other address",parcelPrice=java.math.BigDecimal(if(i==0) "55.00" else "99.00"),paymentStatus="COD")) })
    }
    private fun image(color:Int):File {
        val file=File(app.cacheDir,"source-$color.png")
        val bitmap=Bitmap.createBitmap(80,120,Bitmap.Config.ARGB_8888).apply {eraseColor(color)}
        file.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}; bitmap.recycle()
        return file
    }
    @Test fun bothProofsPersistIndependentlyForExactOrderAndSurviveStatusTransitions() {
        val original=plan()
        val payment=updateOrderProof(original,"order-0",ProofKind.PAYMENT,"payment_one.jpg","2026-10-10T10:00:00")
        val both=updateOrderProof(payment,"order-0",ProofKind.DELIVERY,"delivery_one.jpg","2026-10-10T10:01:00")
        assertEquals(original.stops[1],both.stops[1]); assertEquals("PENDING",both.stops[0].status)
        val replaced=updateOrderProof(both,"order-0",ProofKind.PAYMENT,"payment_two.jpg","2026-10-10T10:02:00")
        assertEquals("delivery_one.jpg",replaced.stops[0].order!!.proofFileId)
        val replacedDelivery=updateOrderProof(replaced,"order-0",ProofKind.DELIVERY,"delivery_two.jpg","2026-10-10T10:03:00")
        assertEquals("payment_two.jpg",replacedDelivery.stops[0].order!!.paymentProofFileId)
        for(action in listOf("DELIVERED","ON_HOLD","SKIP")) {
            val restored=PlanJson.decode(PlanJson.encode(reviewStop(replacedDelivery,action,"2026-10-10T10:04:00","Other","Note")))
            assertEquals(replacedDelivery.stops[0].order,restored.stops[0].order)
            assertEquals(original.stops[1].order,restored.stops[1].order)
        }
    }
    @Test fun legacyDecodeUsesStableSeparateIdsAndWorksWithoutCustomerFields() {
        val root=JsonParser.parseString(PlanJson.encode(plan())).asJsonObject
        root.getAsJsonArray("stops").forEach {it.asJsonObject.remove("order");it.asJsonObject.remove("orderId")}
        val a=PlanJson.decode(root.toString()); val b=PlanJson.decode(root.toString())
        assertEquals(a.stops.map{it.orderId},b.stops.map{it.orderId});assertEquals(2,a.stops.map{it.orderId}.distinct().size)
        assertNull(a.stops[0].order); assertEquals("OneMap address",customerAddress(a.stops[0]))
        assertTrue(generateSingleDeliveryReport(app,a.stops[0],0).length()>0)
    }
    @Test fun imageStorageOwnsTheCopyAndRejectsUnsafeFileIdsAndInvalidReplacement() {
        val store=OrderProofStore(app);val source=image(Color.RED)
        val id=store.import(Uri.fromFile(source),ProofKind.PAYMENT)
        source.delete(); assertTrue(store.file(id)!!.length()>0)
        assertNull(store.file("../outside.jpg"));assertNull(store.file("/tmp/photo.jpg"))
        val bad=File(app.cacheDir,"bad.txt").apply{writeText("not an image")}
        try {store.import(Uri.fromFile(bad),ProofKind.PAYMENT);fail("Invalid image accepted")}catch(_:Exception){}
        assertNotNull(store.file(id)); assertTrue(store.decode(store.file(id)!!,256)!!.width>0)
    }
    @Test fun deliveredHistoryReportKeepsOriginalDateAndTimeAcrossRepeatedOpens() {
        val original = plan().stops[0].copy(
            status = "DELIVERED", completedAt = "2026-10-29T19:01:00",
            reviewedAt = "2026-10-29T19:01:00"
        )
        val saved = PlanJson.decode(PlanJson.encode(plan().copy(stops = listOf(original))))
            .stops[0]
        val firstOpen = deliveryReportGeneratedTime(saved, LocalDateTime.of(2026, 10, 30, 7, 44))
        val laterOpen = deliveryReportGeneratedTime(saved, LocalDateTime.of(2026, 11, 8, 15, 30))
        assertEquals("29 Oct 2026, 7:01 PM", firstOpen)
        assertEquals(firstOpen, laterOpen)
        assertTrue(singleDeliveryReportText(saved, 0, laterOpen)
            .contains("Report generated: 29 Oct 2026, 7:01 PM (Singapore)"))
        // Re-marking an already delivered stop must not reset its recorded time.
        val untouched = reviewStop(plan().copy(stops = listOf(saved), current = 0),
            "DELIVERED", "2026-11-08T15:30:00")
        assertEquals(saved.completedAt, untouched.stops[0].completedAt)
    }

    @Test fun historyReportUsesReviewedTimeAndNeverFabricatesMissingDeliveredTime() {
        val stop = plan().stops[0]
        val reviewed = stop.copy(status = "ON_HOLD", reviewedAt = "2026-10-29T20:22:00")
        assertEquals("29 Oct 2026, 8:22 PM",
            deliveryReportGeneratedTime(reviewed, LocalDateTime.of(2026, 11, 10, 8, 0)))
        val legacyDelivered = stop.copy(status = "DELIVERED", completedAt = null)
        assertEquals("Original time not recorded",
            deliveryReportGeneratedTime(legacyDelivered, LocalDateTime.of(2026, 11, 10, 8, 0)))
        val newPending = stop.copy(status = "PENDING")
        assertEquals("10 Nov 2026, 8:00 AM",
            deliveryReportGeneratedTime(newPending, LocalDateTime.of(2026, 11, 10, 8, 0)))
    }

    @Test fun reportContainsActualBothImagesAndOnlySelectedCustomerAndUsesPngShareIntent() {
        val store=OrderProofStore(app)
        val payment=store.import(Uri.fromFile(image(Color.RED)),ProofKind.PAYMENT)
        val delivery=store.import(Uri.fromFile(image(Color.BLUE)),ProofKind.DELIVERY)
        val stop=plan().stops[0].copy(status="DELIVERED",completedAt="2026-10-10T10:30:00",order=plan().stops[0].order!!.copy(paymentProofFileId=payment,proofFileId=delivery))
        val text=singleDeliveryReportText(stop,0,"10 Oct 2026, 10:35 AM")
        assertFalse(text.contains("Runner Route Planning")); assertTrue(text.startsWith("Delivery Report\n")); assertFalse(text.contains("Payment Mode")); assertFalse(text.contains("\n\n"));
        assertTrue(text.contains("Helen"));assertTrue(text.contains("$55.00"));assertFalse(text.contains("Cash On Delivery"));assertFalse(text.contains(" · DELIVERED"))
        assertFalse(text.contains("OtherCustomer"));assertFalse(text.contains("+65 8198"));assertFalse(text.contains("Other address"));assertFalse(text.contains("$99.00"))
        for (removed in listOf("Planned arrival", "Updated ETA", "Actual / Delivered", "Distance from previous stop"))
            assertFalse("Removed report field: $removed", text.contains(removed))
        val file=generateSingleDeliveryReport(app,stop,0)
        val png=BitmapFactory.decodeFile(file.path)
        assertEquals(1080,png.width)
        // The shared PNG is the only report asset displayed by preview and shared through Android.
        // Compact title, unchanged body fonts, wrapped address and two aligned proof images.
        assertEquals(48f,DeliveryReportTypography.bodyPx)
        assertEquals(DeliveryReportTypography.statusPx,DeliveryReportTypography.titlePx)
        assertEquals(45f,DeliveryReportTypography.proofPx)
        assertEquals(46.5f,DeliveryReportTypography.statusPx)
        assertTrue("Compact 1.5x report must include both photos",png.height > 1000)
        var red=false;var blue=false; var redY=-1; var blueY=-1; var redX=-1; var blueX=-1
        val pageBackground = png.getPixel(0, 0)
        assertTrue("Report backdrop must stay dark enough for readable text",
            Color.red(pageBackground) < 80 &&
                Color.green(pageBackground) < 100 &&
                Color.blue(pageBackground) < 130)
        // The COD logo is red too; scan only the lower proof-photo section.
        for(y in (png.height / 2) until png.height step 8) for(x in 0 until png.width step 8) {
            val pixel=png.getPixel(x,y)
            if(Color.red(pixel)>200 && Color.green(pixel)<50 && Color.blue(pixel)<50) { red=true; if(redY<0) {redY=y;redX=x} }
            if(Color.blue(pixel)>200 && Color.red(pixel)<50) { blue=true; if(blueY<0) {blueY=y;blueX=x} }
        }
        assertEquals("Proofs must occupy the same row",redY,blueY); assertTrue(redX < blueX)
        png.recycle();assertTrue("Payment image missing",red);assertTrue("Delivery image missing",blue)
        val intent=singleDeliveryShareIntent(app,file)
        assertEquals("image/png",intent.type);assertEquals(Intent.ACTION_SEND,intent.action)
        assertNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM));assertNotNull(intent.clipData)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(file.name.endsWith(".png"))
    }

    @Test fun importedOrdersUseCompact893ReportAndKeepOriginalDetailsInHistory() {
        val originalMessage = """
            10 - ORDER SYNTHETIC BLOUSE:
            Name: Sample Customer
            FB: Synthetic Facebook Name
            CS: Synthetic Agent
            Address: Blk 123 Sample Road #05-35 Singapore 733894
            WhatsApp no.:
            http.//wa.me/+6580000000
            Item Color & Size:
            Size 3XL
            • Sage green - 1
            Facebook Page: Synthetic Shop
            Total: ${'
        val base = plan().stops[0]
        fun report(mode: String, status: String): Bitmap {
            val stop = base.copy(
                status = status,
                holdReason = if (status == "ON_HOLD") "Customer not home | No answer" else null,
                order = base.order!!.copy(paymentStatus = mode)
            )
            return BitmapFactory.decodeFile(generateSingleDeliveryReport(app, stop, 0).absolutePath)
        }
        fun countStatusArtwork(bitmap: Bitmap, status: String): Int {
            var count = 0
            for (y in 40 until minOf(250, bitmap.height) step 2)
                for (x in 780 until minOf(1040, bitmap.width) step 2) {
                    val pixel = bitmap.getPixel(x,y)
                    val r=Color.red(pixel); val g=Color.green(pixel); val b=Color.blue(pixel)
                    val matches = when(status) {
                        "DELIVERED" -> g>150 && g>r*2 && g>b*2
                        "ON_HOLD" -> r>150 && g<100 && b<100
                        else -> r>170 && g>75 && g<r*.8 && b<80
                    }
                    if(matches) count++
                }
            return count
        }
        // Confirm that report rendering uses the actual graphic colors, not the
        // obsolete solid-purple / yellow payment capsules. These tests contain
        // no proof photos, keeping the badge scan region unambiguous.
        fun countBrandPixels(bitmap: Bitmap, payNow: Boolean): Int {
            var count = 0
            for (y in 275 until minOf(bitmap.height, 850) step 2)
                for (x in 790 until minOf(bitmap.width, 1035) step 2) {
                    val pixel = bitmap.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    val matches = if (payNow) {
                        r in 80..245 && b in 65..235 && g < 130 && b > g + 30
                    } else {
                        r > 165 && g < 120 && b < 125
                    }
                    if (matches) count++
                }
            return count
        }
        val delivered = report("PAYNOW","DELIVERED")
        assertTrue("Attached green DELIVERED artwork missing top-right",countStatusArtwork(delivered,"DELIVERED")>500)
        assertTrue("Premium PayNow wordmark missing from Delivery Report PNG",
            countBrandPixels(delivered, payNow = true) > 40)
        delivered.recycle()
        val held = report("COD","ON_HOLD")
        assertTrue("Attached red ON HOLD artwork missing top-right",countStatusArtwork(held,"ON_HOLD")>500)
        assertTrue("Premium red COD logo missing from Delivery Report PNG",
            countBrandPixels(held, payNow = false) > 40)
        held.recycle()
        val pending = report("COD","PENDING")
        assertTrue("Attached orange PENDING artwork missing top-right",countStatusArtwork(pending,"PENDING")>500)
        pending.recycle()
        assertEquals("PayNow",paymentModeBadge(base.order!!.copy(paymentStatus="PAYNOW"))!!.label)
        assertEquals("Cash On Delivery",paymentModeBadge(base.order!!.copy(paymentStatus="COD"))!!.label)
        assertEquals("Delivered",reportStatusBadge("DELIVERED").label)
        assertEquals("On Hold",reportStatusBadge("ON_HOLD").label)
    }
    @Test fun roomReopenRetainsCustomerBothProofsAndFilesAfterDelivered() = kotlinx.coroutines.runBlocking {
        val store=OrderProofStore(app)
        val id=store.import(Uri.fromFile(image(Color.GREEN)),ProofKind.DELIVERY)
        val updated=updateOrderProof(updateOrderProof(plan(),"order-0",ProofKind.PAYMENT,id,"2026-10-10T10:00:00"),"order-0",ProofKind.DELIVERY,id,"2026-10-10T10:01:00")
        val delivered=reviewStop(updated,"DELIVERED","2026-10-10T10:02:00")
        Repository(app).save(delivered)
        val reopened=Repository(app)
        val loaded=reopened.decode(reopened.dao.route(delivered.id)!!)
        assertEquals(delivered.stops[0].order,loaded.stops[0].order)
        assertEquals("DELIVERED",loaded.stops[0].status)
        assertEquals("Helen Unit #10-288",customerAddress(loaded.stops[0]))
        assertNotNull(OrderProofStore(app).file(loaded.stops[0].order!!.proofFileId))
        assertEquals("OtherCustomer",loaded.stops[1].order!!.customerName)
    }
    @Test fun businessWhatsAppUsesExactPhoneWithoutContextAndHandlesMissingApp() {
        val intent=customerWhatsAppIntent("9152 5714",WhatsAppChoice.BUSINESS)
        assertEquals("com.whatsapp.w4b",intent.`package`)
        assertEquals("https://wa.me/6591525714",intent.data.toString())
        assertNull(intent.extras); assertNull(intent.data!!.query)
        assertFalse(openCustomerWhatsApp(app,"9152 5714",WhatsAppChoice.BUSINESS))
        assertEquals("WhatsApp Business is not installed.",ShadowToast.getTextOfLatestToast())
    }
    @Test fun whatsappDefaultPersistsAndAskEveryTimeRestoresChooser() {
        val prefs=WhatsAppPreferences(app)
        assertNull(prefs.default)
        prefs.updateDefault(WhatsAppChoice.BUSINESS)
        assertEquals(WhatsAppChoice.BUSINESS,WhatsAppPreferences(app).default)
        customerWhatsAppIntent("91525714",WhatsAppChoice.PERSONAL) // Just once has no preference mutation.
        assertEquals(WhatsAppChoice.BUSINESS,prefs.default)
        assertFalse(openCustomerWhatsApp(app,"91525714",prefs.default!!))
        assertEquals(WhatsAppChoice.BUSINESS,WhatsAppPreferences(app).default)
        prefs.updateDefault(null)
        assertNull(WhatsAppPreferences(app).default)
    }
    @Test fun whatsappTargetsExactPhoneAndNeverPrefillsMessageAndMissingAppIsSafe() {
        val intent=customerWhatsAppIntent("+65 8383 6087")
        assertEquals("com.whatsapp",intent.`package`);assertEquals("https://wa.me/6583836087",intent.data.toString())
        assertNull(intent.data!!.query);assertNull(intent.extras)
        assertFalse(openCustomerWhatsApp(app,"+6583836087"));assertEquals("WhatsApp is not installed.",ShadowToast.getTextOfLatestToast())
        Shadows.shadowOf(app.packageManager).addResolveInfoForIntent(intent,ResolveInfo().apply{activityInfo=ActivityInfo().apply{packageName="com.whatsapp";name="ChatActivity";exported=true}})
        assertTrue(openCustomerWhatsApp(app,"+6583836087"))
        assertEquals("https://wa.me/6583836087",Shadows.shadowOf(app).nextStartedActivity.data.toString())
    }
}
}90 (PAYNOW)
        """.trimIndent()
        val imported = parseCustomerOrders(originalMessage).orders.single()
        assertEquals(originalMessage, imported.originalMessage)
        val store = OrderProofStore(app)
        val payment = store.import(Uri.fromFile(image(Color.RED)), ProofKind.PAYMENT)
        val delivery = store.import(Uri.fromFile(image(Color.BLUE)), ProofKind.DELIVERY)
        val order = imported.copy(paymentProofFileId = payment, proofFileId = delivery)
        val base = plan()
        val stop = base.stops.first().copy(
            place = base.stops.first().place.copy(postal = order.postalCode),
            orderId = order.orderId, order = order,
            status = "DELIVERED", completedAt = "2026-12-12T22:43:00"
        )
        val restored = PlanJson.decode(PlanJson.encode(base.copy(stops = listOf(stop)))).stops.single()
        assertEquals(originalMessage, restored.order!!.originalMessage)
        assertEquals(originalMessage, orderMessageDraft(restored.order!!))
        val legacy = restored.copy(order = restored.order!!.copy(originalMessage = null))
        val generated = deliveryReportGeneratedTime(restored, LocalDateTime.of(2026,12,13,8,0))
        val expected = listOf(
            "Delivery Report", "Stop 1 · 733894", "Customer : Sample Customer",
            "Phone : +65 8000 0000",
            "Address : Blk 123 Sample Road #05-35 Singapore 733894",
            "Parcel Price : ${'
        val base = plan().stops[0]
        fun report(mode: String, status: String): Bitmap {
            val stop = base.copy(
                status = status,
                holdReason = if (status == "ON_HOLD") "Customer not home | No answer" else null,
                order = base.order!!.copy(paymentStatus = mode)
            )
            return BitmapFactory.decodeFile(generateSingleDeliveryReport(app, stop, 0).absolutePath)
        }
        fun countStatusArtwork(bitmap: Bitmap, status: String): Int {
            var count = 0
            for (y in 40 until minOf(250, bitmap.height) step 2)
                for (x in 780 until minOf(1040, bitmap.width) step 2) {
                    val pixel = bitmap.getPixel(x,y)
                    val r=Color.red(pixel); val g=Color.green(pixel); val b=Color.blue(pixel)
                    val matches = when(status) {
                        "DELIVERED" -> g>150 && g>r*2 && g>b*2
                        "ON_HOLD" -> r>150 && g<100 && b<100
                        else -> r>170 && g>75 && g<r*.8 && b<80
                    }
                    if(matches) count++
                }
            return count
        }
        // Confirm that report rendering uses the actual graphic colors, not the
        // obsolete solid-purple / yellow payment capsules. These tests contain
        // no proof photos, keeping the badge scan region unambiguous.
        fun countBrandPixels(bitmap: Bitmap, payNow: Boolean): Int {
            var count = 0
            for (y in 275 until minOf(bitmap.height, 850) step 2)
                for (x in 790 until minOf(bitmap.width, 1035) step 2) {
                    val pixel = bitmap.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    val matches = if (payNow) {
                        r in 80..245 && b in 65..235 && g < 130 && b > g + 30
                    } else {
                        r > 165 && g < 120 && b < 125
                    }
                    if (matches) count++
                }
            return count
        }
        val delivered = report("PAYNOW","DELIVERED")
        assertTrue("Attached green DELIVERED artwork missing top-right",countStatusArtwork(delivered,"DELIVERED")>500)
        assertTrue("Premium PayNow wordmark missing from Delivery Report PNG",
            countBrandPixels(delivered, payNow = true) > 40)
        delivered.recycle()
        val held = report("COD","ON_HOLD")
        assertTrue("Attached red ON HOLD artwork missing top-right",countStatusArtwork(held,"ON_HOLD")>500)
        assertTrue("Premium red COD logo missing from Delivery Report PNG",
            countBrandPixels(held, payNow = false) > 40)
        held.recycle()
        val pending = report("COD","PENDING")
        assertTrue("Attached orange PENDING artwork missing top-right",countStatusArtwork(pending,"PENDING")>500)
        pending.recycle()
        assertEquals("PayNow",paymentModeBadge(base.order!!.copy(paymentStatus="PAYNOW"))!!.label)
        assertEquals("Cash On Delivery",paymentModeBadge(base.order!!.copy(paymentStatus="COD"))!!.label)
        assertEquals("Delivered",reportStatusBadge("DELIVERED").label)
        assertEquals("On Hold",reportStatusBadge("ON_HOLD").label)
    }
    @Test fun roomReopenRetainsCustomerBothProofsAndFilesAfterDelivered() = kotlinx.coroutines.runBlocking {
        val store=OrderProofStore(app)
        val id=store.import(Uri.fromFile(image(Color.GREEN)),ProofKind.DELIVERY)
        val updated=updateOrderProof(updateOrderProof(plan(),"order-0",ProofKind.PAYMENT,id,"2026-10-10T10:00:00"),"order-0",ProofKind.DELIVERY,id,"2026-10-10T10:01:00")
        val delivered=reviewStop(updated,"DELIVERED","2026-10-10T10:02:00")
        Repository(app).save(delivered)
        val reopened=Repository(app)
        val loaded=reopened.decode(reopened.dao.route(delivered.id)!!)
        assertEquals(delivered.stops[0].order,loaded.stops[0].order)
        assertEquals("DELIVERED",loaded.stops[0].status)
        assertEquals("Helen Unit #10-288",customerAddress(loaded.stops[0]))
        assertNotNull(OrderProofStore(app).file(loaded.stops[0].order!!.proofFileId))
        assertEquals("OtherCustomer",loaded.stops[1].order!!.customerName)
    }
    @Test fun businessWhatsAppUsesExactPhoneWithoutContextAndHandlesMissingApp() {
        val intent=customerWhatsAppIntent("9152 5714",WhatsAppChoice.BUSINESS)
        assertEquals("com.whatsapp.w4b",intent.`package`)
        assertEquals("https://wa.me/6591525714",intent.data.toString())
        assertNull(intent.extras); assertNull(intent.data!!.query)
        assertFalse(openCustomerWhatsApp(app,"9152 5714",WhatsAppChoice.BUSINESS))
        assertEquals("WhatsApp Business is not installed.",ShadowToast.getTextOfLatestToast())
    }
    @Test fun whatsappDefaultPersistsAndAskEveryTimeRestoresChooser() {
        val prefs=WhatsAppPreferences(app)
        assertNull(prefs.default)
        prefs.updateDefault(WhatsAppChoice.BUSINESS)
        assertEquals(WhatsAppChoice.BUSINESS,WhatsAppPreferences(app).default)
        customerWhatsAppIntent("91525714",WhatsAppChoice.PERSONAL) // Just once has no preference mutation.
        assertEquals(WhatsAppChoice.BUSINESS,prefs.default)
        assertFalse(openCustomerWhatsApp(app,"91525714",prefs.default!!))
        assertEquals(WhatsAppChoice.BUSINESS,WhatsAppPreferences(app).default)
        prefs.updateDefault(null)
        assertNull(WhatsAppPreferences(app).default)
    }
    @Test fun whatsappTargetsExactPhoneAndNeverPrefillsMessageAndMissingAppIsSafe() {
        val intent=customerWhatsAppIntent("+65 8383 6087")
        assertEquals("com.whatsapp",intent.`package`);assertEquals("https://wa.me/6583836087",intent.data.toString())
        assertNull(intent.data!!.query);assertNull(intent.extras)
        assertFalse(openCustomerWhatsApp(app,"+6583836087"));assertEquals("WhatsApp is not installed.",ShadowToast.getTextOfLatestToast())
        Shadows.shadowOf(app.packageManager).addResolveInfoForIntent(intent,ResolveInfo().apply{activityInfo=ActivityInfo().apply{packageName="com.whatsapp";name="ChatActivity";exported=true}})
        assertTrue(openCustomerWhatsApp(app,"+6583836087"))
        assertEquals("https://wa.me/6583836087",Shadows.shadowOf(app).nextStartedActivity.data.toString())
    }
}
}90.00",
            "Report generated: 12 Dec 2026, 10:43 PM (Singapore)"
        ).joinToString("\n", postfix = "\n")
        assertEquals(expected, singleDeliveryReportText(restored, 0, generated))
        assertEquals(expected, singleDeliveryReportText(legacy, 0, generated))
        val withDetails = BitmapFactory.decodeFile(generateSingleDeliveryReport(app, restored, 0).path)
        val withoutDetails = BitmapFactory.decodeFile(generateSingleDeliveryReport(app, legacy, 0).path)
        try {
            assertTrue("Imported item details must not alter the compact report pixels",
                withDetails.sameAs(withoutDetails))
        } finally {
            withDetails.recycle()
            withoutDetails.recycle()
        }
        val held = restored.copy(status = "ON_HOLD", holdReason = "Synthetic hold", holdNote = "Synthetic note")
        assertTrue(singleDeliveryReportText(held,0,generated).contains("On hold:"))
    }

    @Test fun reportPngKeepsPaymentLogosAndTheThreeApprovedStatusImages() {
        val base = plan().stops[0]
        fun report(mode: String, status: String): Bitmap {
            val stop = base.copy(
                status = status,
                holdReason = if (status == "ON_HOLD") "Customer not home | No answer" else null,
                order = base.order!!.copy(paymentStatus = mode)
            )
            return BitmapFactory.decodeFile(generateSingleDeliveryReport(app, stop, 0).absolutePath)
        }
        fun countStatusArtwork(bitmap: Bitmap, status: String): Int {
            var count = 0
            for (y in 40 until minOf(250, bitmap.height) step 2)
                for (x in 780 until minOf(1040, bitmap.width) step 2) {
                    val pixel = bitmap.getPixel(x,y)
                    val r=Color.red(pixel); val g=Color.green(pixel); val b=Color.blue(pixel)
                    val matches = when(status) {
                        "DELIVERED" -> g>150 && g>r*2 && g>b*2
                        "ON_HOLD" -> r>150 && g<100 && b<100
                        else -> r>170 && g>75 && g<r*.8 && b<80
                    }
                    if(matches) count++
                }
            return count
        }
        // Confirm that report rendering uses the actual graphic colors, not the
        // obsolete solid-purple / yellow payment capsules. These tests contain
        // no proof photos, keeping the badge scan region unambiguous.
        fun countBrandPixels(bitmap: Bitmap, payNow: Boolean): Int {
            var count = 0
            for (y in 275 until minOf(bitmap.height, 850) step 2)
                for (x in 790 until minOf(bitmap.width, 1035) step 2) {
                    val pixel = bitmap.getPixel(x, y)
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    val matches = if (payNow) {
                        r in 80..245 && b in 65..235 && g < 130 && b > g + 30
                    } else {
                        r > 165 && g < 120 && b < 125
                    }
                    if (matches) count++
                }
            return count
        }
        val delivered = report("PAYNOW","DELIVERED")
        assertTrue("Attached green DELIVERED artwork missing top-right",countStatusArtwork(delivered,"DELIVERED")>500)
        assertTrue("Premium PayNow wordmark missing from Delivery Report PNG",
            countBrandPixels(delivered, payNow = true) > 40)
        delivered.recycle()
        val held = report("COD","ON_HOLD")
        assertTrue("Attached red ON HOLD artwork missing top-right",countStatusArtwork(held,"ON_HOLD")>500)
        assertTrue("Premium red COD logo missing from Delivery Report PNG",
            countBrandPixels(held, payNow = false) > 40)
        held.recycle()
        val pending = report("COD","PENDING")
        assertTrue("Attached orange PENDING artwork missing top-right",countStatusArtwork(pending,"PENDING")>500)
        pending.recycle()
        assertEquals("PayNow",paymentModeBadge(base.order!!.copy(paymentStatus="PAYNOW"))!!.label)
        assertEquals("Cash On Delivery",paymentModeBadge(base.order!!.copy(paymentStatus="COD"))!!.label)
        assertEquals("Delivered",reportStatusBadge("DELIVERED").label)
        assertEquals("On Hold",reportStatusBadge("ON_HOLD").label)
    }
    @Test fun roomReopenRetainsCustomerBothProofsAndFilesAfterDelivered() = kotlinx.coroutines.runBlocking {
        val store=OrderProofStore(app)
        val id=store.import(Uri.fromFile(image(Color.GREEN)),ProofKind.DELIVERY)
        val updated=updateOrderProof(updateOrderProof(plan(),"order-0",ProofKind.PAYMENT,id,"2026-10-10T10:00:00"),"order-0",ProofKind.DELIVERY,id,"2026-10-10T10:01:00")
        val delivered=reviewStop(updated,"DELIVERED","2026-10-10T10:02:00")
        Repository(app).save(delivered)
        val reopened=Repository(app)
        val loaded=reopened.decode(reopened.dao.route(delivered.id)!!)
        assertEquals(delivered.stops[0].order,loaded.stops[0].order)
        assertEquals("DELIVERED",loaded.stops[0].status)
        assertEquals("Helen Unit #10-288",customerAddress(loaded.stops[0]))
        assertNotNull(OrderProofStore(app).file(loaded.stops[0].order!!.proofFileId))
        assertEquals("OtherCustomer",loaded.stops[1].order!!.customerName)
    }
    @Test fun businessWhatsAppUsesExactPhoneWithoutContextAndHandlesMissingApp() {
        val intent=customerWhatsAppIntent("9152 5714",WhatsAppChoice.BUSINESS)
        assertEquals("com.whatsapp.w4b",intent.`package`)
        assertEquals("https://wa.me/6591525714",intent.data.toString())
        assertNull(intent.extras); assertNull(intent.data!!.query)
        assertFalse(openCustomerWhatsApp(app,"9152 5714",WhatsAppChoice.BUSINESS))
        assertEquals("WhatsApp Business is not installed.",ShadowToast.getTextOfLatestToast())
    }
    @Test fun whatsappDefaultPersistsAndAskEveryTimeRestoresChooser() {
        val prefs=WhatsAppPreferences(app)
        assertNull(prefs.default)
        prefs.updateDefault(WhatsAppChoice.BUSINESS)
        assertEquals(WhatsAppChoice.BUSINESS,WhatsAppPreferences(app).default)
        customerWhatsAppIntent("91525714",WhatsAppChoice.PERSONAL) // Just once has no preference mutation.
        assertEquals(WhatsAppChoice.BUSINESS,prefs.default)
        assertFalse(openCustomerWhatsApp(app,"91525714",prefs.default!!))
        assertEquals(WhatsAppChoice.BUSINESS,WhatsAppPreferences(app).default)
        prefs.updateDefault(null)
        assertNull(WhatsAppPreferences(app).default)
    }
    @Test fun whatsappTargetsExactPhoneAndNeverPrefillsMessageAndMissingAppIsSafe() {
        val intent=customerWhatsAppIntent("+65 8383 6087")
        assertEquals("com.whatsapp",intent.`package`);assertEquals("https://wa.me/6583836087",intent.data.toString())
        assertNull(intent.data!!.query);assertNull(intent.extras)
        assertFalse(openCustomerWhatsApp(app,"+6583836087"));assertEquals("WhatsApp is not installed.",ShadowToast.getTextOfLatestToast())
        Shadows.shadowOf(app.packageManager).addResolveInfoForIntent(intent,ResolveInfo().apply{activityInfo=ActivityInfo().apply{packageName="com.whatsapp";name="ChatActivity";exported=true}})
        assertTrue(openCustomerWhatsApp(app,"+6583836087"))
        assertEquals("https://wa.me/6583836087",Shadows.shadowOf(app).nextStartedActivity.data.toString())
    }
}
