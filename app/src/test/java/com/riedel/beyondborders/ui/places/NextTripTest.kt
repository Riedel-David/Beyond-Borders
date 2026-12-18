package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.advisory.AdvisoryEntry
import com.riedel.beyondborders.data.info.ClimateEntry
import com.riedel.beyondborders.data.info.MonthFit
import com.riedel.beyondborders.data.visa.VisaCategory
import com.riedel.beyondborders.data.visa.VisaOrigin
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextTripTest {

    private fun req(code: String, cat: VisaCategory) =
        VisaRequirement(code, cat, null, VisaOrigin.DATASET, null, null, null, datasetSaid = null, officialUrl = null, officialFor = null)

    private fun cand(
        code: String,
        cat: VisaCategory = VisaCategory.VISA_FREE,
        stance: Int? = 0,
        fit: MonthFit? = MonthFit.COMFORTABLE,
    ) = NextTripCandidate(code, code, code.lowercase(), req(code, cat), stance, fit)

    private fun adv(stance: Int) = AdvisoryEntry(stance, "x", "2026-01-01", "https://travel.state.gov/x")


    @Test
    fun `a text-only entry claims no level so it never counts toward the worst stance`() {
        val textOnly = adv(0).copy(textOnly = true, text = listOf("A"))
        assertNull(worstAdvisoryStance(mapOf("DE" to textOnly)))
        assertEquals(2, worstAdvisoryStance(mapOf("DE" to textOnly, "UK" to adv(2))))
    }

    @Test
    fun `a stale feed counts as no data so a calm label never reads as Normal precautions`() {
        val calm = mapOf("US" to adv(0))
        val stale = nextTripStance(calm, VisaCategory.VISA_FREE, feedStale = true)
        assertNull(stale)
        val c = cand("OLD", stance = stale)
        // No data sits at the midpoint: below a fresh stance-0 place.
        assertTrue(rankNextTrip(listOf(c, cand("CALM", stance = 0))).first().candidate.code == "CALM")
        assertEquals(R.string.next_trip_adv_none, (nextTripReason(c, "May")[1] as UiText.Res).id)
        assertEquals(1, nextTripStance(mapOf("US" to adv(1)), VisaCategory.E_VISA, feedStale = false))
    }

    @Test
    fun `an old entry in a fresh feed still counts, because a stable warning keeps its page date`() {
        val longRunning = mapOf("US" to AdvisoryEntry(3, "x", "2025-01-01", "https://travel.state.gov/x"))
        assertEquals(3, nextTripStance(longRunning, VisaCategory.VISA_FREE, feedStale = false))
    }

    @Test
    fun `an own-passport place is not penalised by foreign advisories about it`() {
        val foreign = mapOf("US" to adv(3), "DE" to adv(2))
        assertNull(nextTripStance(foreign, VisaCategory.HOME, feedStale = false))
        assertEquals(3, nextTripStance(foreign, VisaCategory.VISA_FREE, feedStale = false))
    }

    @Test
    fun `a place best on all three counts scores the full 100`() {
        assertEquals(100, nextTripScore(cand("AA")))
    }

    @Test
    fun `an easier visa outranks a warmer month`() {
        val ranked = rankNextTrip(
            listOf(
                cand("EV", VisaCategory.E_VISA, 0, MonthFit.COMFORTABLE),
                cand("VF", VisaCategory.VISA_FREE, 0, MonthFit.POOR),
            ),
        )
        assertEquals(listOf("VF", "EV"), ranked.map { it.candidate.code })
    }

    @Test
    fun `a stronger advisory stance ranks a place lower`() {
        val ranked = rankNextTrip(listOf(cand("S3", stance = 3), cand("S1", stance = 1), cand("S0", stance = 0), cand("S2", stance = 2)))
        assertEquals(listOf("S0", "S1", "S2", "S3"), ranked.map { it.candidate.code })
    }

    @Test
    fun `no advisory data is neutral and ranks between normal precautions and a stance of two`() {
        // Neutral: worse than a stance-0 place, better than a stance-2 one, never treated as safe.
        val none = nextTripScore(cand("NA", stance = null))
        assertTrue(none < nextTripScore(cand("S0", stance = 0)))
        assertTrue(none > nextTripScore(cand("S2", stance = 2)))
    }

    @Test
    fun `unknown climate scores between a shoulder month and a comfortable one`() {
        val none = nextTripClimatePoints(null)
        assertTrue(none < nextTripClimatePoints(MonthFit.COMFORTABLE))
        assertTrue(none >= nextTripClimatePoints(MonthFit.SHOULDER))
        assertTrue(none > nextTripClimatePoints(MonthFit.POOR))
    }

    @Test
    fun `equal scores fall back to name then code so input order never matters`() {
        val a = cand("BB")
        val b = cand("AA")
        val c = NextTripCandidate("ZZ", "AA", "aa", req("ZZ", VisaCategory.VISA_FREE), 0, MonthFit.COMFORTABLE)
        val one = rankNextTrip(listOf(a, b, c)).map { it.candidate.code }
        val two = rankNextTrip(listOf(c, b, a)).map { it.candidate.code }
        assertEquals(listOf("AA", "ZZ", "BB"), one)
        assertEquals(one, two)
    }

    @Test
    fun `the worst stance of any source is the one that counts and no entries is null`() {
        assertEquals(2, worstAdvisoryStance(mapOf("US" to adv(0), "DE" to adv(2), "UK" to adv(1))))
        assertNull(worstAdvisoryStance(emptyMap()))
    }

    @Test
    fun `climate fit follows the chosen month and is unknown without numbers`() {
        // Comfortable (15-28 C, dry) only in June, July and August.
        val temps = List(12) { if (it in 5..7) 20.0 else 2.0 }
        val climate = ClimateEntry(temps, List(12) { 20 }, false)
        assertEquals(MonthFit.COMFORTABLE, climateFitFor(climate, 6))
        assertEquals(MonthFit.SHOULDER, climateFitFor(climate, 4))
        assertEquals(MonthFit.POOR, climateFitFor(climate, 0))
        assertNull(climateFitFor(null, 6))
    }

    @Test
    fun `the travel month steps forward from the current one and wraps past December`() {
        assertEquals(11, nextTripMonth(11, 0))
        assertEquals(0, nextTripMonth(11, 1))
        assertEquals(10, nextTripMonth(11, 11))
    }

    @Test
    fun `the reason names the visa answer and the advisory level and the month and says so when data is missing`() {
        val full = nextTripReason(cand("AA", stance = 0, fit = MonthFit.COMFORTABLE), "March")
        assertEquals(
            listOf(
                UiText.Res(VisaCategory.VISA_FREE.labelRes),
                UiText.Res(R.string.next_trip_adv_0),
                UiText.Res(R.string.next_trip_fit_comfortable, "March"),
            ),
            full,
        )
        val missing = nextTripReason(cand("BB", stance = null, fit = null), "March")
        assertEquals(UiText.Res(R.string.next_trip_adv_none), missing[1])
        assertEquals(UiText.Res(R.string.next_trip_fit_none), missing[2])
    }

    @Test
    fun `a place that needs a permit ranks below one that needs an e-visa even with the better climate`() {
        val ranked = rankNextTrip(
            listOf(cand("PR", VisaCategory.PERMIT_REQUIRED, 0, MonthFit.COMFORTABLE), cand("EV", VisaCategory.E_VISA, 0, MonthFit.POOR)),
        )
        assertEquals("EV", ranked.first().candidate.code)
    }
}
