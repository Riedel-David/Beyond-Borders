package com.riedel.beyondborders.ui

import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DataFreshnessTest {
    private val today = LocalDate.of(2026, 12, 9)

    private fun visa(daysOld: Long) = dataFreshness(today.minusDays(daysOld), today, VISA_SOFT_AFTER_DAYS, VISA_STRONG_AFTER_DAYS)
    private fun advisory(daysOld: Long) = advisoryFreshness(today.minusDays(daysOld), today)

    @Test fun `visa data is fresh up to 120 days and outdated from day 121`() {
        assertEquals(Freshness.FRESH, visa(120))
        assertEquals(Freshness.OUTDATED, visa(121))
    }

    @Test fun `visa data is very outdated only after a year`() {
        assertEquals(Freshness.OUTDATED, visa(365))
        assertEquals(Freshness.VERY_OUTDATED, visa(366))
    }

    @Test fun `advisory data is fresh up to 30 days and outdated from day 31`() {
        assertEquals(Freshness.FRESH, advisory(30))
        assertEquals(Freshness.OUTDATED, advisory(31))
    }

    @Test fun `advisory data is very outdated after 90 days`() {
        assertEquals(Freshness.OUTDATED, advisory(90))
        assertEquals(Freshness.VERY_OUTDATED, advisory(91))
    }

    @Test fun `data from today is fresh`() {
        assertEquals(Freshness.FRESH, visa(0))
        assertEquals(Freshness.FRESH, advisory(0))
    }

    @Test fun `a future as-of date from clock skew counts as fresh`() {
        assertEquals(Freshness.FRESH, visa(-400))
        assertEquals(Freshness.FRESH, advisory(-1))
    }

    @Test fun `an unreadable or empty visa as-of date has unknown age`() {
        assertEquals(Freshness.UNKNOWN, visaFreshness("not a date", today))
        assertEquals(Freshness.UNKNOWN, visaFreshness("", today))
        assertEquals(Freshness.FRESH, visaFreshness("2026-12-01", today))
        assertEquals(Freshness.OUTDATED, visaFreshness("2026-06-01", today))
    }

    @Test fun `the oldest visa as-of wins across two passports or a partner pair`() {
        assertEquals("2026-01-05", oldestVisaAsOf(listOf("2026-06-01", "2026-01-05")))
        assertEquals("2025-12-31", oldestVisaAsOf(listOf("2026-06-01", "2026-03-01", "2025-12-31")))
        assertEquals("2026-06-01", oldestVisaAsOf(listOf("2026-06-01")))
    }

    @Test fun `any non-date visa as-of makes the oldest unknown`() {
        assertEquals("", oldestVisaAsOf(listOf("2026-06-01", "N/A")))
        assertEquals("", oldestVisaAsOf(listOf("", "2026-06-01")))
        assertEquals("", oldestVisaAsOf(listOf("", " ")))
        assertEquals("", oldestVisaAsOf(emptyList()))
    }

    private fun registry(passport: String, asOf: String = "2026-01-01") = com.riedel.beyondborders.data.visa.VisaRegistry.parse(
        """{"passport":"$passport","asOf":"$asOf",
        "dataset":{"name":"n","url":"https://e.org","licence":"L"},"iataUrl":"https://e.org",
        "requirements":[{"code":"FR","category":"VISA_FREE","source":"dataset"}]}"""
    )

    @Test fun `a blank as-of gives the undated notice and a real one the dated notice`() {
        val partner = com.riedel.beyondborders.ui.visa.partnerAsOfNoticeText(registry("DE"), "") as UiText.Res
        assertEquals(com.riedel.beyondborders.R.string.visa_as_of_notice_partner_undated, partner.id)
        val dated = com.riedel.beyondborders.ui.visa.partnerAsOfNoticeText(registry("DE"), "2026-06-01") as UiText.Res
        assertEquals(com.riedel.beyondborders.R.string.visa_as_of_notice_partner, dated.id)
        val single = com.riedel.beyondborders.ui.visa.asOfNoticeText(registry("DE"), "") as UiText.Res
        assertEquals(com.riedel.beyondborders.R.string.visa_as_of_notice_undated, single.id)
        val two = com.riedel.beyondborders.ui.visa.asOfNoticeText(registry("DE"), registry("FR", "N/A")) as UiText.Res
        assertEquals(com.riedel.beyondborders.R.string.visa_as_of_notice_two_undated, two.id)
        val card = com.riedel.beyondborders.ui.visa.summaryDisclaimerText("") as UiText.Res
        assertEquals(com.riedel.beyondborders.R.string.visa_summary_disclaimer_short_undated, card.id)
    }

    @Test fun `the staleness strings exist in every locale`() {
        val locale = Regex("values(-[a-z]{2,3}(-r[A-Z]{2})?)?")
        val dirs = File("src/main/res").listFiles { f -> f.isDirectory && locale.matches(f.name) }!!
        assertTrue(dirs.size > 1)
        val names = listOf("visa_outdated_soft", "visa_outdated_strong", "advisory_outdated_soft", "advisory_outdated_strong", "visa_outdated_short", "visa_outdated_unknown", "visa_as_of_notice_undated", "visa_as_of_notice_two_undated", "visa_as_of_notice_partner_undated", "visa_summary_disclaimer_short_undated", "visa_outdated_short_strong", "visa_outdated_short_unknown")
        for (d in dirs) {
            val text = d.listFiles { f -> f.name.startsWith("strings") && f.extension == "xml" }!!
                .joinToString("\n") { it.readText() }
                .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
            for (n in names) assertTrue("${d.name} lacks $n", "<string name=\"$n\"" in text)
        }
    }
}
