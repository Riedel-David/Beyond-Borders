package com.riedel.beyondborders.ui.settings

import java.time.LocalDate
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class PickerMillisTest {
    // 2031-03-04T00:00:00Z
    private val millis = 1930348800000L

    private fun inZone(zone: String) {
        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            val date = LocalDate.of(2031, 3, 4)
            assertEquals(millis, toPickerMillis(date))
            assertEquals(date, fromPickerMillis(millis))
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test
    fun `the picker date is UTC midnight in the westernmost zone`() = inZone("Etc/GMT+12")

    @Test
    fun `the picker date is UTC midnight in the easternmost zone`() = inZone("Etc/GMT-14")
}
