package com.riedel.beyondborders.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SheetSectionTest {
    private fun state(f: Freshness, unknown: Int? = 3) = sheetStateFor(f, outdated = 1, veryOutdated = 2, unknown = unknown)

    @Test
    fun `fresh data is available with no note`() {
        assertEquals(SheetState.Available, state(Freshness.FRESH))
    }

    @Test
    fun `old data stays shown with the matching note`() {
        assertEquals(SheetState.Stale(1), state(Freshness.OUTDATED))
        assertEquals(SheetState.Stale(2), state(Freshness.VERY_OUTDATED))
    }

    @Test
    fun `an undated source gets a note only where the caller names one`() {
        assertEquals(SheetState.Stale(3), state(Freshness.UNKNOWN))
        assertEquals(SheetState.Available, state(Freshness.UNKNOWN, unknown = null))
    }
}
