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

    private val travel = 200f

    @Test
    fun `dragging up opens the sheet in proportion to the finger`() {
        assertEquals(0.25f, sheetFractionAfterDrag(0f, -50f, travel), 1e-6f)
    }

    @Test
    fun `dragging past either end stays clamped`() {
        assertEquals(1f, sheetFractionAfterDrag(0.9f, -500f, travel), 0f)
        assertEquals(0f, sheetFractionAfterDrag(0.1f, 500f, travel), 0f)
    }

    @Test
    fun `a slow release settles on the nearer end`() {
        assertTrue(sheetSettleExpanded(0.6f, 0f))
        assertFalse(sheetSettleExpanded(0.4f, 0f))
    }

    @Test
    fun `a fast flick decides the direction wherever the card is`() {
        assertTrue(sheetSettleExpanded(0.1f, -2000f))
        assertFalse(sheetSettleExpanded(0.9f, 2000f))
    }

    @Test
    fun `a finger drag up moves a collapsed card before the body scrolls`() {
        assertEquals(0.25f, sheetNestedFraction(0f, -50f, userInput = true, pre = true, travelPx = travel), 1e-6f)
    }

    @Test
    fun `fling scroll never moves the card`() {
        assertEquals(0f, sheetNestedFraction(0f, -50f, userInput = false, pre = true, travelPx = travel), 0f)
        assertEquals(1f, sheetNestedFraction(1f, 50f, userInput = false, pre = false, travelPx = travel), 0f)
    }

    @Test
    fun `overshoot at the top of an expanded body pulls the card down with the finger`() {
        assertEquals(0.75f, sheetNestedFraction(1f, 50f, userInput = true, pre = false, travelPx = travel), 1e-6f)
    }

    @Test
    fun `an expanded body scrolls before the card moves`() {
        assertEquals(1f, sheetNestedFraction(1f, 50f, userInput = true, pre = true, travelPx = travel), 0f)
    }

    @Test
    fun `a part-way card shrinks before the body scrolls when the finger reverses`() {
        assertEquals(0.25f, sheetNestedFraction(0.5f, 50f, userInput = true, pre = true, travelPx = travel), 1e-6f)
    }

    @Test
    fun `a collapsed card ignores a downward drag`() {
        assertEquals(0f, sheetNestedFraction(0f, 50f, userInput = true, pre = false, travelPx = travel), 0f)
    }

    @Test
    fun `some body is always visible during a drag and the expanded text is solid early`() {
        for (i in 0..100) {
            val f = i / 100f
            assertTrue(sheetBodyAlpha(f, false) + sheetBodyAlpha(f, true) >= 1f)
        }
        assertEquals(1f, sheetBodyAlpha(0.25f, true), 0f)
        assertEquals(0f, sheetBodyAlpha(0.25f, false), 0f)
        assertEquals(1f, sheetBodyAlpha(0f, false), 0f)
        assertEquals(1f, sheetBodyAlpha(1f, true), 0f)
    }

    @Test
    fun `without a loaded registry there is no visa gap`() {
        assertFalse(lacksVisaAnswer("ZZ", null, null))
    }

    @Test
    fun `a tiny measured travel is raised to the minimum`() {
        assertEquals(120f, sheetTravelPx(3f, 400f, 120f), 0f)
    }

    @Test
    fun `an unreported travel falls back to the guess`() {
        assertEquals(400f, sheetTravelPx(0f, 400f, 120f), 0f)
    }

    @Test
    fun `a measured travel above the minimum is used as it is`() {
        assertEquals(300f, sheetTravelPx(300f, 400f, 120f), 0f)
    }
}
