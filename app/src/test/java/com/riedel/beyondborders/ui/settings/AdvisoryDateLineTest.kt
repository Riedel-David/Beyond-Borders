package com.riedel.beyondborders.ui.settings

import com.riedel.beyondborders.R
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class AdvisoryDateLineTest {

    private val utc = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 10)

    private fun line(daysOld: Long) =
        advisoryDateLineRes(today.minusDays(daysOld).atStartOfDay(utc).toInstant().toEpochMilli(), today, utc)

    @Test
    fun `recent advisory data gets the plain date line`() {
        assertEquals(R.string.settings_visa_advisory_as_of, line(3))
        assertEquals(R.string.settings_visa_advisory_as_of, line(30))
    }

    @Test
    fun `data over a month old gets the soft age note on the date line`() {
        assertEquals(R.string.settings_visa_advisory_as_of_old, line(31))
    }

    @Test
    fun `data over three months old gets the strong age note on the date line`() {
        assertEquals(R.string.settings_visa_advisory_as_of_very_old, line(120))
    }

    @Test
    fun `the strong note starts after 90 days, not on day 90`() {
        assertEquals(R.string.settings_visa_advisory_as_of_old, line(90))
        assertEquals(R.string.settings_visa_advisory_as_of_very_old, line(91))
    }

    @Test
    fun `a date in the future gets the plain date line`() {
        assertEquals(R.string.settings_visa_advisory_as_of, line(-5))
    }

    @Test
    fun `the age is counted in the given zone, not in UTC`() {
        // 31 days before today at 20:00 UTC: still 31 days old in UTC, but already the next day
        // in Auckland (UTC+13), where it is only 30 days old.
        val millis = today.minusDays(31).atTime(20, 0).atZone(utc).toInstant().toEpochMilli()
        assertEquals(R.string.settings_visa_advisory_as_of_old, advisoryDateLineRes(millis, today, utc))
        assertEquals(
            R.string.settings_visa_advisory_as_of,
            advisoryDateLineRes(millis, today, ZoneId.of("Pacific/Auckland")),
        )
    }
}
