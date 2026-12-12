package com.izzyan.sgdeliveryplanner
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
class WhatsAppOrderImport894Test {
    private fun sample(i: Int = 6, postal: String = "510754", amount: Int = 63, method: String = "PAYNOW") = """
        $i - ORDER ZEESHI PUFF BLOUSE :

        Name: Sample Customer $i
        FB: Sample FB Name
        CS: 🌸Mel🌸
        Address: Blk 754 Pasir Ris St 71 #12-123 Singapore $postal

        Whatsapp no.:
        http.//wa.me/+6581234567

        Item Color & Size:

        Size 2
        • Grey - 1
        • Soft Pastel -1

        Facebook Page: Sample Clothing Shop

        Total: $$amount ($method)
    """.trimIndent()
    @Test fun totalAfterAddressStaysWithOrder() {
        val parsed = parseCustomerOrders(sample())
        assertEquals(0, parsed.failed)
        val order = parsed.orders.single()
        assertEquals("510754", order.postalCode)
        assertEquals("+6581234567", order.phoneNumber)
        assertEquals("Blk 754 Pasir Ris St 71 #12-123 Singapore 510754", order.fullAddress)
        assertEquals(BigDecimal("63.00"), order.parcelPrice)
        assertEquals("PAYNOW", order.paymentStatus)
        assertEquals(sample(), order.originalMessage)
    }
    @Test fun sixteenOrdersKeepIndependentIdentityAndTotals() {
        val raw = (1..16).joinToString("\n\n") { i -> sample(i, (510740 + (i-1)%14).toString(), i+50, if(i%2==0) "PAYNOW" else "COD") }
        val parsed = parseCustomerOrders(raw)
        assertEquals(0, parsed.failed)
        assertEquals(16, parsed.orders.size)
        assertEquals(14, parsed.orders.map { it.postalCode }.distinct().size)
        assertEquals(16, parsed.orders.map { it.orderId }.distinct().size)
        parsed.orders.forEachIndexed { index, order ->
            assertEquals("Sample Customer "+(index+1), order.customerName)
            assertEquals(BigDecimal((index+51).toString()+".00"), order.parcelPrice)
            assertEquals(if((index+1)%2==0) "PAYNOW" else "COD", order.paymentStatus)
            assertTrue(order.originalMessage!!.contains("• Grey - 1"))
        }
    }
    @Test fun invalidPostalDoesNotUseItemOrTotalAndRetryKeepsValidId() {
        val parsed = parseCustomerOrders(sample(1) + "\n\n" + sample(2,"12345",70).replace("• Grey - 1","Item: 654321"))
        assertEquals(1,parsed.failed)
        assertEquals(1,parsed.orders.size)
        val retried = retryFailedCustomerOrder(parsed,0,sample(2,"510754",70)).updated!!
        assertEquals(0,retried.failed)
        assertEquals(2,retried.orders.size)
        assertEquals(parsed.orders.single().orderId,retried.orders.first().orderId)
    }
    @Test fun missingAmountAndMethodStayUnsetAndMetadataCannotBecomePostal() {
        val parsed = parseCustomerOrders("Name: Synthetic\nAddress: Singapore 510754\nCS: 654321\nItem Color & Size: 999999")
        assertNull(parsed.orders.single().parcelPrice)
        assertNull(parsed.orders.single().paymentStatus)
        assertEquals(1,parseCustomerOrders("Name: Synthetic\nAddress: No postcode\nCS: 654321\nItem Color & Size: 999999").failed)
    }
    @Test fun chatMetadataStaysLocalButIsNotForwarded() {
        val prefix = "[31/07, 11:21 pm] Synthetic Runner: "
        val order = parseCustomerOrders(prefix + sample()).orders.single()
        assertEquals(prefix + sample(), order.originalMessage)
        assertEquals(sample(), orderMessageDraft(order))
    }
}
