package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.data.info.CountryInfoData
import com.riedel.beyondborders.data.info.EntryLink
import com.riedel.beyondborders.data.info.Fact
import com.riedel.beyondborders.data.info.FactHolidays
import com.riedel.beyondborders.data.info.FactsData
import com.riedel.beyondborders.data.info.Holiday
import com.riedel.beyondborders.data.info.PlaceFacts
import com.riedel.beyondborders.data.info.parseEntry
import com.riedel.beyondborders.data.visa.VisaCategory
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetExtrasTest {
    private fun info(vararg years: Pair<Int, List<Holiday>>) =
        HolidaysInfo("en_US", years.map { HolidayYear(it.first, it.second) })

    @Test
    fun `holidays from today through seven days later are upcoming and both ends count`() {
        val i = info(2026 to listOf(Holiday("12-10", "Yesterday"), Holiday("12-11", "Today"), Holiday("12-18", "Edge"), Holiday("12-19", "Too far")))
        assertEquals(listOf("Today", "Edge"), upcomingHolidays(i, LocalDate.of(2026, 12, 11)).map { it.name })
    }

    @Test
    fun `a list read in late December reaches into next year's January`() {
        val i = info(2026 to listOf(Holiday("12-31", "NYE")), 2027 to listOf(Holiday("01-01", "New Year"), Holiday("01-06", "Epiphany"), Holiday("01-20", "Later")))
        assertEquals(listOf("NYE", "New Year", "Epiphany"), upcomingHolidays(i, LocalDate.of(2026, 12, 30)).map { it.name })
    }

    @Test
    fun `a Feb 29 in a common year is skipped and in a leap year kept`() {
        val common = info(2027 to listOf(Holiday("02-29", "Leap day")))
        assertTrue(upcomingHolidays(common, LocalDate.of(2027, 2, 27)).isEmpty())
        val leap = info(2028 to listOf(Holiday("02-29", "Leap day")))
        assertEquals(1, upcomingHolidays(leap, LocalDate.of(2028, 2, 27)).size)
        assertEquals(0, holidayCountFor(common))
    }

    @Test
    fun `the show-all count is the rows the expanded list shows across every year`() {
        val i = info(2027 to listOf(Holiday("01-01", "A"), Holiday("02-29", "Leap day")), 2028 to listOf(Holiday("02-29", "Leap day"), Holiday("03-01", "B")))
        assertEquals(3, holidayCountFor(i))
    }

    @Test
    fun `no holidays in the window and an empty list are both empty`() {
        assertTrue(upcomingHolidays(info(2026 to listOf(Holiday("05-01", "Labour"))), LocalDate.of(2026, 12, 1)).isEmpty())
        assertTrue(upcomingHolidays(HolidaysInfo("en_US", emptyList()), LocalDate.of(2026, 12, 1)).isEmpty())
    }

    @Test
    fun `temperature bands switch exactly at 10 and 22 degrees with both boundaries mild`() {
        assertEquals(TempBand.COLD, tempBand(99))
        assertEquals(TempBand.MILD, tempBand(100))
        assertEquals(TempBand.MILD, tempBand(220))
        assertEquals(TempBand.HOT, tempBand(221))
        assertEquals(TempBand.COLD, tempBand(-50))
        assertEquals(100, celsiusTenths(10.0))
    }

    @Test
    fun `a touch maps to its twelfth and clamps at both ends`() {
        assertEquals(0, monthIndexAt(0f, 1200))
        assertEquals(0, monthIndexAt(99f, 1200))
        assertEquals(1, monthIndexAt(100f, 1200))
        assertEquals(11, monthIndexAt(1199f, 1200))
        assertEquals(11, monthIndexAt(5000f, 1200))
        assertEquals(0, monthIndexAt(-30f, 1200))
        assertEquals(0, monthIndexAt(10f, 0))
    }

    @Test
    fun `plugs that fit a socket letter are shared and plugs fitting none need an adapter`() {
        assertEquals(PlugHint.Fits(listOf("C", "E", "F")), plugHint(listOf("C", "E", "F"), listOf("F", "C", "N")))
        assertEquals(PlugHint.Fits(listOf("A", "B")), plugHint(listOf("A", "B"), listOf("A")))
        assertEquals(PlugHint.NeedsAdapter, plugHint(listOf("G"), listOf("A", "B")))
    }

    @Test
    fun `no home plug data or no destination plugs gives no hint`() {
        assertNull(plugHint(listOf("G"), null))
        assertNull(plugHint(listOf("G"), emptyList()))
        assertNull(plugHint(emptyList(), listOf("A")))
    }

    @Test
    fun `local time follows the zone and the phone's clock style`() {
        val now = Instant.parse("2026-12-11T07:32:00Z")
        assertEquals("14:32", localTimeText(now, "Asia/Bangkok", Locale.US, true))
        assertEquals("2:32 PM", localTimeText(now, "Asia/Bangkok", Locale.US, false))
        assertNull(localTimeText(now, "Nowhere/Land", Locale.US, true))
    }

    @Test
    fun `local time is right on both sides of a DST switch`() {
        // Berlin: UTC+1 in winter, UTC+2 after 29 March 2026.
        assertEquals("03:30", localTimeText(Instant.parse("2026-03-29T01:30:00Z"), "Europe/Berlin", Locale.US, true))
        assertEquals("01:59", localTimeText(Instant.parse("2026-03-29T00:59:00Z"), "Europe/Berlin", Locale.US, true))
    }

    @Test
    fun `the tick waits for the next whole minute and never for zero`() {
        assertEquals(60_000L, millisToNextMinute(Instant.parse("2026-12-11T07:32:00Z")))
        assertEquals(1_000L, millisToNextMinute(Instant.parse("2026-12-11T07:32:59Z")))
    }

    private val link = EntryLink("https://evisa.example.gov/", "evisa.example.gov", LocalDate.of(2026, 12, 1))
    private val today = LocalDate.of(2026, 12, 11)

    @Test
    fun `the entry row shows for e-visa and ETA only`() {
        assertEquals(link, entryRowFor(VisaCategory.E_VISA, link, today))
        assertEquals(link, entryRowFor(VisaCategory.ETA, link, today))
        for (c in VisaCategory.entries - setOf(VisaCategory.E_VISA, VisaCategory.ETA)) assertNull(c.name, entryRowFor(c, link, today))
        assertNull(entryRowFor(null, link, today))
        assertNull(entryRowFor(VisaCategory.E_VISA, null, today))
    }

    @Test
    fun `an entry link last checked more than 120 days ago is not offered`() {
        val edge = link.copy(checkedAt = today.minusDays(120))
        assertEquals(edge, entryRowFor(VisaCategory.E_VISA, edge, today))
        assertNull(entryRowFor(VisaCategory.E_VISA, link.copy(checkedAt = today.minusDays(121)), today))
    }

    @Test
    fun `entry json keeps good places and drops malformed ones without failing`() {
        val text = """{"places":{"aa":{"url":"https://a.gov/x","checkedAt":"2026-12-01"},
            "BB":{"url":"http://insecure.gov/","checkedAt":"2026-12-01"},
            "CC":{"url":"https://c.gov/"},"DD":{"checkedAt":"2026-12-01"},"EE":"nope",
            "FF":{"url":"https://f.gov/","checkedAt":"yesterday"}}}"""
        assertEquals(setOf("AA"), parseEntry(text)!!.keys)
        assertEquals("a.gov", parseEntry(text)!!["AA"]!!.host)
        assertNull(parseEntry("not json"))
        assertNull(parseEntry("""{"nothing":1}"""))
    }

    @Test
    fun `sheetInfoFor wires the plug hint, skips it for the home country and carries the entry link`() {
        val fresh = "2026-12-11"
        fun place(plugs: List<String>) = PlaceFacts(plugs = Fact(plugs, fresh))
        val data = CountryInfoData(
            null,
            FactsData(fresh, emptyList(), mapOf("TH" to place(listOf("A", "B", "C")), "DE" to place(listOf("C", "F")), "GB" to place(listOf("G")))),
            mapOf("TH" to link),
        )
        val now = Instant.parse("2026-12-11T12:00:00Z")
        val th = sheetInfoFor("TH", data, today, now, homeCode = "DE", visaCategory = VisaCategory.E_VISA)
        assertEquals(PlugHint.Fits(listOf("C")), th.plugHint)
        assertEquals(link, th.entry)
        assertEquals(PlugHint.NeedsAdapter, sheetInfoFor("GB", data, today, now, homeCode = "DE").plugHint)
        assertNull(sheetInfoFor("DE", data, today, now, homeCode = "DE").plugHint)
        assertNull(sheetInfoFor("TH", data, today, now, homeCode = "XX").plugHint)
        assertNull(sheetInfoFor("TH", data, today, now, homeCode = "DE", visaCategory = VisaCategory.VISA_FREE).entry)
    }

    @Test
    fun `the sheet and the Passport row share one entry rule keyed on the upper-cased place code`() {
        val data = CountryInfoData(null, null, mapOf("TH" to link))
        assertEquals(link, entryLinkFor("th", data, VisaCategory.ETA, today))
        assertEquals(sheetInfoFor("TH", data, today, Instant.now(), visaCategory = VisaCategory.ETA).entry, entryLinkFor("TH", data, VisaCategory.ETA, today))
        assertNull(entryLinkFor("TH", data, VisaCategory.VISA_FREE, today))
        assertNull(entryLinkFor("DE", data, VisaCategory.E_VISA, today))
        assertNull(entryLinkFor("TH", null, VisaCategory.E_VISA, today))
        assertNull(entryLinkFor("TH", data, VisaCategory.E_VISA, today.plusDays(200)))
    }

    @Test
    fun `the footer carries the entry credit only when given`() {
        val with = sheetFooterLines("visa", null, null, false, "check", entryCredit = "Entry links")
        assertEquals(listOf("visa", "Entry links"), with)
        assertEquals(listOf("visa"), sheetFooterLines("visa", null, null, false, "check"))
    }
}

