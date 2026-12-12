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
}
