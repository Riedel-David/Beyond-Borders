package com.riedel.beyondborders.ui.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CountrySheetTest {
    @Test
    fun `collapsed card under the visa lens shows the visa answer, then the status chips`() {
        assertEquals(listOf(SheetSectionId.VISA, SheetSectionId.STATUS), countryCardSections(lens = true, expanded = false, advisoryApplies = true))
    }

    @Test
    fun `collapsed card without the lens shows only the status chips`() {
        assertEquals(listOf(SheetSectionId.STATUS), countryCardSections(lens = false, expanded = false, advisoryApplies = true))
    }

    @Test
    fun `expanded sheet reads the status chips, then visa, then advisory whichever lens is on`() {
        for (lens in listOf(true, false)) {
            assertEquals(
                listOf(SheetSectionId.STATUS, SheetSectionId.VISA, SheetSectionId.ADVISORY, SheetSectionId.FOOTER),
                countryCardSections(lens, expanded = true, advisoryApplies = true),
            )
        }
    }

    @Test
    fun `expanded sheet drops the advisory for the home country and keeps the rest in order`() {
        assertEquals(
            listOf(SheetSectionId.STATUS, SheetSectionId.VISA, SheetSectionId.FOOTER),
            countryCardSections(false, expanded = true, advisoryApplies = false),
        )
    }

    @Test
    fun `data blocks follow the advisory in order and the footer closes the sheet`() {
        val info = listOf(SheetSectionId.WEATHER, SheetSectionId.PLUGS, SheetSectionId.HOLIDAYS)
        assertEquals(
            listOf(SheetSectionId.STATUS, SheetSectionId.VISA, SheetSectionId.ADVISORY) + info + SheetSectionId.FOOTER,
            countryCardSections(true, expanded = true, advisoryApplies = true, info = info),
        )
    }

    @Test
    fun `the collapsed card never carries data blocks or the footer`() {
        val info = listOf(SheetSectionId.WEATHER)
        for (lens in listOf(true, false)) {
            val c = countryCardSections(lens, expanded = false, advisoryApplies = true, info = info)
            assertFalse(SheetSectionId.WEATHER in c)
            assertFalse(SheetSectionId.FOOTER in c)
        }
    }

    @Test
    fun `the collapsed card never carries the advisory`() {
        for (lens in listOf(true, false)) {
            assertFalse(SheetSectionId.ADVISORY in countryCardSections(lens, expanded = false, advisoryApplies = true))
        }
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

    @Test
    fun `a collapsed card released past the dismiss threshold is dismissed`() {
        assertTrue(sheetDismissOnRelease(0f, 100f, 0f, 100f))
        assertFalse(sheetDismissOnRelease(0f, 99f, 0f, 100f))
    }

    @Test
    fun `a downward fling dismisses even a short drag but a slow one does not`() {
        assertTrue(sheetDismissOnRelease(0f, 5f, SHEET_FLING_PX_PER_SEC, 100f))
        assertFalse(sheetDismissOnRelease(0f, 5f, SHEET_FLING_PX_PER_SEC - 1f, 100f))
    }

    @Test
    fun `an upward drag or fling never dismisses`() {
        assertEquals(0f, sheetDismissOffsetAfterDrag(0f, 0f, -50f), 0f)
        assertFalse(sheetDismissOnRelease(0f, 0f, -2000f, 100f))
        assertFalse(sheetDismissOnRelease(0f, 0f, 2000f, 100f))
    }

    @Test
    fun `an expanded or part-open card never dismisses and never moves down`() {
        assertFalse(sheetDismissOnRelease(0.3f, 500f, 5000f, 100f))
        assertFalse(sheetDismissOnRelease(1f, 500f, 5000f, 100f))
        assertEquals(0f, sheetDismissOffsetAfterDrag(0.5f, 0f, 80f), 0f)
    }

    @Test
    fun `dragging down then back up returns the card to rest and no further`() {
        val down = sheetDismissOffsetAfterDrag(0f, 0f, 60f)
        assertEquals(60f, down, 0f)
        assertEquals(0f, sheetDismissOffsetAfterDrag(0f, down, -80f), 0f)
    }
}
