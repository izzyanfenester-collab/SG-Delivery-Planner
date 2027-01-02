package com.izzyan.sgdeliveryplanner

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDateTime
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class SummaryReportAndroidTest {
    @org.junit.Before fun resetProviderRoots() {
        // Robolectric assigns a new app cache directory per test, unlike an Android process.
        val cache=androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply {isAccessible=true}
        (cache.get(null) as MutableMap<*,*>).clear()
    }
    @Test
    fun fullEnglishReportUsesTheRequestedOrderAndSavedMoneyWithoutNetCash() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ms-MY"))
            val plan = route().copy(cashOnHand = "320", tax = "12.5", remark = "Fuel receipt retained")
            assertEquals(
                """Delivery Report Summary
Date: 3 Oct 2026
Start: 10:00 AM
Finish: 11:00 AM
Total Parcel: 4
Delivered: 1
On Hold: 1
Skipped: 1
Pending: 1
Success Rate: 25.0%
Total KM: 20.0 KM
Cash on Hand: SGD 320.00
Tax: SGD 12.50 (RM 45.00)
Rate: 3.60
Remark: Fuel receipt retained""",
                buildSummaryReport(plan)
            )
            assertFalse(buildSummaryReport(plan).contains("Net Cash", ignoreCase = true))
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun multilineRemarkKeepsCompactFieldsInPreviewShareAndClipboardText() {
        val plan = route().copy(remark = "timah belum bayar\nabu xde rumah")
        val report = buildSummaryReport(plan)
        assertFalse(report.contains("\n\n"))
        assertEquals(16, report.lines().size)
        assertTrue(report.endsWith("Remark: timah belum bayar\nabu xde rumah"))
        val app = ApplicationProvider.getApplicationContext<Application>()
        copySummaryReport(app, plan)
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(report, clipboard.primaryClip!!.getItemAt(0).coerceToText(app).toString())
        assertEquals("timah belum bayar\nabu xde rumah", plan.remark)
    }

    @Test
    fun aMidnightFinishIncludesItsDateAndZeroMoneyShowsTwoDecimalPlaces() {
        val plan = route().copy(start = "2026-10-03T23:00", reviewedFinishedAt = "2026-10-04T00:15")
        val text = buildSummaryReport(plan)
        assertTrue(text.contains("Date: 3 Oct 2026\n"))
        assertTrue(text.contains("Start: 11:00 PM\n"))
        assertTrue(text.contains("Finish: 12:15 AM (4 Oct 2026)\n"))
        assertTrue(text.contains("Cash on Hand: SGD 0.00\nTax: SGD 0.00"))
    }

    @Test
    fun reportOmitsLocationsWithoutChangingSavedHomeAndHandlesNoDeliveries() {
        val home = StartLocation("HOME", 1.35, 103.8, "Home", "8 Example Road, Singapore 005003", "005003")
        val plan = route().copy(startLocation = home, stops = emptyList(), reviewedFinishedAt = null)
        val text = buildSummaryReport(plan)
        assertFalse(text.contains("Start Location"))
        assertFalse(text.contains("End Location"))
        assertTrue(text.contains("Total Parcel: 0\nDelivered: 0\nOn Hold: 0\nSkipped: 0\nPending: 0\nSuccess Rate: 0.0%"))
        assertEquals("Home — 8 Example Road, Singapore 005003", plan.startLocation.reportLabel)
    }

    @Test
    fun shareIntentContainsOnlyTheThemedPngWithReadPermission() {
        val plan = route()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val intent = summaryReportShareIntent(app,plan)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("image/png", intent.type)
        assertEquals("Delivery Report Summary", intent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertNull(intent.getStringExtra(Intent.EXTRA_TEXT))
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val uri=requireNotNull(intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
        assertEquals("content",uri.scheme)
        assertEquals("${app.packageName}.excel-files",uri.authority)
        assertNotNull(intent.clipData)
    }

    @Test
    fun askEveryTimeRetainsOriginalShareChooserWithCompleteReport() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        WhatsAppPreferences(app).updateDefault(null)
        val plan = route()
        assertNull(openSummaryReportShare(app,summaryReportShareIntent(app,plan)))
        val chooser = Shadows.shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals("Share Report", chooser.getCharSequenceExtra(Intent.EXTRA_TITLE))
        assertTrue(chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("image/png", send.type)
        assertNull(send.getStringExtra(Intent.EXTRA_TEXT))
        assertNotNull(send.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
    }

    @Test
    fun copyTextCopiesTheCompleteReportAndShowsTheRequestedConfirmation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val plan = route()
        copySummaryReport(app, plan)
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = requireNotNull(clipboard.primaryClip)
        assertEquals("Delivery Report Summary", clip.description.label)
        assertEquals(1, clip.itemCount)
        assertEquals(buildSummaryReport(plan), clip.getItemAt(0).coerceToText(app).toString())
        assertEquals("Report copied to clipboard", ShadowToast.getTextOfLatestToast())
    }

    @Test fun summaryPngHasNavyGoldThemeAndWrappingRemarkExpandsWithoutChangingSavedValues() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val original=route().copy(cashOnHand="400.00",tax="15.00",exchangeRate="3.59",remark="timah belum bayar\nabu xde rumah")
        val before=PlanJson.encode(original)
        val file=generateSummaryReportImage(app,original)
        val png=android.graphics.BitmapFactory.decodeFile(file.path)
        assertEquals(1080,png.width)
        // The exported card is 70% transparent over the brighter Marina Bay background.
        // Check the actual alpha blend rather than requiring the old dark-navy pixels.
        val backdrop = android.graphics.Bitmap.createBitmap(
            png.width, png.height, android.graphics.Bitmap.Config.ARGB_8888
        )
        drawMarinaBayReportBackground(app, android.graphics.Canvas(backdrop), png.width, png.height)
        assertEquals("The exported background must keep the original marina artwork",
            backdrop.getPixel(0, 0), png.getPixel(0, 0))
        val backgroundPixel = backdrop.getPixel(35, png.height / 2)
        val panelPixel = png.getPixel(35, png.height / 2)
        // The global 30%-opaque panel uses #081B33, not the legacy solid #152F50.
        val navy = SGReportColors.Background
        val alpha = 77 // 30% opaque panel, 70% transparent.
        val navyChannels = intArrayOf(android.graphics.Color.red(navy),
            android.graphics.Color.green(navy), android.graphics.Color.blue(navy))
        val backdropChannels = intArrayOf(android.graphics.Color.red(backgroundPixel),
            android.graphics.Color.green(backgroundPixel), android.graphics.Color.blue(backgroundPixel))
        val panelChannels = intArrayOf(android.graphics.Color.red(panelPixel),
            android.graphics.Color.green(panelPixel), android.graphics.Color.blue(panelPixel))
        for (index in 0..2) {
            val expected = (navyChannels[index] * alpha + backdropChannels[index] * (255 - alpha)) / 255
            assertTrue("Report PNG panel must be 70% transparent over Marina Bay Sands",
                kotlin.math.abs(panelChannels[index] - expected) <= 3)
        }
        backdrop.recycle()
        var gold=false;var letters=false
        for(y in 20 until png.height-20 step 2) for(x in 20 until png.width-20 step 2) {
            val pixel=png.getPixel(x,y)
            if(android.graphics.Color.red(pixel)>180 && android.graphics.Color.green(pixel)>130 && android.graphics.Color.blue(pixel)<130) gold=true
            if(android.graphics.Color.red(pixel)>210 && android.graphics.Color.green(pixel)>210 && android.graphics.Color.blue(pixel)>210) letters=true
        }
        assertTrue("Gold accents missing",gold);assertTrue("Summary text not rendered",letters)
        val more=generateSummaryReportImage(app,original.copy(remark=(1..20).joinToString("\n") {"Additional remark $it"}))
        val longer=android.graphics.BitmapFactory.decodeFile(more.path)
        assertTrue(longer.height > png.height)
        png.recycle();longer.recycle()
        assertEquals(before,PlanJson.encode(original))
        assertTrue(buildSummaryReport(original).contains("Tax: SGD 15.00 (RM 53.85)"))
    }

    @Test fun sellerSummaryMatchesLegacyTextAndPngWithStructuredPaymentsPreserved() {
        val app=ApplicationProvider.getApplicationContext<Application>()
        val manual=route().copy(cashOnHand="210",tax="13.88",exchangeRate="3.61",
            remark="Sample PayNow: SGD 325\nSample PayLater: SGD 60")
        val withSeller=manual.copy(sellerBatchId="B-QA927",sellerRouteSha="a".repeat(64),
            stops=manual.stops.mapIndexed { i, stop ->
                val order=CustomerOrder(orderId="QA-$i",postalCode=stop.place.postal,
                    customerName="Synthetic",parcelPrice=java.math.BigDecimal("55.00"),
                    paymentStatus="COD",sellerAwb="S27010200${i+1}",sellerSequence=i+1,
                    sellerPayment=SellerPaymentState("PAYNOW",5500,5500,true,"2027-01-02T01:00:00Z"))
                stop.copy(orderId=order.orderId,order=order)
            })
        val before=PlanJson.encode(withSeller)
        val expected=buildSummaryReport(manual)
        assertEquals(expected,buildSummaryReport(withSeller))
        assertEquals(16,expected.lines().size)
        assertTrue(expected.endsWith("Remark: Sample PayNow: SGD 325\nSample PayLater: SGD 60"))
        val extra=buildSummaryReport(withSeller,true)
        assertTrue(extra.contains("Seller receipts at delivery"))
        assertTrue(extra.contains("Payment note:"))
        val old=generateSummaryReportImage(app,manual)
        val restored=PlanJson.decode(before)
        val compact=generateSummaryReportImage(app,restored)
        assertArrayEquals("The seller-injected fields must not affect a single rendered pixel",old.readBytes(),compact.readBytes())
        val shared=summaryReportShareIntent(app,restored)
        val uri=requireNotNull(shared.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
        assertArrayEquals(compact.readBytes(),app.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        copySummaryReport(app,restored)
        val clip=app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(expected,clip.primaryClip!!.getItemAt(0).coerceToText(app).toString())
        assertEquals(before,PlanJson.encode(withSeller))
        val output=java.io.File("build/reports/b927-summary-format.png")
        output.parentFile!!.mkdirs()
        compact.copyTo(output,overwrite=true)
    }

    private fun route(): Plan {
        val plan = schedule(
            (1..4).map { index -> Place("00500$index", 1.35, 103.8, "$index", "Example area", "$index Example Road") },
            List(5) { Leg(4.0, 300.0, 60.0) },
            LocalDateTime.of(2026, 10, 3, 10, 0),
            8,
            "Normal Traffic",
            emptyList()
        )
        val statuses = listOf("DELIVERED", "ON_HOLD", "SKIPPED", "PENDING")
        return plan.copy(
            stops = plan.stops.mapIndexed { index, stop -> stop.copy(status = statuses[index]) },
            reviewedFinishedAt = "2026-10-03T11:00"
        )
    }
}
