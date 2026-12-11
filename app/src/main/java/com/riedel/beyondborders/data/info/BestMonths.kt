package com.riedel.beyondborders.data.info

/**
 * "Best months to go", derived from a place's bundled monthly climate normals. It is a climate
 * average, never a forecast, and crude on purpose: it knows nothing about crowds, prices or seasons
 * of events. Months are indices 0..11 straight from the data (January first); nothing is flipped
 * for the hemisphere, because the data is already the place's own calendar.
 *
 * A month is *comfortable* when both hold:
 *  - mean temperature within [COMFORT_MIN_C], [COMFORT_MAX_C] (15-28 C: the band in which people
 *    walk around a city or a coast without heat or cold being the main experience), and
 *  - precipitation at most [wetLimitMm] for the place: 0.75 x its own yearly mean, kept between
 *    [WET_FLOOR_MM] (60 mm, a month with no real rain problem anywhere) and [WET_CEIL_MM]
 *    (150 mm, beyond which no month is "dry" even in a monsoon climate). The relative part makes a
 *    tropical wet/dry place pick its drier season; the floor and ceiling stop a desert or a
 *    rainforest from being judged by its own extremes.
 */
internal const val COMFORT_MIN_C = 15.0
internal const val COMFORT_MAX_C = 28.0
internal const val WET_FLOOR_MM = 60.0
internal const val WET_CEIL_MM = 150.0

/** Why no month qualifies; [MIXED] when no single cause dominates. Lets the UI say it honestly. */
internal enum class NoComfortReason { TOO_HOT, TOO_COLD, TOO_WET, MIXED }

internal sealed interface BestMonths {
    /** Some but not all months: [months] is a sorted set of indices 0..11. */
    data class Some(val months: Set<Int>) : BestMonths

    /** All twelve months comfortable. */
    data object AllYear : BestMonths

    data class None(val reason: NoComfortReason) : BestMonths

    /** Data missing or malformed (not 12 values): show nothing rather than guess. */
    data object Unknown : BestMonths
}

/** How well a month suits a trip: [SHOULDER] is a non-comfortable month next to a comfortable one. */
internal enum class MonthFit { COMFORTABLE, SHOULDER, POOR }

internal fun wetLimitMm(precipMm: List<Int>): Double =
    (precipMm.average() * 0.75).coerceIn(WET_FLOOR_MM, WET_CEIL_MM)

/** The comfortable month indices, or empty when the data is not 12 + 12 values. */
internal fun comfortableMonths(tempC: List<Double>, precipMm: List<Int>): Set<Int> {
    if (tempC.size != 12 || precipMm.size != 12) return emptySet()
    val limit = wetLimitMm(precipMm)
    return (0 until 12).filter { tempC[it] in COMFORT_MIN_C..COMFORT_MAX_C && precipMm[it] <= limit }.toSet()
}

internal fun bestMonths(tempC: List<Double>, precipMm: List<Int>): BestMonths {
    if (tempC.size != 12 || precipMm.size != 12) return BestMonths.Unknown
    val good = comfortableMonths(tempC, precipMm)
    if (good.size == 12) return BestMonths.AllYear
    if (good.isNotEmpty()) return BestMonths.Some(good)
    // No month is comfortable, so every month with a fine temperature is a wet one. A reason is
    // named only when it blocks at least three quarters of the year; otherwise the honest answer is mixed.
    val hot = tempC.count { it > COMFORT_MAX_C }
    val cold = tempC.count { it < COMFORT_MIN_C }
    val wet = 12 - hot - cold
    return BestMonths.None(
        when {
            hot >= DOMINANT_MONTHS -> NoComfortReason.TOO_HOT
            cold >= DOMINANT_MONTHS -> NoComfortReason.TOO_COLD
            wet >= DOMINANT_MONTHS -> NoComfortReason.TOO_WET
            else -> NoComfortReason.MIXED
        },
    )
}

private const val DOMINANT_MONTHS = 9

/** Fit of one month (0..11): for a chosen travel month, or for the current one. */
internal fun monthFit(result: BestMonths, month: Int): MonthFit = when (result) {
    BestMonths.AllYear -> MonthFit.COMFORTABLE
    is BestMonths.Some -> when {
        month in result.months -> MonthFit.COMFORTABLE
        (month + 1) % 12 in result.months || (month + 11) % 12 in result.months -> MonthFit.SHOULDER
        else -> MonthFit.POOR
    }
    else -> MonthFit.POOR
}

/**
 * Consecutive runs as (first, last) month indices, with December-to-January joined into one run:
 * {10, 11, 0, 1} is [(10, 1)], not two runs. A full year is one run (0, 11).
 */
internal fun monthRuns(months: Set<Int>): List<Pair<Int, Int>> {
    if (months.isEmpty()) return emptyList()
    if (months.size == 12) return listOf(0 to 11)
    // Start each run at a month whose predecessor is absent; this finds the wrap-around start naturally.
    return months.sorted().filter { (it + 11) % 12 !in months }.map { start ->
        var end = start
        while ((end + 1) % 12 in months) end = (end + 1) % 12
        start to end
    }
}

/** "Nov-Feb", "Mar, Jun-Aug"; [names] are the 12 localized short names, [dash] the range separator. */
internal fun formatMonthRuns(runs: List<Pair<Int, Int>>, names: List<String>, dash: String = "–"): String =
    runs.joinToString(", ") { (a, b) -> if (a == b) names[a] else names[a] + dash + names[b] }
