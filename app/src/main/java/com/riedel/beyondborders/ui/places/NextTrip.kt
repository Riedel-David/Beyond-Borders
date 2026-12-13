package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.advisory.AdvisoryEntry
import com.riedel.beyondborders.data.info.BestMonths
import com.riedel.beyondborders.data.info.ClimateEntry
import com.riedel.beyondborders.data.info.MonthFit
import com.riedel.beyondborders.data.info.bestMonths
import com.riedel.beyondborders.data.info.monthFit
import com.riedel.beyondborders.data.visa.VisaCategory
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.ui.Freshness
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.advisoryFreshness
import java.time.LocalDate

/*
 * "Next trip": the wishlist put in an order, from three shipped datasets and nothing else.
 * The order is a convenience, not advice, and no number is ever shown: the user sees the
 * reasons (visa answer, advisory stance, climate in the chosen month), never a score.
 *
 * Weights, in points, sum to 100 for a place that is best on all three counts:
 *   visa      0..50  how little stands between the user and the border (see [nextTripVisaPoints])
 *   advisory  0..30  the most cautious of the three governments' stances; no data is the
 *                    midpoint, deliberately neither a reward nor a penalty
 *   climate   0..20  [monthFit] of the whole-country climate for the chosen month; no
 *                    climate data is the midpoint
 * Visa is the heaviest because it is the one that can stop the trip outright.
 */
internal const val NEXT_TRIP_ADVISORY_UNKNOWN = 15
internal const val NEXT_TRIP_CLIMATE_UNKNOWN = 10

internal fun nextTripVisaPoints(category: VisaCategory): Int = when (category) {
    VisaCategory.HOME, VisaCategory.VISA_FREE -> 50
    VisaCategory.ETA, VisaCategory.VISA_ON_ARRIVAL -> 40
    VisaCategory.E_VISA -> 25
    VisaCategory.VISA_REQUIRED -> 10
    VisaCategory.CHECK -> 5
    VisaCategory.PERMIT_REQUIRED, VisaCategory.NO_ADMISSION -> 0
}

/** [stance] 0..3 is the worst stance any source gives; null means no source has data for the place. */
internal fun nextTripAdvisoryPoints(stance: Int?): Int = when (stance) {
    null -> NEXT_TRIP_ADVISORY_UNKNOWN
    0 -> 30
    1 -> 20
    2 -> 8
    else -> 0
}

/** [fit] null means no usable climate data. */
internal fun nextTripClimatePoints(fit: MonthFit?): Int = when (fit) {
    null -> NEXT_TRIP_CLIMATE_UNKNOWN
    MonthFit.COMFORTABLE -> 20
    MonthFit.SHOULDER -> 10
    MonthFit.POOR -> 0
}

/**
 * The most cautious stance across the sources that have a usable entry; null when none does
 * ("no data", never "safe"). An entry older than the advisory sheet's own strong-outdated limit
 * counts as no data, so a year-old calm label never reads as "Normal precautions". An unreadable
 * date is kept: the parser already rejects those, so this is only a guard against a surprise.
 */
internal fun worstAdvisoryStance(entries: Map<String, AdvisoryEntry>, today: LocalDate): Int? =
    entries.values
        .filter { e ->
            val day = runCatching { LocalDate.parse(e.updated) }.getOrNull()
            day == null || advisoryFreshness(day, today) != Freshness.VERY_OUTDATED
        }
        .maxOfOrNull { it.stance }

/**
 * The stance that feeds the score and the reason line for one wishlist place. The Passport row
 * hides the advisory for the user's own passport country (a rating of home is not travel advice),
 * and the visa answer for it is [VisaCategory.HOME], so such a place contributes no advisory
 * data at all.
 */
internal fun nextTripStance(entries: Map<String, AdvisoryEntry>, category: VisaCategory, today: LocalDate): Int? =
    if (category == VisaCategory.HOME) null else worstAdvisoryStance(entries, today)

/** Fit of [month] (0..11) from the whole-country climate; null for no row or numbers [bestMonths] rejects. */
internal fun climateFitFor(climate: ClimateEntry?, month: Int): MonthFit? {
    if (climate == null) return null
    val best = bestMonths(climate.tempC, climate.precipMm)
    return if (best == BestMonths.Unknown) null else monthFit(best, month)
}

internal data class NextTripCandidate(
    val code: String,
    val name: String,
    val sortKey: String,
    val requirement: VisaRequirement,
    val stance: Int?,
    val fit: MonthFit?,
)

internal data class NextTripRanked(val candidate: NextTripCandidate, val score: Int)

internal fun nextTripScore(c: NextTripCandidate): Int =
    nextTripVisaPoints(c.requirement.category) + nextTripAdvisoryPoints(c.stance) + nextTripClimatePoints(c.fit)

/** Highest score first; ties by name (folded for sorting) and then code, so the order never depends on input order. */
internal fun rankNextTrip(candidates: List<NextTripCandidate>): List<NextTripRanked> =
    candidates.map { NextTripRanked(it, nextTripScore(it)) }
        .sortedWith(compareByDescending<NextTripRanked> { it.score }.thenBy { it.candidate.sortKey }.thenBy { it.candidate.code })

/**
 * The line under a row: the three facts that produced its place, in the order of their weight.
 * Each part states a fact about the data ("Normal precautions"), none says "safe", and a
 * missing dataset says it is missing rather than dropping out. [monthName] is the localised
 * full month name.
 */
internal fun nextTripReason(c: NextTripCandidate, monthName: String): List<UiText> = listOf(
    UiText.Res(c.requirement.category.labelRes),
    UiText.Res(
        when (c.stance) {
            null -> R.string.next_trip_adv_none
            0 -> R.string.next_trip_adv_0
            1 -> R.string.next_trip_adv_1
            2 -> R.string.next_trip_adv_2
            else -> R.string.next_trip_adv_3
        },
    ),
    when (c.fit) {
        null -> UiText.Res(R.string.next_trip_fit_none)
        MonthFit.COMFORTABLE -> UiText.Res(R.string.next_trip_fit_comfortable, monthName)
        MonthFit.SHOULDER -> UiText.Res(R.string.next_trip_fit_shoulder, monthName)
        MonthFit.POOR -> UiText.Res(R.string.next_trip_fit_poor, monthName)
    },
)

/** The travel month (0..11) [offset] months after [currentMonth]; the dialog steps 0..11 forward and never persists it. */
internal fun nextTripMonth(currentMonth: Int, offset: Int): Int = Math.floorMod(currentMonth + offset, 12)
