package com.riedel.beyondborders.ui.settings

import java.time.LocalDate
import org.junit.Test
import org.junit.Assert.assertEquals

class PassportExtrasCountTest {
    private val date = LocalDate.of(2030, 1, 1)

    @Test
    fun `nothing set counts zero`() {
        assertEquals(0, passportExtrasCount(null, null, null, null, null))
        assertEquals(0, passportExtrasCount("DE", null, null, null, null))
    }

    @Test
    fun `second passport partner and both expiries each count once`() {
        assertEquals(4, passportExtrasCount("DE", "FR", "US", date, date))
    }

    @Test
    fun `a stored expiry of a passport that is no longer set is not counted`() {
        assertEquals(0, passportExtrasCount(null, null, null, date, date))
        assertEquals(1, passportExtrasCount("DE", null, null, date, date))
    }

    @Test
    fun `the same country in both slots is one document so one expiry`() {
        assertEquals(2, passportExtrasCount("DE", "DE", null, date, date))
    }
}
