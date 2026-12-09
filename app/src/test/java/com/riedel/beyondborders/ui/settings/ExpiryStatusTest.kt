package com.riedel.beyondborders.ui.settings

import com.riedel.beyondborders.settings.shouldClearExpiry
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ExpiryStatusTest {
    private val today = LocalDate.of(2026, 12, 10)

    @Test
    fun `exactly 9 months left is all good`() =
        assertEquals(ExpiryStatus.GOOD, expiryStatus(LocalDate.of(2027, 9, 10), today))

    @Test
    fun `one day under 9 months is watch out`() =
        assertEquals(ExpiryStatus.WATCH, expiryStatus(LocalDate.of(2027, 9, 9), today))

    @Test
    fun `exactly 6 months left is still watch out`() =
        assertEquals(ExpiryStatus.WATCH, expiryStatus(LocalDate.of(2027, 6, 10), today))

    @Test
    fun `one day under 6 months is renew`() =
        assertEquals(ExpiryStatus.RENEW, expiryStatus(LocalDate.of(2027, 6, 9), today))

    @Test
    fun `expiring today is renew`() =
        assertEquals(ExpiryStatus.RENEW, expiryStatus(today, today))

    @Test
    fun `expired yesterday is renew`() =
        assertEquals(ExpiryStatus.RENEW, expiryStatus(today.minusDays(1), today))

    @Test
    fun `from 29 Feb in a leap year the month ends clamp instead of drifting`() {
        val leapDay = LocalDate.of(2028, 2, 29)
        // 6 months on is 29 Aug, 9 months on is 29 Nov.
        assertEquals(ExpiryStatus.WATCH, expiryStatus(LocalDate.of(2028, 11, 28), leapDay))
        assertEquals(ExpiryStatus.GOOD, expiryStatus(LocalDate.of(2028, 11, 29), leapDay))
        assertEquals(ExpiryStatus.RENEW, expiryStatus(LocalDate.of(2028, 8, 28), leapDay))
        // From 31 Aug, 6 months lands on 28 Feb in a non-leap year.
        assertEquals(ExpiryStatus.WATCH, expiryStatus(LocalDate.of(2027, 2, 28), LocalDate.of(2026, 8, 31)))
    }

    @Test
    fun `a passport expiring on 29 Feb is judged from the day it is checked`() {
        val expiry = LocalDate.of(2028, 2, 29)
        assertEquals(ExpiryStatus.GOOD, expiryStatus(expiry, LocalDate.of(2027, 5, 31)))
        assertEquals(ExpiryStatus.WATCH, expiryStatus(expiry, LocalDate.of(2027, 6, 1)))
        assertEquals(ExpiryStatus.RENEW, expiryStatus(expiry, LocalDate.of(2027, 9, 1)))
    }

    @Test
    fun `passports are listed worst first and ties keep their order`() {
        val dates = listOf("a" to LocalDate.of(2028, 1, 1), "b" to LocalDate.of(2027, 1, 1), "c" to LocalDate.of(2029, 1, 1))
        val sorted = worstFirst(dates) { expiryStatus(it.second, today) }
        assertEquals(listOf("b", "a", "c"), sorted.map { it.first })
    }

    @Test
    fun `the date is formatted in the given locale`() {
        val day = LocalDate.of(2027, 3, 5)
        assertEquals("Mar 5, 2027", formatExpiryDate(day, java.util.Locale.US))
        assertEquals("05.03.2027", formatExpiryDate(day, java.util.Locale.GERMANY))
    }

    @Test
    fun `the expiry date is cleared when the country changes or is removed and kept otherwise`() {
        assertEquals(true, shouldClearExpiry("DE", "FR"))
        assertEquals(false, shouldClearExpiry("DE", "DE"))
        assertEquals(true, shouldClearExpiry("DE", null))
    }
}
