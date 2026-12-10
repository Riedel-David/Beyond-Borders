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
}
