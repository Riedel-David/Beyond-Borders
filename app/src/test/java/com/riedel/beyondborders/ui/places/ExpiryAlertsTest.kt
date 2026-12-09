package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.settings.PassportSlot
import com.riedel.beyondborders.ui.settings.ExpiryStatus
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ExpiryAlertsTest {
    private val today = LocalDate.of(2026, 12, 10)
    private fun entry(slot: PassportSlot, code: String, date: LocalDate) = ExpiryEntry(slot, code, date)

    @Test
    fun `no banner when nothing is set`() =
        assertEquals(emptyList<ExpiryAlert>(), expiryAlerts(emptyList(), today))

    @Test
    fun `no banner when every set passport is all good`() {
        val good = entry(PassportSlot.PRIMARY, "DE", LocalDate.of(2027, 9, 10))
        assertEquals(emptyList<ExpiryAlert>(), expiryAlerts(listOf(good), today))
    }

    @Test
    fun `a passport with under 9 months left gets a watch line`() {
        val e = entry(PassportSlot.PRIMARY, "DE", LocalDate.of(2027, 9, 9))
        assertEquals(listOf(ExpiryAlert(e, ExpiryStatus.WATCH)), expiryAlerts(listOf(e), today))
    }

    @Test
    fun `an expired passport gets a renew line`() {
        val e = entry(PassportSlot.PRIMARY, "DE", today.minusDays(1))
        assertEquals(listOf(ExpiryAlert(e, ExpiryStatus.RENEW)), expiryAlerts(listOf(e), today))
    }

    @Test
    fun `two passports list the worst first and drop the one that is fine`() {
        val watch = entry(PassportSlot.PRIMARY, "DE", LocalDate.of(2027, 8, 1))
        val renew = entry(PassportSlot.SECOND, "FR", LocalDate.of(2027, 3, 1))
        val good = entry(PassportSlot.SECOND, "US", LocalDate.of(2030, 1, 1))
        assertEquals(listOf(renew, watch), expiryAlerts(listOf(watch, renew), today).map { it.entry })
        assertEquals(listOf(watch), expiryAlerts(listOf(watch, good), today).map { it.entry })
    }
}
