package com.riedel.beyondborders.ui

import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.ui.places.PartnerSources
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** How much a dataset's age should soften what the app says about it. Nothing is ever hidden. */
enum class Freshness { FRESH, OUTDATED, VERY_OUTDATED, UNKNOWN }

/**
 * Visa data is the dataset's own `asOf` day; advisories are the feed's `generatedAt` day, not the
 * install date. Advisories change within weeks, hence the shorter thresholds.
 */
internal const val VISA_SOFT_AFTER_DAYS = 120
internal const val VISA_STRONG_AFTER_DAYS = 365
internal const val ADVISORY_SOFT_AFTER_DAYS = 30
internal const val ADVISORY_STRONG_AFTER_DAYS = 90

/** A date in the future (clock skew, a publisher ahead in time zone) counts as fresh. */
internal fun dataFreshness(asOf: LocalDate, today: LocalDate, softAfterDays: Int, strongAfterDays: Int): Freshness {
    val age = ChronoUnit.DAYS.between(asOf, today)
    return when {
        age > strongAfterDays -> Freshness.VERY_OUTDATED
        age > softAfterDays -> Freshness.OUTDATED
        else -> Freshness.FRESH
    }
}

/** An empty or unreadable date means the age is unknown, which is said as such rather than guessed. */
internal fun visaFreshness(asOfIso: String, today: LocalDate): Freshness =
    runCatching { LocalDate.parse(asOfIso) }.getOrNull()
        ?.let { dataFreshness(it, today, VISA_SOFT_AFTER_DAYS, VISA_STRONG_AFTER_DAYS) }
        ?: Freshness.UNKNOWN

internal fun String.isDateLike(): Boolean = runCatching { LocalDate.parse(this) }.isSuccess

/**
 * The as-of the visa answer rests on: the oldest of the datasets involved (two passports, or
 * you, second and partner). One entry that is not a date makes the result unknown ("").
 */
internal fun oldestVisaAsOf(asOfs: List<String>): String =
    if (asOfs.isEmpty() || asOfs.any { !it.isDateLike() }) "" else asOfs.min()

/** The single date every visa surface shows for the current answer (card, dialog, rows, legend). */
internal fun visaAsOfOf(visa: VisaRegistry, second: VisaRegistry?, sources: PartnerSources?): String =
    oldestVisaAsOf((sources?.all ?: listOfNotNull(visa, second)).map { it.asOf })

internal fun advisoryFreshness(asOf: LocalDate, today: LocalDate): Freshness =
    dataFreshness(asOf, today, ADVISORY_SOFT_AFTER_DAYS, ADVISORY_STRONG_AFTER_DAYS)
