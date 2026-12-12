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
    private fun raw(name: String = "Synthetic A", method: String = "COD", amount: String = "68.00", phone: String = "+6581234567") =
        "3 - ORDER SYNTHETIC SUIT:\n\nName: " + name + "\nFB: Synthetic FB\n\nCS: 🌸Test🌸\n\nAddress: Blk 645 #06-324 Yishun St 61 Singapore 760645\n\nWhatsapp no.:\nhttps://wa.me/" + phone + "\n\nItem Color & Size:\nSize S\n• Pink -1\n\nFacebook Page: Synthetic Store\n\nTotal: $" + amount + " (" + method + ")"

    private fun stop(method: String? = "COD", confirmedOriginal: String = method ?: "OTHER", price: BigDecimal? = BigDecimal("68.00"),
                     original: String? = raw(method = confirmedOriginal), eta: String? = "2026-12-13T10:34:00",
                     finish: String? = "2026-12-13T10:44:00", phone: String? = "+6581234567", id: String = "synthetic-a"): Stop =
        Stop(Place("760645", 1.4, 103.8, "645", "Yishun", "Synthetic address"), Leg(1.0, 100.0, 0.0),
            "2026-12-13T09:00:00", "2026-12-13T09:08:00", 1.0, etaArrival=eta, etaLeave=finish, orderId=id,
            order=CustomerOrder(orderId=id,postalCode="760645",customerName="Synthetic",phoneNumber=phone,
                parcelPrice=price,paymentStatus=method,originalMessage=original))

    private val closing = "Thank you for your purchase with us! 🙏 We truly appreciate your support. We hope to serve you again for your next order. 😊"
    @Test fun exactCodTemplateNoAmountOrEtaEmoji() {
        val expected = "Hi! I’ll be delivering your COD parcel today.\n\n*COD Amount: S$68.00*\n*ETA : 10.34am - 10.44am*\n\nOrder Details :\n=================================\n" +
            raw() + "\n=================================\nTo make the delivery process easier and faster, please have the exact cash ready.\n\n" + closing
        assertEquals(expected,deliveryWhatsAppMessageDraft(stop()))
    }
    @Test fun exactConfirmedAndUnconfirmedPayNowTemplates() {
        val parcel=stop(method="PAYNOW")
        val expected="Hi! Your parcel is out for delivery today.\n💰 *Payment: Paid via PayNow (No payment needed)*\n⏰ *ETA: 10:34 AM – 10:44 AM*\n\n\nOrder Details :\n=================================\n" +
            raw(method="PAYNOW") + "\n=================================\n\n" + closing
        assertEquals(expected,deliveryWhatsAppMessageDraft(parcel,true))
        assertEquals(expected.replace("Payment: Paid via PayNow (No payment needed)","Payment method: PayNow"),deliveryWhatsAppMessageDraft(parcel))
        assertFalse(deliveryWhatsAppMessageDraft(parcel)!!.contains("exact cash"))
        val proofOnly=parcel.copy(order=parcel.order!!.copy(paymentProofFileId="synthetic-proof",paymentProofUploadedAt="2026-12-13T09:00:00"))
        assertFalse(deliveryWhatsAppMessageDraft(proofOnly)!!.contains("Paid via"))
    }
    @Test fun missingEtaOmittedAndPlannedRangeUsedWithoutInventedMinutes() {
        assertFalse(deliveryWhatsAppMessageDraft(stop(eta="bad date"))!!.contains("*ETA"))
        assertTrue(deliveryWhatsAppMessageDraft(stop(eta=null,finish=null))!!.contains("*ETA : 9.00am - 9.08am*"))
        val midnight=stop(eta="2026-12-13T23:55:00",finish="2026-12-14T00:05:00")
        assertTrue(deliveryWhatsAppMessageDraft(midnight)!!.contains("*ETA : 11.55pm - 12.05am*"))
    }
    @Test fun missingOrConflictingPaymentRequiresReviewWithoutChangingOriginal() {
        assertNull(deliveryWhatsAppMessageDraft(stop(price=null)))
        assertTrue(deliveryWhatsAppDraftIssue(stop(price=null))!!.contains("COD amount"))
        assertNull(deliveryWhatsAppMessageDraft(stop(original=null)))
        assertNull(deliveryWhatsAppMessageDraft(stop(method="PAYNOW",confirmedOriginal="COD"),true))
        assertNull(deliveryWhatsAppMessageDraft(stop(price=BigDecimal("90.00"))))
        assertTrue(deliveryWhatsAppDraftIssue(stop(price=BigDecimal("90.00")))!!.contains("conflict"))
        assertEquals(raw(),stop().order!!.originalMessage)
    }
    @Test fun unknownPaymentIsNeutralAndNeverClaimsPaid() {
        val msg=deliveryWhatsAppMessageDraft(stop(method=null,price=null),true)!!
        assertTrue(msg.startsWith("Hi! Your parcel is out for delivery today."))
        assertFalse(msg.contains("COD Amount"))
        assertFalse(msg.contains("Paid via"))
        assertFalse(msg.contains("exact cash"))
    }
    @Test fun samePostalDifferentOrdersOpenOnlyTheirOwnEditableDraft() {
        val a=stop()
        val b=stop(method="PAYNOW",phone="+6587654321",id="synthetic-b",original=raw("Synthetic B","PAYNOW",phone="+6587654321"))
        assertEquals(a.place.postal,b.place.postal)
        assertNotEquals(a.orderId,b.orderId)
        for(parcel in listOf(a,b)) for(choice in WhatsAppChoice.entries) {
            val msg=deliveryWhatsAppMessageDraft(parcel)!!
            val intent=customerWhatsAppIntent(parcel.order!!.phoneNumber!!,choice,msg)
            assertEquals(Intent.ACTION_VIEW,intent.action)
            assertEquals(choice.packageName,intent.getPackage())
            assertEquals(parcel.order!!.phoneNumber!!.removePrefix("+"),intent.data!!.lastPathSegment)
            assertEquals(msg,intent.data!!.getQueryParameter("text"))
            assertNull(intent.extras)
            assertTrue(msg.contains(if(parcel.orderId=="synthetic-a") "Name: Synthetic A" else "Name: Synthetic B"))
            assertFalse(msg.contains(if(parcel.orderId=="synthetic-a") "Name: Synthetic B" else "Name: Synthetic A"))
        }
        assertNull(normalizeCustomerPhone(null))
        assertNull(normalizeCustomerPhone("invalid"))
        assertThrows(IllegalArgumentException::class.java) { customerWhatsAppIntent("invalid",draft="test") }
    }
}
