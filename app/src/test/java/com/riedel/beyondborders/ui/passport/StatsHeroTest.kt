package com.riedel.beyondborders.ui.passport

import com.riedel.beyondborders.data.place.Bounds
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class StatsHeroTest {
    private fun place(code: String) =
        Place(code, code, "Europe", "R", code, false, true, 10.0, 10.0, Bounds(0.0, 0.0, 1.0, 1.0), 1L)

    private val places = listOf("FR", "DE", "IT", "ES", "XA", "AT").map(::place)

    @Test
    fun `hero flags are lived places first then visited, each by code`() {
        val statuses = mapOf("FR" to PlaceStatus.VISITED, "DE" to PlaceStatus.LIVED, "AT" to PlaceStatus.VISITED, "IT" to PlaceStatus.WISHLIST)
        assertEquals(listOf("DE", "AT", "FR"), heroFlagCodes(places, statuses))
    }

    @Test
    fun `hero flags are capped`() {
        val statuses = places.associate { it.code to PlaceStatus.VISITED }
        assertEquals(2, heroFlagCodes(places, statuses, max = 2).size)
    }

    @Test
    fun `hero flags skip places whose flag file is missing`() {
        val statuses = mapOf("XA" to PlaceStatus.VISITED, "FR" to PlaceStatus.VISITED)
        assertEquals(listOf("FR"), heroFlagCodes(places, statuses, hasFlag = { it != "XA" }))
    }

    @Test
    fun `hero flags are empty when nothing is visited`() {
        assertEquals(emptyList<String>(), heroFlagCodes(places, emptyMap()))
    }
}

class StatsHeroMotionTest {
    @org.junit.Test
    fun `count-up is skipped when the system animator scale is zero`() {
        org.junit.Assert.assertEquals(0, countUpMillis(0f))
        org.junit.Assert.assertTrue(countUpMillis(1f) > 0)
    }

    @org.junit.Test
    fun `the count and arc land exactly on the target at the end of the animation`() {
        org.junit.Assert.assertEquals(13, animatedCount(13, 1f))
        org.junit.Assert.assertEquals(0, animatedCount(13, 0f))
        org.junit.Assert.assertEquals(0.13f, animatedFraction(0.13f, 1f), 1e-6f)
        org.junit.Assert.assertEquals(0f, animatedFraction(0.13f, 0f), 0f)
    }

    @org.junit.Test
    fun `the ring starts complete when animation is off or already played`() {
        org.junit.Assert.assertTrue(countUpStartsDone(played = false, millis = 0))
        org.junit.Assert.assertTrue(countUpStartsDone(played = true, millis = 900))
        org.junit.Assert.assertFalse(countUpStartsDone(played = false, millis = 900))
    }

    @org.junit.Test
    fun `gradient stops stay ascending for tiny and full arcs`() {
        for (f in listOf(0f, 0.01f, 0.5f, 1f)) {
            val s = sweepStops(f)
            org.junit.Assert.assertTrue(s[0] <= s[1] && s[1] <= s[2])
        }
        org.junit.Assert.assertEquals(360f, sweepDegrees(1.5f), 0f)
    }

    @org.junit.Test
    fun `the first-run pin stays inside its square and touches the globe`() {
        val side = 120f
        val g = firstRunGeometry(side)
        org.junit.Assert.assertTrue(g.pinHeadCenter.y - g.pinHeadRadius >= 0f)
        org.junit.Assert.assertTrue(g.pinHeadCenter.x + g.pinHeadRadius <= side)
        org.junit.Assert.assertTrue(g.globeCenter.y + g.globeRadius <= side)
        val dx = g.pinTip.x - g.globeCenter.x
        val dy = g.pinTip.y - g.globeCenter.y
        org.junit.Assert.assertEquals(g.globeRadius, kotlin.math.sqrt(dx * dx + dy * dy), 0.01f * g.globeRadius)
    }
}

class ArcColourTest {
    private val azure = androidx.compose.ui.graphics.Color(0xFF135CC9)
    private val teal = androidx.compose.ui.graphics.Color(0xFF1B9E8F)

    @org.junit.Test
    fun `the arc starts azure and ends teal at every percentage`() {
        for (f in listOf(0.01f, 0.04f, 0.5f, 1f)) {
            org.junit.Assert.assertEquals(azure, arcColorAt(0f, f, azure, teal))
            org.junit.Assert.assertEquals(teal, arcColorAt(f, f, azure, teal))
        }
    }

    @org.junit.Test
    fun `the cap dots sit on the ring at twelve o'clock and at the sweep end`() {
        val c = androidx.compose.ui.geometry.Offset(100f, 100f)
        val top = capCenter(c, 50f, 0f)
        org.junit.Assert.assertEquals(100f, top.x, 0.01f)
        org.junit.Assert.assertEquals(50f, top.y, 0.01f)
        val right = capCenter(c, 50f, 90f)
        org.junit.Assert.assertEquals(150f, right.x, 0.01f)
        org.junit.Assert.assertEquals(100f, right.y, 0.01f)
    }
}
