package com.izzyan.sgdeliveryplanner

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class DeliveryTimeFormattingTest {
    @Test fun sameDayOmitsDateButHistoricalDeliveriesKeepIt() {
        val timestamp="2026-11-28T10:04:00"
        assertEquals("10:04 AM",time(timestamp,LocalDate.of(2026,11,28)))
        assertEquals("10:04 AM (2026-11-28)",time(timestamp,LocalDate.of(2026,11,29)))
        assertEquals("not-a-time",time("not-a-time",LocalDate.of(2026,11,28)))
    }
}
