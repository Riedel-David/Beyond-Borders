package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.data.info.ClimateData
import com.riedel.beyondborders.data.info.ClimateEntry
import com.riedel.beyondborders.data.info.CountryInfoData
import com.riedel.beyondborders.data.info.Fact
import com.riedel.beyondborders.data.info.FactHolidays
import com.riedel.beyondborders.data.info.FactsData
import com.riedel.beyondborders.data.info.Holiday
import com.riedel.beyondborders.data.info.PlaceFacts
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetInfoTest {
    private val today = LocalDate.of(2026, 12, 11)
    private val now = Instant.parse("2026-12-11T12:00:00Z")
    private val fresh = "2026-12-11"

    private fun <T> f(v: T, a: String = fresh) = Fact(v, a)
    private val climate = ClimateData(mapOf("DE" to ClimateEntry(List(12) { it.toDouble() }, List(12) { it }, true)))
    private val holidays = FactHolidays(
        "en_US",
        mapOf(2026 to listOf(Holiday("01-01", "New Year's Day")), 2027 to listOf(Holiday("01-01", "New Year's Day"))),
    )
    private val full = PlaceFacts(
        plugs = f(listOf("C", "F")), currencies = f(listOf("EUR"), "49.0.0"),
        timezones = f(listOf("Europe/Zurich", "Europe/Berlin"), "2026f"), driving = f("right"),
        holidays = f(holidays, "0.110"),
    )
    private fun data(p: PlaceFacts = full, years: List<Int> = listOf(2026, 2027), gen: String = "2026-12-11T10:00:00Z") =
        CountryInfoData(climate, FactsData(gen, years, mapOf("DE" to p)))

    @Test
    fun `a place with everything gets every block in the owner's order`() {
        assertEquals(
            listOf(
                SheetSectionId.WEATHER, SheetSectionId.PLUGS,
                SheetSectionId.MONEY, SheetSectionId.BASICS, SheetSectionId.HOLIDAYS,
            ),
            sheetInfoFor("de", data(), today, now).sections(),
        )
    }

    @Test
    fun `a place with no data has no blocks at all`() {
        assertEquals(emptyList<SheetSectionId>(), sheetInfoFor("GL", data(), today, now).sections())
        assertEquals(emptyList<SheetSectionId>(), sheetInfoFor("DE", null, today, now).sections())
        assertEquals(emptyList<SheetSectionId>(), sheetInfoFor("DE", CountryInfoData(null, null), today, now).sections())
    }

    @Test
    fun `a territory with facts but no climate row gets no weather and still the rest`() {
        val d = CountryInfoData(ClimateData(emptyMap()), FactsData("2026-12-11", listOf(2026), mapOf("DE" to full)))
        val s = sheetInfoFor("DE", d, today, now).sections()
        assertFalse(SheetSectionId.WEATHER in s)
        assertTrue(SheetSectionId.PLUGS in s)
    }

    @Test
    fun `a dated field older than eighteen months is hidden and the boundary day is kept`() {
        val kept = sheetInfoFor("DE", data(full.copy(plugs = f(listOf("C"), "2025-06-11"))), today, now)
        assertEquals(listOf("C"), kept.plugs)
        val hidden = sheetInfoFor("DE", data(full.copy(plugs = f(listOf("C"), "2025-06-10"))), today, now)
        assertTrue(hidden.plugs.isEmpty())
        assertFalse(SheetSectionId.PLUGS in hidden.sections())
    }

    @Test
    fun `a versioned field takes the age of the file`() {
        assertTrue(factIsFresh("49.0.0", "2026-12-11T10:00:00Z", today))
        assertFalse(factIsFresh("49.0.0", "2024-01-01T10:00:00Z", today))
        assertTrue("an unreadable stamp is not a reason to hide", factIsFresh("x", "y", today))
    }

    @Test
    fun `climate never goes stale by age`() {
        val s = sheetInfoFor("DE", data(gen = "2020-01-01T00:00:00Z", p = PlaceFacts()), today, now)
        assertNotNull(s.weather)
    }

    @Test
    fun `stale basics members drop out and an empty basics block is absent`() {
        val old = "2020-01-01"
        val p = PlaceFacts(driving = f("left", old), timezones = f(listOf("Europe/Berlin"), fresh))
        val b = sheetInfoFor("DE", data(p), today, now).basics!!
        assertNull(b.drivesLeft)
        assertEquals("UTC+1", b.zone!!.label)
        assertNull(sheetInfoFor("DE", data(PlaceFacts(driving = f("left", old))), today, now).basics)
    }

    @Test
    fun `holidays show this year and next, never a past year`() {
        val h = holidaysInfo("en_US", mapOf(2025 to listOf(Holiday("01-01", "a")), 2026 to listOf(Holiday("01-01", "b")), 2027 to listOf(Holiday("01-01", "c"))), listOf(2025, 2026, 2027), 2026)!!
        assertEquals(listOf(2026, 2027), h.years.map { it.year })
    }

    @Test
    fun `holidays are absent when the file does not list the current year`() {
        assertNull(holidaysInfo("en_US", mapOf(2026 to listOf(Holiday("01-01", "b"))), listOf(2026, 2027), 2028))
        assertNull(sheetInfoFor("DE", data(years = listOf(2025, 2026)), today.plusYears(1), now).holidays)
    }

    @Test
    fun `holidays keep only the current year when next year is not in the file`() {
        val h = holidaysInfo("en_US", mapOf(2026 to listOf(Holiday("01-01", "b")), 2027 to listOf(Holiday("01-01", "c"))), listOf(2026), 2026)!!
        assertEquals(listOf(2026), h.years.map { it.year })
    }

    @Test
    fun `utc offsets are written the short way`() {
        assertEquals("UTC", formatUtcOffset(0))
        assertEquals("UTC+1", formatUtcOffset(3600))
        assertEquals("UTC+5:30", formatUtcOffset(19800))
        assertEquals("UTC-3", formatUtcOffset(-10800))
        assertEquals("UTC-9:30", formatUtcOffset(-34200))
    }

    @Test
    fun `zones with the same offset are one zone and differing ones say and others`() {
        assertEquals(ZoneSummary("UTC+1", false), zoneSummary(listOf("Europe/Zurich", "Europe/Berlin"), now))
        assertEquals(ZoneSummary("UTC+3", true), zoneSummary(listOf("Europe/Moscow", "Asia/Yekaterinburg"), now))
        assertEquals(ZoneSummary("UTC-5", true), zoneSummary(listOf("America/New_York", "America/Los_Angeles"), now))
    }

    @Test
    fun `daylight saving follows the instant asked for`() {
        assertEquals("UTC+2", zoneSummary(listOf("Europe/Berlin"), Instant.parse("2026-07-01T00:00:00Z"))!!.label)
        assertEquals("UTC+1", zoneSummary(listOf("Europe/Berlin"), now)!!.label)
    }

    @Test
    fun `an unknown zone id is shown by name and no zone is no summary`() {
        assertEquals("Mars/Olympus", zoneSummary(listOf("Mars/Olympus"), now)!!.label)
        assertNull(zoneSummary(emptyList(), now))
    }

    @Test
    fun `the driving side shows only where it differs from the passport country`() {
        assertEquals(true, drivingRowFor(destinationLeft = true, homeLeft = false))
        assertEquals(false, drivingRowFor(destinationLeft = false, homeLeft = true))
        assertNull(drivingRowFor(destinationLeft = false, homeLeft = false))
        assertNull(drivingRowFor(destinationLeft = true, homeLeft = true))
    }

    @Test
    fun `the driving side is always shown with no passport or no home value, and never invented`() {
        assertEquals(true, drivingRowFor(destinationLeft = true, homeLeft = null))
        assertEquals(false, drivingRowFor(destinationLeft = false, homeLeft = null))
        assertNull(drivingRowFor(destinationLeft = null, homeLeft = false))
        assertNull(drivingRowFor(destinationLeft = null, homeLeft = null))
    }

    @Test
    fun `the sheet drops the driving row at home and for a same-side passport and keeps it otherwise`() {
        val gb = PlaceFacts(driving = f("left"), timezones = f(listOf("Europe/London"), "2026f"))
        val us = PlaceFacts(driving = f("right"))
        val d = CountryInfoData(null, FactsData("2026-12-11T10:00:00Z", listOf(2026), mapOf("GB" to gb, "US" to us, "DE" to full)))
        assertEquals(true, sheetInfoFor("GB", d, today, now, homeCode = "DE").basics!!.drivesLeft)
        assertNull("same side", sheetInfoFor("GB", d, today, now, homeCode = "gb").basics!!.drivesLeft)
        assertNull("both right-hand", sheetInfoFor("DE", d, today, now, homeCode = "US").basics!!.drivesLeft)
        assertEquals("no passport shows it", true, sheetInfoFor("GB", d, today, now).basics!!.drivesLeft)
        assertEquals("home without data shows it", true, sheetInfoFor("GB", d, today, now, homeCode = "FR").basics!!.drivesLeft)
    }

    @Test
    fun `a basics block left with no zone and no driving row is absent`() {
        val d = CountryInfoData(null, FactsData("2026-12-11T10:00:00Z", listOf(2026), mapOf("DE" to PlaceFacts(driving = f("right")), "US" to PlaceFacts(driving = f("right")))))
        assertNull(sheetInfoFor("DE", d, today, now, homeCode = "US").basics)
    }

    @Test
    fun `plug letters the home plugs do not cover are flagged`() {
        assertEquals(setOf("A", "B"), flaggedPlugs(listOf("A", "B", "C", "F"), PlugHint.Fits(listOf("C", "F"))))
        assertEquals(emptySet<String>(), flaggedPlugs(listOf("C", "F"), PlugHint.Fits(listOf("C", "F"))))
        assertEquals(setOf("G"), flaggedPlugs(listOf("G"), PlugHint.NeedsAdapter))
        assertEquals("no hint, no flag", emptySet<String>(), flaggedPlugs(listOf("G"), null))
    }

    @Test
    fun `the holiday language is named only when it is neither English nor the reader's own`() {
        assertNull(holidayLanguageNote("en_US", Locale.GERMAN))
        assertNull(holidayLanguageNote("de_DE", Locale.GERMAN))
        assertNull(holidayLanguageNote("", Locale.US))
        assertEquals("German", holidayLanguageNote("de_DE", Locale.US))
        assertEquals("Spanisch", holidayLanguageNote("es", Locale.GERMAN))
    }

    @Test
    fun `holiday dates are localised and an impossible date is skipped`() {
        assertEquals("Jan 1, 2026", formatHoliday(Holiday("01-01", "x"), 2026, Locale.US))
        assertNull(formatHoliday(Holiday("02-29", "x"), 2026, Locale.US))
        assertNotNull(formatHoliday(Holiday("02-29", "x"), 2028, Locale.US))
        assertNull(formatHoliday(Holiday("garbage", "x"), 2026, Locale.US))
    }

    @Test
    fun `bars stay inside zero to one and a below-freezing month still has a bar`() {
        val b = barFractions(listOf(-10.0, 0.0, 20.0))
        assertTrue(b.all { it in 0.04f..1f })
        assertEquals(1f, b[2], 0f)
        assertTrue(b[0] < b[1] && b[1] < b[2])
        assertEquals(12, barFractions(List(12) { 0.0 }).size)
    }

    @Test
    fun `the footer says each thing once and borrows the official-sources wording only when the visa notice is absent`() {
        val check = "Check official sources."
        assertEquals(
            listOf("visa notice (check official government sources)", "advisories as of", "climate"),
            sheetFooterLines("visa notice (check official government sources)", "advisories as of", "climate", true, check),
        )
        assertEquals(listOf("advisories as of", check, "climate"), sheetFooterLines(null, "advisories as of", "climate", false, check))
        assertEquals(listOf(check), sheetFooterLines(null, null, null, true, check))
        assertEquals(listOf("climate"), sheetFooterLines(null, null, "climate", false, check))
        assertEquals(emptyList<String>(), sheetFooterLines(null, null, null, false, check))
    }

    @Test
    fun `currency codes get their full name in the locale and unknown codes stay bare`() {
        assertEquals(listOf("EUR \u00B7 Euro"), currencyLabels(listOf("EUR"), Locale.ENGLISH))
        assertEquals(listOf("USD \u00B7 US-Dollar"), currencyLabels(listOf("USD"), Locale.GERMAN))
        assertEquals(listOf("XXQ"), currencyLabels(listOf("XXQ"), Locale.ENGLISH))
    }

    private fun flaggedFor(destination: List<String>, home: List<String>) =
        flaggedPlugs(destination, plugHint(destination, home))

    @Test
    fun `Poland E and C sockets flag nothing for a home of C and F`() {
        assertEquals(emptySet<String>(), flaggedFor(listOf("E", "C"), listOf("C", "F")))
    }

    @Test
    fun `a home of F only visiting E flags E`() {
        assertEquals(setOf("E"), flaggedFor(listOf("E"), listOf("F")))
    }

    @Test
    fun `a home of A visiting B flags nothing`() {
        assertEquals(emptySet<String>(), flaggedFor(listOf("B"), listOf("A")))
    }

    @Test
    fun `a home of B visiting A flags A`() {
        assertEquals(setOf("A"), flaggedFor(listOf("A"), listOf("B")))
    }

    @Test
    fun `a US home of A and B visiting Germany flags both C and F`() {
        assertEquals(setOf("C", "F"), flaggedFor(listOf("C", "F"), listOf("A", "B")))
    }
}
