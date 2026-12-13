package com.riedel.beyondborders.data.info

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BestMonthsTest {
    private val dry = List(12) { 20 }
    private fun temps(vararg v: Double) = v.toList()

    @Test
    fun `a Mediterranean year picks the warm dry shoulder months`() {
        val t = temps(8.0, 9.0, 12.0, 15.0, 19.0, 24.0, 27.0, 27.0, 23.0, 18.0, 13.0, 9.0)
        val r = bestMonths(t, dry)
        assertEquals(BestMonths.Some(setOf(3, 4, 5, 6, 7, 8, 9)), r)
    }

    @Test
    fun `a range across the new year is one wrap-around run`() {
        assertEquals(listOf(10 to 1), monthRuns(setOf(10, 11, 0, 1)))
        val names = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        assertEquals("Nov-Feb", formatMonthRuns(monthRuns(setOf(10, 11, 0, 1)), names, "-"))
    }

    @Test
    fun `separate runs and single months are listed apart`() {
        val names = List(12) { "m$it" }
        assertEquals("m2, m5-m7", formatMonthRuns(monthRuns(setOf(2, 5, 6, 7)), names, "-"))
    }

    @Test
    fun `a full year is one run and an empty set has none`() {
        assertEquals(listOf(0 to 11), monthRuns((0..11).toSet()))
        assertTrue(monthRuns(emptySet()).isEmpty())
    }

    @Test
    fun `a year-round mild dry place is all year`() {
        assertEquals(BestMonths.AllYear, bestMonths(List(12) { 22.0 }, dry))
    }

    @Test
    fun `hot all year says too hot and not an empty list`() {
        assertEquals(BestMonths.None(NoComfortReason.TOO_HOT), bestMonths(List(12) { 35.0 }, dry))
    }

    @Test
    fun `cold all year says too cold`() {
        assertEquals(BestMonths.None(NoComfortReason.TOO_COLD), bestMonths(List(12) { -5.0 }, dry))
    }

    @Test
    fun `a warm place that is wet in every pleasant month says too wet`() {
        val t = List(12) { 20.0 }
        val rain = listOf(300, 300, 300, 300, 300, 300, 300, 300, 300, 300, 300, 300)
        // Relative limit is capped at 150 mm, so a uniformly soaked place has no dry month.
        assertEquals(BestMonths.None(NoComfortReason.TOO_WET), bestMonths(t, rain))
    }

    @Test
    fun `a tropical wet and dry place picks its drier season`() {
        val t = List(12) { 27.0 }
        val rain = listOf(20, 20, 40, 100, 250, 300, 300, 300, 250, 150, 60, 30)
        val r = bestMonths(t, rain) as BestMonths.Some
        assertEquals(setOf(0, 1, 2, 3, 10, 11), r.months)
    }

    @Test
    fun `a hot desert summer and cold winter mix is reported as mixed when nothing fits`() {
        val t = temps(5.0, 6.0, 8.0, 12.0, 30.0, 35.0, 38.0, 38.0, 33.0, 12.0, 8.0, 5.0)
        assertEquals(BestMonths.None(NoComfortReason.MIXED), bestMonths(t, dry))
    }

    @Test
    fun `southern hemisphere months come straight from the data`() {
        val t = temps(26.0, 26.0, 24.0, 20.0, 16.0, 13.0, 12.0, 13.0, 16.0, 20.0, 23.0, 25.0)
        val r = bestMonths(t, dry) as BestMonths.Some
        assertEquals(setOf(0, 1, 2, 3, 4, 8, 9, 10, 11), r.months)
        assertEquals(listOf(8 to 4), monthRuns(r.months))
    }

    @Test
    fun `malformed data is unknown`() {
        assertEquals(BestMonths.Unknown, bestMonths(listOf(20.0), listOf(10)))
    }

    @Test
    fun `month fit distinguishes comfortable shoulder and poor`() {
        val r = BestMonths.Some(setOf(5, 6))
        assertEquals(MonthFit.COMFORTABLE, monthFit(r, 5))
        assertEquals(MonthFit.SHOULDER, monthFit(r, 4))
        assertEquals(MonthFit.SHOULDER, monthFit(r, 7))
        assertEquals(MonthFit.POOR, monthFit(r, 0))
        assertEquals(MonthFit.SHOULDER, monthFit(BestMonths.Some(setOf(0)), 11))
        assertEquals(MonthFit.POOR, monthFit(BestMonths.None(NoComfortReason.MIXED), 3))
    }

    @Test
    fun `ten hot months and two mild wet ones say too hot not too wet`() {
        val t = List(10) { 33.0 } + listOf(20.0, 20.0)
        val rain = List(10) { 10 } + listOf(400, 400)
        assertEquals(BestMonths.None(NoComfortReason.TOO_HOT), bestMonths(t, rain))
    }

    @Test
    fun `ten mild wet months and two cold ones say too wet`() {
        val t = List(10) { 20.0 } + listOf(2.0, 2.0)
        assertEquals(BestMonths.None(NoComfortReason.TOO_WET), bestMonths(t, List(12) { 400 }))
    }
}
