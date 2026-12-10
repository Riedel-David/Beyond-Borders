package com.riedel.beyondborders.ui.settings

import java.time.LocalDate
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class PickerMillisTest {
    private fun roundTripIn(zone: String) {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            val date = LocalDate.of(2031, 3, 4)
            assertEquals(date, fromPickerMillis(toPickerMillis(date)))
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test
    fun `the picker date round-trips in the westernmost zone`() = roundTripIn("Etc/GMT+12")

    @Test
    fun `the picker date round-trips in the easternmost zone`() = roundTripIn("Etc/GMT-14")
}