class HiddenForAgeTest {
    private val today = LocalDate.of(2026, 12, 16)
    private val now = Instant.parse("2026-12-16T12:00:00Z")
    private val freshDay = "2026-12-01"
    private val oldDay = "2024-01-01"
    private fun facts(asOf: String, years: List<Int> = listOf(2026)) =
        FactsData("${today}T00:00:00Z", years, mapOf("TH" to PlaceFacts(plugs = Fact(listOf("A"), asOf))))
    private fun link(checked: LocalDate) = EntryLink("https://x.example/", "x.example", checked)
    private fun vaccines(asOf: String, vararg codes: String) = com.riedel.beyondborders.data.info.parseVaccineAdvice(
        """{"asOf":"$asOf","places":{${codes.joinToString(",") { """"$it":{"req":[],"most":["HEPATITIS_A"],"some":[],"regional":false,"url":"https://x.example"}""" }}}}""",
    )

    @Test
    fun `fresh data in all three files hides nothing`() {
        val d = CountryInfoData(null, facts(freshDay), mapOf("TH" to link(today.minusDays(5))), vaccines = vaccines("2026-12-10", "TH"))
        assertFalse(hiddenForAge("TH", d, VisaCategory.E_VISA, today, now))
    }

    @Test
    fun `no data at all or a place the files do not cover is not hidden for age`() {
        assertFalse(hiddenForAge("TH", null, null, today, now))
        val d = CountryInfoData(null, facts(oldDay), mapOf("TH" to link(today.minusDays(900))), vaccines = vaccines("2020-01-01", "TH"))
        assertFalse(hiddenForAge("FR", d, VisaCategory.E_VISA, today, now))
    }

