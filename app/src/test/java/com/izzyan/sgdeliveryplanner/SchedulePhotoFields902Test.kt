package com.izzyan.sgdeliveryplanner

import java.math.BigDecimal
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class SchedulePhotoFields902Test {
    private val lt = """
        3 - ORDER MARSELLA SUIT:
        Name: Sample LT
        FB: Sample
        CS: Mai
        Address: Blk 645 Yishun St 61 Singapore 760645
        Whatsapp no.: https://wa.me/+6580000000
        Item Color & Size:
        Size S
        Facebook Page: Sample Store
        Total: $90 (COD)
    """.trimIndent()
    private val tt = """
        TT.Co INVOICE: 5/12/26
        Total: $55 (PAYNOW)
        Nama: Sample TT
        FB: Sample
        Alamat: Blk 562 Singapore 680562
        No.telefon: https://wa.me/+6580000000
        Order: Sample
    """.trimIndent()
    private val pp = """
        🔥ORDER BLOUSE AIRAA🔥
        Tarikh Order: 09/05/2026
        Total: $100 (COD)
        Name: Sample PP
        Page: Sample
        Address: Blk 733 Singapore 640734
        Whatsapp no.: https://wa.me/+6580000000
        Item: Blue
        💕PP.Co💕
    """.trimIndent()
    private val pt = """
        🌸ORDER SHAKIRA🌸
        Total: $ 80 (COD)
        FB: Sample
        Name: Sample PT
        💕PT.Co💕
        Address: Blk 512 Singapore 750512
        Whatsapp no.: https://wa.me/+6580000000
        Item: Blue
    """.trimIndent()

    @Test fun fourMixedTemplatesRetainPerOrderValuesAndIds() {
        val input = listOf(lt,tt,pp,pt).joinToString("\n\n")
        for (raw in listOf(input, listOf(lt,tt,pp,pt).joinToString("\n") { "[12/12, 4:52 pm] Runner: $it" })) {
            val parsed = parseCustomerOrders(raw)
            assertEquals(0, parsed.failed)
            assertEquals(4, parsed.orders.size)
            assertEquals(4, parsed.orders.map { it.orderId }.distinct().size)
            assertEquals(listOf("LT","TT","PP","PT"), parsed.orders.map(SchedulePhotoFields902::supplier))
            assertEquals(listOf("$90","$55","$100","$80"), parsed.orders.map(SchedulePhotoFields902::price))
            assertEquals(listOf("COD","PAYNOW","COD","COD"), parsed.orders.map { it.paymentStatus })
        }
    }
    @Test fun unknownConflictAndForwarderAreNotMisidentified() {
        val unknown = CustomerOrder(postalCode="760645", originalMessage="ORDER Sample\nName: Sample")
        assertEquals("NOT SET", SchedulePhotoFields902.supplier(unknown))
        assertEquals("NOT SET", SchedulePhotoFields902.supplier(null))
        assertEquals("NOT SET", SchedulePhotoFields902.supplier(unknown.copy(originalMessage="PP.Co\nPT.Co")))
        assertEquals("PT", SchedulePhotoFields902.supplier(unknown.copy(originalMessage="[12/12, 4:52 pm] PP.Co: 💕 pt . co 💕")))
        assertEquals("TT", SchedulePhotoFields902.supplier(unknown.copy(originalMessage="tt - CO INVOICE")))
        assertEquals("LT", SchedulePhotoFields902.supplier(unknown.copy(originalMessage=lt.replace("3 - ",""))))
        assertEquals("NOT SET", SchedulePhotoFields902.supplier(unknown.copy(originalMessage=lt.replace("CS: Mai",""))))
    }
    @Test fun storedPriceIsAuthoritativeAndFallbackNeverCombinesTotals() {
        val order = CustomerOrder(postalCode="760645", paymentStatus="PAYNOW", parcelPrice=BigDecimal("68.50"),originalMessage=lt)
        assertEquals("$68.50", SchedulePhotoFields902.price(order))
        assertEquals("$75", SchedulePhotoFields902.price(order.copy(parcelPrice=null, originalMessage="Total: S$75.00 (COD)")))
        assertEquals("$0", SchedulePhotoFields902.price(order.copy(parcelPrice=BigDecimal.ZERO)))
        assertEquals("NOT SET", SchedulePhotoFields902.price(order.copy(parcelPrice=null, originalMessage="Item: $80")))
        assertEquals("NOT SET", SchedulePhotoFields902.price(order.copy(parcelPrice=null, originalMessage="Total: $55 (COD)\nTotal: $60 (COD)")))
        assertEquals("NOT SET", SchedulePhotoFields902.price(null))
    }
    @Test fun samePostalSameNameDifferentSuppliersAndPricesDoNotMerge() {
        val place = Place("510754",1.35,103.9,"754","PASIR RIS STREET 71","Example")
        val plan = schedule(listOf(place), listOf(Leg(1.0,300.0,0.0),Leg(0.0,0.0,0.0)),
            LocalDateTime.of(2026,12,13,9,0),8,"Normal",emptyList())
        val orders = listOf(lt,tt,pp).mapIndexed { index, body ->
            CustomerOrder(postalCode=place.postal,customerName="Sample",paymentStatus="PAYNOW",
                parcelPrice=BigDecimal(listOf("55","63","54")[index]),originalMessage=body)
        }
        val expanded = expandCustomerOrders(plan,orders)
        val rows = schedulePhotoRows(expanded)
        assertEquals(listOf("LT","TT","PP"),rows.map { it.supplier })
        assertEquals(listOf("$55","$63","$54"),rows.map { it.price })
        assertEquals(listOf("1","2","3"),rows.map { it.stop })
        assertEquals(orders.map { it.orderId },expanded.stops.map { it.orderId })
        assertEquals(orders, expanded.stops.map { it.order })
    }
}
