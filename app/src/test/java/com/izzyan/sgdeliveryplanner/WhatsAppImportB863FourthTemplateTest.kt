package com.izzyan.sgdeliveryplanner

import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Test

class WhatsAppImportB863FourthTemplateTest {
    private val sample = """
        3 - ORDER SAMPLE SUIT:

        Name: Sample Customer
        FB: Sample FB

        CS: 🌸Mai🌸

        Address: Blk 645 #06-324 Yishun St 61 Singapore 760645

        Whatsapp no.:
        http.//wa.me/+6581234567

        Item Color & Size:

        Size S
        • Mustard gold -1
        • Pink -1
        • Baby blue -1

        Facebook Page: Sample Shop

        Total: $90 (COD)
    """.trimIndent()

    @Test fun importsOneCompleteNumberedOrderAndKeepsItsRawBody() {
        val result = parseCustomerOrders(sample)
        assertEquals(0,result.failed)
        val order = result.orders.single()
        assertEquals("Sample Customer",order.customerName)
        assertEquals("+6581234567",order.phoneNumber)
        assertEquals("Blk 645 #06-324 Yishun St 61 Singapore 760645",order.fullAddress)
        assertEquals("760645",order.postalCode)
        assertEquals(BigDecimal("90.00"),order.parcelPrice)
        assertEquals("COD",order.paymentStatus)
        assertEquals(sample,order.originalMessage)
    }

    @Test fun acceptsDifferentNumbersTitlesPhonesAmountsAndMethods() {
        for(phone in listOf("http.//wa.me/+6581234567","https://wa.me/+6581234567","https://wa.me/6581234567","+6581234567","+65 8123 4567","81234567")) {
            val order=parseCustomerOrders(sample.replace("3 - ORDER SAMPLE SUIT","42 – ORDER DIFFERENT PRODUCT").replace("http.//wa.me/+6581234567",phone).replace("90 (COD)"," 62.50 (paynow)")).orders.single()
            assertEquals("+6581234567",order.phoneNumber)
            assertEquals(BigDecimal("62.50"),order.parcelPrice)
            assertEquals("PAYNOW",order.paymentStatus)
        }
    }

    @Test fun mixedLegacyAndNewOrdersRemainIndependent() {
        val legacy=listOf(WhatsAppImportFixture.english,WhatsAppImportFixture.malay,WhatsAppImportFixture.emoji)
        val input=listOf(legacy[0],sample,legacy[1],sample.replace("3 - ORDER","4 - ORDER").replace("Sample Customer","Second Customer"),legacy[2]).joinToString("\n\n")
        val result=parseCustomerOrders(input)
        assertEquals(0,result.failed)
        assertEquals(listOf("750512","760645","760776","760645","823233"),result.orders.map { it.postalCode })
        assertEquals(5,result.orders.map { it.orderId }.distinct().size)
        assertEquals(listOf("80.00","90.00","55.00","90.00","60.00").map(::BigDecimal),result.orders.map { it.parcelPrice })
    }

    @Test fun sixteenOrdersKeepAllTotalsAndDuplicatePostalIds() {
        val raw=(1..16).joinToString("\n\n"){ sample.replace("3 - ORDER","$it - ORDER").replace("Sample Customer","Customer $it") }
        val result=parseCustomerOrders(raw)
        assertEquals(0,result.failed)
        assertEquals(16,result.orders.size)
        assertEquals(16,result.orders.map { it.orderId }.distinct().size)
        assertTrue(result.orders.all { it.parcelPrice == BigDecimal("90.00") && it.paymentStatus=="COD" })
    }

    @Test fun failureRetainsWholeBlockAndCanBeCorrected() {
        val invalid=sample.replace("760645","76064")
        val result=parseCustomerOrders(invalid)
        assertEquals(1,result.failed)
        assertTrue(result.orders.isEmpty())
        assertEquals(invalid,result.failedOrders.single().originalMessage)
        val retry=retryFailedCustomerOrder(result,0,sample)
        assertEquals(0,retry.updated!!.failed)
        assertEquals("760645",retry.addedOrder!!.postalCode)
    }

    @Test fun itemOrPhoneDigitsCannotReplaceMissingAddressPostalAndMissingTotalStaysUnknown() {
        val invalid=sample.replace("760645","").replace("Mustard gold -1","Mustard gold 123456")
        assertEquals(1,parseCustomerOrders(invalid).failed)
        val missing=sample.substringBefore("Total:").trimEnd()
        val order=parseCustomerOrders(missing).orders.single()
        assertNull(order.parcelPrice)
        assertNull(order.paymentStatus)
    }
}
