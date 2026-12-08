package com.riedel.beyondborders.ui.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CountrySheetTest {
    @Test
    fun `collapsed card under the visa lens shows only the visa answer`() {
        val s = countryCardSections(lens = true, expanded = false, hasRequirement = true, advisoryApplies = true)
        assertEquals(CountryCardSections(statusChips = false, visaSummary = true, visaDetail = false, advisory = false), s)
    }

    @Test
    fun `collapsed card without the lens shows only the status chips`() {
        val s = countryCardSections(lens = false, expanded = false, hasRequirement = true, advisoryApplies = true)
        assertEquals(CountryCardSections(statusChips = true, visaSummary = false, visaDetail = false, advisory = false), s)
    }

    @Test
    fun `expanded sheet shows chips and visa detail whichever lens is on`() {
        for (lens in listOf(true, false)) {
            val s = countryCardSections(lens, expanded = true, hasRequirement = true, advisoryApplies = true)
            assertTrue(s.statusChips && s.visaSummary && s.visaDetail)
        }
    }

    @Test
    fun `expanded sheet shows its own advisory only when there is no requirement to carry it`() {
        assertTrue(countryCardSections(false, true, hasRequirement = false, advisoryApplies = true).advisory)
        assertFalse(countryCardSections(false, true, hasRequirement = true, advisoryApplies = true).advisory)
    }

    @Test
    fun `expanded sheet hides the advisory for the home country`() {
        assertFalse(countryCardSections(false, true, hasRequirement = false, advisoryApplies = false).advisory)
    }

    @Test
    fun `expanded card may be taller than the collapsed one`() {
        assertTrue(cardMaxHeightFraction(true) > cardMaxHeightFraction(false))
        assertEquals(0.6f, cardMaxHeightFraction(false), 0f)
    }

    @Test
    fun `an upward drag past the threshold expands`() {
        assertTrue(sheetExpandedAfterDrag(false, -80f, 60f))
    }

    @Test
    fun `a downward drag past the threshold collapses`() {
        assertFalse(sheetExpandedAfterDrag(true, 80f, 60f))
    }

    @Test
    fun `a short drag keeps the state it started in`() {
        assertTrue(sheetExpandedAfterDrag(true, 20f, 60f))
        assertFalse(sheetExpandedAfterDrag(false, -20f, 60f))
    }

    @Test
    fun `dragging further the same way never flips the state back`() {
        assertTrue(sheetExpandedAfterDrag(true, -500f, 60f))
        assertFalse(sheetExpandedAfterDrag(false, 500f, 60f))
    }

    private val up = -60f

    @Test
    fun `finger drag up past the threshold expands a collapsed sheet`() {
        var s = SheetDragState(expanded = false)
        s = sheetNestedStep(s, -30f, userInput = true, pre = true, thresholdPx = 48f)
        assertFalse(s.expanded)
        s = sheetNestedStep(s, -30f, userInput = true, pre = true, thresholdPx = 48f)
        assertTrue(s.expanded)
        assertEquals(0f, s.accumPx, 0f)
    }

    @Test
    fun `fling scroll never expands the sheet`() {
        var s = SheetDragState(expanded = false)
        repeat(20) { s = sheetNestedStep(s, up, userInput = false, pre = true, thresholdPx = 48f) }
        assertEquals(SheetDragState(expanded = false), s)
    }

    @Test
    fun `a reset after a cancelled gesture forgets the distance`() {
        var s = SheetDragState(expanded = false)
        s = sheetNestedStep(s, -40f, userInput = true, pre = true, thresholdPx = 48f)
        s = sheetDragReset(s)
        s = sheetNestedStep(s, -40f, userInput = true, pre = true, thresholdPx = 48f)
        assertFalse(s.expanded)
    }

    @Test
    fun `overshoot at the top of an expanded body collapses the sheet`() {
        var s = SheetDragState(expanded = true)
        s = sheetNestedStep(s, 60f, userInput = true, pre = false, thresholdPx = 48f)
        assertFalse(s.expanded)
    }

    @Test
    fun `downward drag while collapsed and upward drag while expanded are ignored`() {
        assertEquals(SheetDragState(false), sheetNestedStep(SheetDragState(false), 100f, true, true, 48f))
        assertEquals(SheetDragState(true), sheetNestedStep(SheetDragState(true), -100f, true, false, 48f))
    }

    @Test
    fun `without a loaded registry there is no visa gap`() {
        assertFalse(lacksVisaAnswer("ZZ", null, null))
    }
}
