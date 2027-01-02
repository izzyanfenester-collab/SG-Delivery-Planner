package com.izzyan.sgdeliveryplanner

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DeliveryWhatsAppDraftTest {
    private val original = """
        3 - ORDER SAMPLE SUIT:
        Name: Synthetic A
        Address: Block 1 #01-01 Singapore 123456
        Item:
        • Blue - 1
        Total: $68 (COD)
    """.trimIndent()
    private val thanks = "Thank you for your purchase with us! 🙏 We truly appreciate your support. We hope to serve you again for your next order. 😊"
    private fun stop(mode: String? = "COD", price: BigDecimal? = BigDecimal("68.00"), raw: String? = original, updated: String? = "2026-12-13T10:34:00", finish: String? = "2026-12-13T10:44:00"): Stop {
        val order = CustomerOrder(postalCode = "123456", customerName = "Synthetic A", phoneNumber = "+6580000001", parcelPrice = price, paymentStatus = mode, originalMessage = raw)
        return Stop(Place("123456",1.3,103.8,"1","Sample","Sample"),Leg(0.0,0.0,0.0),"2026-12-13T10:00:00","2026-12-13T10:08:00",0.0,etaArrival=updated,etaLeave=finish,orderId=order.orderId,order=order)
    }
    @Test fun codExactTextAndActualDisplayedEta() {
        val expected = """
            Hi! I’ll be delivering your COD parcel today.

            💰 *COD Amount: S$68.00*
            ⏰ *ETA : 10.34am - 10.44am*

            Order Details :
            =================================
        """.trimIndent() + "\n" + original + "\n=================================\nTo make the delivery process easier and faster, please have the exact cash ready.\n\n" + thanks
        assertEquals(expected,deliveryWhatsAppMessageDraft(stop()))
        assertNull(deliveryMessageMismatch(stop().order!!))
    }
    @Test fun payNowExactTextAndNoCashInstruction() {
        val raw = original.replace("(COD)","(PAYNOW)")
        val current = stop("PAYNOW",raw=raw)
        val expected = """
            Hi! Your parcel is out for delivery today.

            💰 *Payment: Paid via PayNow (No payment needed)*
            ⏰ *ETA: 10:34 AM – 10:44 AM*


            Order Details :
            =================================
        """.trimIndent() + "\n" + raw + "\n=================================\n\n" + thanks
        assertEquals(expected,deliveryWhatsAppMessageDraft(current,true))
        assertEquals(expected.replace("Payment: Paid via PayNow (No payment needed)","Payment method: PayNow"),deliveryWhatsAppMessageDraft(current))
        assertFalse(deliveryWhatsAppMessageDraft(current,true)!!.contains("exact cash"))
    }
    @Test fun missingFieldsAndUnknownMethodNeverInventPaymentOrEta() {
        assertNull(deliveryWhatsAppMessageDraft(stop(price=null)))
        assertNull(deliveryWhatsAppMessageDraft(stop(raw=null)))
        assertNotNull(deliveryWhatsAppMessageDraft(stop("PAYNOW",price=null)))
        val missingEta=deliveryWhatsAppMessageDraft(stop(updated="bad"))!!
        assertFalse(missingEta.contains("ETA"))
        val neutral=deliveryWhatsAppMessageDraft(stop(null,price=null,raw=original.replace("Total: $68 (COD)","")))!!
        assertTrue(neutral.startsWith("Hi! Your parcel is out for delivery today."))
        assertFalse(neutral.contains("exact cash"))
        assertFalse(neutral.contains("Payment:"))
        assertTrue(deliveryWhatsAppMessageDraft(stop(updated=null,finish=null))!!.contains("10.00am - 10.08am"))
        assertTrue(deliveryWhatsAppMessageDraft(stop(updated="2026-12-13T23:55:00",finish="2026-12-14T00:05:00"))!!.contains("11.55pm - 12.05am"))
        assertNull(normalizeCustomerPhone("123"))
    }
    @Test fun conflictingOriginalIsFlaggedAndNeverRewritten() {
        val current=stop("PAYNOW",BigDecimal("70"))
        assertNotNull(deliveryMessageMismatch(current.order!!))
        assertTrue(deliveryWhatsAppMessageDraft(current)!!.contains(original))
        assertNotNull(deliveryMessageMismatch(stop(price=BigDecimal("70")).order!!))
    }
    @Test fun samePostalDifferentIdsAndRecipientsOpenEditableDraftOnly() {
        val first=stop()
        val secondOrder=first.order!!.copy(orderId="synthetic-b",customerName="Synthetic B",phoneNumber="+6580000002",originalMessage=original.replace("Synthetic A","Synthetic B").replace("Blue","Green"))
        val second=first.copy(orderId=secondOrder.orderId,order=secondOrder)
        assertNotEquals(first.orderId,second.orderId)
        assertEquals(first.place.postal,second.place.postal)
        for (current in listOf(first,second)) for(choice in WhatsAppChoice.entries) {
            val message=deliveryWhatsAppMessageDraft(current)!!
            val intent=customerWhatsAppIntent(current.order!!.phoneNumber!!,choice,message)
            assertEquals(Intent.ACTION_VIEW,intent.action)
            assertEquals(choice.packageName,intent.getPackage())
            assertEquals(current.order!!.phoneNumber!!.removePrefix("+"),intent.data!!.lastPathSegment)
            assertEquals(message,intent.data!!.getQueryParameter("text"))
            assertNull(intent.extras)
        }
        assertFalse(deliveryWhatsAppMessageDraft(first)!!.contains("Synthetic B"))
        assertFalse(deliveryWhatsAppMessageDraft(second)!!.contains("Synthetic A"))
    }

    @Test fun exportedHeadersAreRemovedFromCodAndBothPayNowDraftsOnly() {
        val prefixes = listOf(
            "[12/12, 4:52\u202fpm] Synthetic Sender: ",
            "[12/12/2026, 16:52:03] Sender B: ",
            "[2026-12-12 09:24] Sender C: ",
            "\u200e[12.12.26,\u00a09:24 AM] Sender D:\u00a0",
            "12/12/2026, 16:52 - Sender E: ",
            "12-12-26, 4:52 pm - Sender F: "
        )
        for (prefix in prefixes) {
            val cod = stop(raw=prefix + original)
            val payBody = original.replace("(COD)","(PAYNOW)")
            val pay = stop("PAYNOW",raw=prefix + payBody)
            assertEquals(deliveryWhatsAppMessageDraft(stop()),deliveryWhatsAppMessageDraft(cod))
            assertEquals(deliveryWhatsAppMessageDraft(stop("PAYNOW",raw=payBody),true),deliveryWhatsAppMessageDraft(pay,true))
            assertEquals(deliveryWhatsAppMessageDraft(stop("PAYNOW",raw=payBody),false),deliveryWhatsAppMessageDraft(pay,false))
            assertEquals(prefix + original,cod.order!!.originalMessage)
            assertEquals(prefix + payBody,pay.order!!.originalMessage)
            assertNull(deliveryMessageMismatch(cod.order!!))
        }
    }

    @Test fun cleanOnlyLeadingEnvelopeAndPreserveAllBodyCharacters() {
        val body = "11 - ORDER SYNTHETIC: [12/12]\r\n\r\nName: Sample A\r\nAddress: Block 1 #01-01 Singapore 123456\r\nCS: 🌸Sample🌸\r\nWhatsapp no.:\r\nhttp.//wa.me/+6580000001\r\nItem Color & Size:\r\n* Blue - 1\r\nNotes: [12/12, 4:52 pm] Example: keep this\r\n[12/12, 4:52 pm] Example: also keep this\r\nTotal: $68 (COD)"
        assertEquals(body,cleanOutgoingOrderDetails("[12/12, 4:52\u202fpm] Synthetic Sender: " + body))
        assertEquals(body,cleanOutgoingOrderDetails(body))
        assertEquals("[12/12] Order: keep",cleanOutgoingOrderDetails("[12/12] Order: keep"))
        assertEquals("[12/12, 25:99] Note: keep",cleanOutgoingOrderDetails("[12/12, 25:99] Note: keep"))
        assertEquals("[12/12, 4:52 pm] No sender separator",cleanOutgoingOrderDetails("[12/12, 4:52 pm] No sender separator"))
        for (heading in listOf("🌸ORDER SAMPLE🌸","TT.Co 💍 INVOICE: 12/12/26","ORDER TUDUNG SAMPLE","11 - ORDER SAMPLE:")) {
            assertEquals(heading+"\nName: Sample",cleanOutgoingOrderDetails("[12/12, 16:52] Sender: "+heading+"\nName: Sample"))
        }
    }

    @Test fun forwardedDraftKeepsPaymentWarningsAndMissingFieldFallbacks() {
        val raw = "[12/12, 4:52\u202fpm] Sender: " + original
        val mismatch = stop("PAYNOW",price=BigDecimal("70"),raw=raw,updated="invalid")
        assertNotNull(deliveryMessageMismatch(mismatch.order!!))
        val draft=deliveryWhatsAppMessageDraft(mismatch,false)!!
        assertTrue(draft.startsWith("Hi! Your parcel is out for delivery today.\n\n💰 *Payment method: PayNow*\n"))
        assertFalse(draft.contains("ETA:"))
        assertTrue(draft.contains(original))
        assertNull(deliveryWhatsAppMessageDraft(stop(price=null,raw=raw)))
        assertNull(deliveryWhatsAppMessageDraft(stop(raw=null)))
    }

    @Test fun sellerImportedPayNowUsesOriginalCustomerWordingWithoutInventingConfirmation() {
        val raw = original.replace("(COD)", "(PAYNOW)")
        val legacy = stop("PAYNOW", raw=raw)
        val imported = legacy.copy(order=legacy.order!!.copy(sellerAwb="S270102001", sellerSequence=1))
        val neutral = deliveryWhatsAppMessageDraft(legacy)
        assertEquals(neutral, deliveryWhatsAppMessageDraft(imported))
        // A local draft flag cannot override an unconfirmed seller record.
        assertEquals(neutral, deliveryWhatsAppMessageDraft(imported, true))
        assertFalse(neutral!!.contains("payment pending", ignoreCase=true))
        assertFalse(neutral.contains("verify with seller", ignoreCase=true))
        assertFalse(neutral.contains("exact cash"))
        assertFalse(neutral.contains("Paid via PayNow"))
    }

    @Test fun liveSellerCodExactlyRemovesOnlyExtraHeading() {
        val cod = stop()
        val order = cod.order!!.copy(sellerAwb="S270102001", sellerSequence=1,
            sellerPayment=SellerPaymentState("COD",6800,0,false,"2027-01-02T01:00:00Z"))
        val live = cod.copy(order=order)
        val expected = deliveryWhatsAppMessageDraft(cod)!!.replace("Order Details :\n", "")
        assertEquals(expected, deliveryWhatsAppMessageDraft(live))
        assertNull(deliveryMessageMismatch(order))
        assertEquals(original, order.originalMessage)
        val rawPay = original.replace("(COD)","(PAYNOW)")
        val pay = stop("PAYNOW",raw=rawPay)
        val livePay = pay.copy(order=pay.order!!.copy(sellerAwb="S270102002",sellerSequence=2,
            sellerPayment=SellerPaymentState("PAYNOW",6800,0,false,"2027-01-02T01:00:00Z")))
        assertEquals(deliveryWhatsAppMessageDraft(pay)!!.replace("Order Details :\n",""),deliveryWhatsAppMessageDraft(livePay))
        assertNull(deliveryMessageMismatch(livePay.order!!))
    }

    @Test fun sellerLiveUpdatesRetainVerifiedPriorWordingAndDispatchSnapshot() {
        val cod = stop()
        val imported = cod.order!!.copy(sellerAwb="S270102001", sellerSequence=1)
        val pending = SellerPaymentState("PAYNOW", 6800, 0, false, "2027-01-02T01:00:00Z")
        val changed = cod.copy(order=imported.copy(sellerPayment=pending))
        val neutral = deliveryWhatsAppMessageDraft(changed)!!
        assertTrue(neutral.contains("💰 *Payment method: PayNow*"))
        assertFalse(neutral.contains("payment pending", ignoreCase=true))
        assertFalse(neutral.contains("verify with seller", ignoreCase=true))
        assertFalse(neutral.contains("COD Amount"))
        assertFalse(neutral.contains("Paid via PayNow"))
        assertFalse(neutral.contains("Original Order Details"))
        assertFalse(neutral.contains("dispatch snapshot"))
        assertTrue(neutral.contains("10:34 AM – 10:44 AM*\n\n\n=================================\n" + original))
        assertNotNull(deliveryMessageMismatch(changed.order!!))
        assertTrue(neutral.contains(original))
        val paid = changed.copy(order=changed.order!!.copy(sellerPayment=pending.copy(receivedCents=6800,confirmed=true)))
        val confirmed = deliveryWhatsAppMessageDraft(paid)!!
        assertEquals(neutral.replace("Payment method: PayNow","Payment: Paid via PayNow (No payment needed)"), confirmed)
        val corrected = paid.copy(order=paid.order!!.copy(sellerPayment=pending.copy(receivedCents=3000,confirmed=false)))
        assertEquals(neutral,deliveryWhatsAppMessageDraft(corrected))
        assertEquals(neutral,deliveryWhatsAppMessageDraft(corrected,true))
        val partialCod = cod.copy(order=imported.copy(sellerPayment=pending.copy(payment="COD",receivedCents=3000)))
        assertTrue(deliveryWhatsAppMessageDraft(partialCod)!!.contains("COD Amount: S$38.00"))
        assertTrue(deliveryWhatsAppMessageDraft(partialCod)!!.contains("exact cash ready"))
    }
}