    @Test
    fun `vaccines older than the limit that list the place count as hidden`() {
        val d = CountryInfoData(null, null, vaccines = vaccines(today.minusDays(181).toString(), "TH"))
        assertTrue(hiddenForAge("th", d, null, today, now))
        assertFalse(hiddenForAge("TH", CountryInfoData(null, null, vaccines = vaccines(today.minusDays(180).toString(), "TH")), null, today, now))
    }

    @Test
    fun `an old entry link counts only where the visa answer would have shown it`() {
        val d = CountryInfoData(null, null, mapOf("TH" to link(today.minusDays(121))))
        assertTrue(hiddenForAge("TH", d, VisaCategory.ETA, today, now))
        assertFalse(hiddenForAge("TH", d, VisaCategory.VISA_FREE, today, now))
        assertFalse(hiddenForAge("TH", d, null, today, now))
    }

    @Test
    fun `a stale fact counts and so do holidays when the file years miss this year`() {
        assertTrue(hiddenForAge("TH", CountryInfoData(null, facts(oldDay)), null, today, now))
        val h = Fact(FactHolidays("en", mapOf(2026 to listOf(Holiday("01-01", "New Year")))), freshDay)
        val noYear = FactsData("${today}T00:00:00Z", listOf(2025), mapOf("TH" to PlaceFacts(holidays = h)))
        assertTrue(hiddenForAge("TH", CountryInfoData(null, noYear), null, today, now))
        assertFalse(hiddenForAge("TH", CountryInfoData(null, facts(freshDay)), null, today, now))
    }

