package com.riedel.beyondborders.ui.settings

import com.riedel.beyondborders.data.info.EntryLink
import com.riedel.beyondborders.data.info.Fact
import com.riedel.beyondborders.data.info.FactHolidays
import com.riedel.beyondborders.data.info.FactsData
import com.riedel.beyondborders.data.info.PlaceFacts
import java.time.LocalDate
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class DataStatusTest {
    private val today = LocalDate.of(2026, 12, 16)
    private fun status(kind: DatasetKind, daysOld: Long) = dataStatusOf(kind, today.minusDays(daysOld), today)

    @Test fun `visa data is current to 120 days then getting old then out of date after a year`() {
        assertEquals(DataStatus.CURRENT, status(DatasetKind.VISA, 120))
        assertEquals(DataStatus.GETTING_OLD, status(DatasetKind.VISA, 121))
        assertEquals(DataStatus.GETTING_OLD, status(DatasetKind.VISA, 365))
        assertEquals(DataStatus.OUT_OF_DATE, status(DatasetKind.VISA, 366))
    }

    @Test fun `advisories are current to 30 days then getting old then out of date after 90`() {
        assertEquals(DataStatus.CURRENT, status(DatasetKind.ADVISORY, 30))
        assertEquals(DataStatus.GETTING_OLD, status(DatasetKind.ADVISORY, 31))
        assertEquals(DataStatus.GETTING_OLD, status(DatasetKind.ADVISORY, 90))
        assertEquals(DataStatus.OUT_OF_DATE, status(DatasetKind.ADVISORY, 91))
    }

    @Test fun `entry links go straight from current to out of date after 120 days`() {
        assertEquals(DataStatus.CURRENT, status(DatasetKind.ENTRY, 120))
        assertEquals(DataStatus.OUT_OF_DATE, status(DatasetKind.ENTRY, 121))
    }

    @Test fun `vaccine advice goes from current to out of date after 180 days`() {
        assertEquals(DataStatus.CURRENT, status(DatasetKind.VACCINES, 180))
        assertEquals(DataStatus.OUT_OF_DATE, status(DatasetKind.VACCINES, 181))
    }

    @Test fun `facts go from current to out of date after 18 months`() {
        assertEquals(DataStatus.CURRENT, dataStatusOf(DatasetKind.FACTS, today.minusMonths(18), today))
        assertEquals(DataStatus.OUT_OF_DATE, dataStatusOf(DatasetKind.FACTS, today.minusMonths(18).minusDays(1), today))
    }

    @Test fun `climate has no age limit whatever its date`() {
        assertEquals(DataStatus.NO_LIMIT, status(DatasetKind.CLIMATE, 5000))
        assertEquals(DataStatus.NO_LIMIT, dataStatusOf(DatasetKind.CLIMATE, null, today))
    }

    @Test fun `a dataset without a readable date is unknown rather than guessed`() {
        DatasetKind.entries.filter { it != DatasetKind.CLIMATE }.forEach {
            assertEquals(DataStatus.UNKNOWN, dataStatusOf(it, null, today))
        }
    }

    @Test fun `a date in the future counts as current`() {
        assertEquals(DataStatus.CURRENT, status(DatasetKind.ADVISORY, -3))
        assertEquals(DataStatus.CURRENT, status(DatasetKind.VISA, -3))
    }

    @Test fun `the limits quoted in the old-data lines are the rules' own constants`() {
        assertEquals(120 to 365, VISA_LIMITS)
        assertEquals(30 to 90, ADVISORY_LIMITS)
        assertEquals(120, ENTRY_LIMIT_DAYS)
        assertEquals(180, VACCINE_LIMIT_DAYS)
        assertEquals(18, FACT_LIMIT_MONTHS)
    }

    @Test fun `age is said in days then weeks then months then years`() {
        fun age(days: Long) = dataAge(today.minusDays(days), today)
        assertEquals(DataAge(AgeUnit.TODAY, 0), age(0))
        assertEquals(DataAge(AgeUnit.TODAY, 0), age(-2))
        assertEquals(DataAge(AgeUnit.DAYS, 1), age(1))
        assertEquals(DataAge(AgeUnit.DAYS, 13), age(13))
        assertEquals(DataAge(AgeUnit.WEEKS, 2), age(14))
        assertEquals(DataAge(AgeUnit.WEEKS, 8), age(59))
        assertEquals(DataAge(AgeUnit.MONTHS, 2), age(60))
        assertEquals(DataAge(AgeUnit.MONTHS, 24), age(729))
        assertEquals(DataAge(AgeUnit.YEARS, 2), age(730))
    }

    @Test fun `a day is read from a plain date or a timestamp and nothing else`() {
        assertEquals(LocalDate.of(2026, 12, 11), parseDataDay("2026-12-11"))
        assertEquals(LocalDate.of(2026, 12, 11), parseDataDay("2026-12-11T13:41:07Z"))
        assertNull(parseDataDay("49.0.0"))
        assertNull(parseDataDay(""))
        assertNull(parseDataDay(null))
    }

    @Test fun `a row carries the status of its own rule and where its copy came from`() {
        val row = datasetStatusRow(DatasetKind.ADVISORY, today.minusDays(45), downloaded = true, today)
        assertEquals(DataStatus.GETTING_OLD, row.status)
        assertEquals(true, row.downloaded)
    }

    private fun link(daysOld: Long) = EntryLink("https://x.example/a", "x.example", today.minusDays(daysOld))

    @Test fun `entry links older than 120 days are counted as hidden one by one`() {
        val links = mapOf("AA" to link(0), "BB" to link(120), "CC" to link(121), "DD" to link(400))
        assertEquals(HiddenCount(2, 4), hiddenEntryLinks(links, today))
        assertEquals(HiddenCount(0, 0), hiddenEntryLinks(emptyMap(), today))
        assertNull(hiddenEntryLinks(null, today))
    }

    @Test fun `facts older than 18 months are counted per field and versioned ones take the file date`() {
        val old = today.minusMonths(19).toString()
        val fresh = today.minusMonths(2).toString()
        val facts = FactsData(
            generatedAt = "${today}T00:00:00Z", holidayYears = emptyList(),
            places = mapOf(
                "AA" to PlaceFacts(plugs = Fact(listOf("C"), old), currencies = Fact(listOf("EUR"), fresh), driving = Fact("right", "2026f")),
                "BB" to PlaceFacts(timezones = Fact(listOf("UTC"), old)),
            ),
        )
        assertEquals(HiddenCount(2, 4), hiddenFacts(facts, today))
        assertNull(hiddenFacts(null, today))
    }

    @Test fun `holidays count as hidden for every place when the file does not cover the current year`() {
        val h = Fact(FactHolidays("en", emptyMap()), today.minusMonths(1).toString())
        fun facts(years: List<Int>) = FactsData("${today}T00:00:00Z", years, mapOf("AA" to PlaceFacts(holidays = h), "BB" to PlaceFacts(holidays = h, plugs = Fact(listOf("C"), today.toString()))))
        assertEquals(HiddenCount(0, 3), hiddenFacts(facts(listOf(2026, 2027)), today))
        assertEquals(HiddenCount(2, 3), hiddenFacts(facts(listOf(2027)), today))
        assertEquals(HiddenCount(2, 3), hiddenFacts(facts(emptyList()), today))
    }

    @Test fun `visa passports are the own and second one then the default when none is chosen`() {
        assertEquals(listOf("DE", "FR"), visaPassportsInUse("DE", "FR", "US"))
        assertEquals(listOf("DE"), visaPassportsInUse("DE", "DE", "US"))
        assertEquals(listOf("DE"), visaPassportsInUse("DE", null, "US"))
        assertEquals(listOf("US"), visaPassportsInUse(null, null, "US"))
    }

    @Test fun `the visa row takes its origin from the passport that supplies the oldest date`() {
        val bundledOld = VisaCopy("2026-10-01", false)
        val downloadedNew = VisaCopy("2026-12-10", true)
        assertEquals(bundledOld, displayedVisaCopy(listOf(downloadedNew, bundledOld)))
        assertEquals(VisaCopy("2026-10-01", true), displayedVisaCopy(listOf(VisaCopy("2026-10-01", true), VisaCopy("2026-12-10", false))))
        assertEquals(VisaCopy("", false), displayedVisaCopy(listOf(downloadedNew, VisaCopy("garbled", true))))
        assertNull(displayedVisaCopy(emptyList()))
    }

    @Test fun `a count of hidden entries decides the status over the file date`() {
        val old = today.minusDays(300)
        assertEquals(DataStatus.SOME_HIDDEN, datasetStatusRow(DatasetKind.ENTRY, today, false, today, HiddenCount(3, 10)).status)
        assertEquals(DataStatus.CURRENT, datasetStatusRow(DatasetKind.ENTRY, old, false, today, HiddenCount(0, 10)).status)
        assertEquals(DataStatus.OUT_OF_DATE, datasetStatusRow(DatasetKind.ENTRY, old, false, today, null).status)
    }
}
