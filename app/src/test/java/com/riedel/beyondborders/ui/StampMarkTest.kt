package com.riedel.beyondborders.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StampMarkTest {
    @Test
    fun `inner ring sits inside the outer ring and both stay within the square`() {
        val g = stampGeometry(100f)
        assertTrue(g.innerInset > g.outerInset + g.outerStroke / 2f)
        assertTrue(g.innerInset < 50f)
        assertTrue(g.outerInset >= 0f)
    }

    @Test
    fun `geometry scales linearly with the size`() {
        val a = stampGeometry(100f)
        val b = stampGeometry(200f)
        assertEquals(a.corner * 2, b.corner, 0.001f)
        assertEquals(a.innerInset * 2, b.innerInset, 0.001f)
    }

    @Test
    fun `longer labels get smaller type`() {
        assertTrue(stampLabelFraction(1) > stampLabelFraction(2))
        assertTrue(stampLabelFraction(2) > stampLabelFraction(3))
        assertTrue(stampLabelFraction(3) > stampLabelFraction(5))
    }
}