    @Test
    fun `empty values and empty holiday lists are not hidden for age`() {
        val emptyPlugs = FactsData("${today}T00:00:00Z", listOf(2026), mapOf("TH" to PlaceFacts(plugs = Fact(emptyList(), oldDay))))
        assertFalse(hiddenForAge("TH", CountryInfoData(null, emptyPlugs), null, today, now))
        val emptyHolidays = Fact(FactHolidays("en", emptyMap()), freshDay)
        val noYear = FactsData("${today}T00:00:00Z", listOf(2025), mapOf("TH" to PlaceFacts(holidays = emptyHolidays)))
        assertFalse(hiddenForAge("TH", CountryInfoData(null, noYear), null, today, now))
    }

    @Test
    fun `the passport country's stale plugs and driving side count when they would have changed the sheet`() {
        fun d(homeAsOf: String) = CountryInfoData(null, FactsData(
            "${today}T00:00:00Z", listOf(2026),
            mapOf(
                "TH" to PlaceFacts(plugs = Fact(listOf("A"), freshDay), driving = Fact("left", freshDay)),
                "DE" to PlaceFacts(plugs = Fact(listOf("C"), homeAsOf), driving = Fact("right", homeAsOf)),
            ),
        ))
        assertTrue(hiddenForAge("TH", d(oldDay), null, today, now, homeCode = "DE"))
        assertFalse(hiddenForAge("TH", d(freshDay), null, today, now, homeCode = "DE"))
    }

    @Test
    fun `the flag is true exactly when the stale sheet is missing something the fresh one shows`() {
        val holidays = { asOf: String -> Fact(FactHolidays("en", mapOf(2026 to listOf(Holiday("01-01", "New Year")))), asOf) }
        fun data(asOf: String, years: List<Int> = listOf(2026)) = CountryInfoData(null, FactsData(
            "${today}T00:00:00Z", years,
            mapOf("TH" to PlaceFacts(
                plugs = Fact(listOf("A"), asOf), currencies = Fact(listOf("THB"), asOf),
                timezones = Fact(listOf("Asia/Bangkok"), asOf), driving = Fact("left", asOf), holidays = holidays(asOf),
            )),
        ))
        val fresh = sheetInfoFor("TH", data(freshDay), today, now)
        assertTrue(fresh.plugs.isNotEmpty() && fresh.currencies.isNotEmpty() && fresh.basics != null && fresh.holidays != null)
        assertFalse(fresh.hiddenForAge)
        val stale = sheetInfoFor("TH", data(oldDay), today, now)
        assertEquals(SheetInfo(), stale.copy(hiddenForAge = false))
        assertTrue(stale.hiddenForAge)
        val noYear = sheetInfoFor("TH", data(freshDay, years = listOf(2025)), today, now)
        assertNull(noYear.holidays)
        assertTrue(noYear.hiddenForAge)
    }

    @Test
    fun `the footer carries the note last and only when given`() {
        assertEquals(listOf("climate", "note"), sheetFooterLines(null, null, "climate", false, "check", hiddenForAgeNote = "note"))
        assertEquals(listOf("climate"), sheetFooterLines(null, null, "climate", false, "check"))
    }
}
