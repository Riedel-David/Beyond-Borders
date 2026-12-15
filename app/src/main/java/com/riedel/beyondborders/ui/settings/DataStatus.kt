package com.riedel.beyondborders.ui.settings

import com.riedel.beyondborders.data.info.EntryLink
import com.riedel.beyondborders.data.info.FactsData
import com.riedel.beyondborders.data.info.VACCINE_MAX_AGE_DAYS
import com.riedel.beyondborders.ui.ADVISORY_SOFT_AFTER_DAYS
import com.riedel.beyondborders.ui.ADVISORY_STRONG_AFTER_DAYS
import com.riedel.beyondborders.ui.Freshness
import com.riedel.beyondborders.ui.VISA_SOFT_AFTER_DAYS
import com.riedel.beyondborders.ui.VISA_STRONG_AFTER_DAYS
import com.riedel.beyondborders.ui.advisoryFreshness
import com.riedel.beyondborders.ui.oldestVisaAsOf
import com.riedel.beyondborders.ui.places.ENTRY_MAX_AGE_DAYS
import com.riedel.beyondborders.ui.places.FACT_MAX_AGE_MONTHS
import com.riedel.beyondborders.ui.places.factIsFresh
import com.riedel.beyondborders.ui.visaFreshness
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The datasets the Data status screen lists, in display order. */
internal enum class DatasetKind { VISA, ADVISORY, ENTRY, VACCINES, FACTS, CLIMATE }

/**
 * [NO_LIMIT] is climate only: 1991-2020 averages have no age at which they stop being right, and the sheet
 * applies no rule to them, so calling them "Current" would be a claim the code does not make.
 */
internal enum class DataStatus { CURRENT, GETTING_OLD, OUT_OF_DATE, UNKNOWN, NO_LIMIT, SOME_HIDDEN }

/**
 * How many of a file's individual entries the sheet drops by their own age: [hidden] of [total]. Entry links and
 * facts are judged one by one, so the file's date alone cannot say whether the sheet shows them.
 */
internal data class HiddenCount(val hidden: Int, val total: Int)

/** Everything the screen needs for one row, with no Android types so it can be tested on the host. */
internal data class DatasetStatusRow(
    val kind: DatasetKind,
    val asOf: LocalDate?,
    val status: DataStatus,
    val downloaded: Boolean,
    val hiddenCount: HiddenCount? = null,
)

/**
 * The status of [kind] by the rule the country sheet already applies to it, not a new one:
 * visa 120/365 days and advisories 30/90 days ([visaFreshness], [advisoryFreshness]); entry links
 * [ENTRY_MAX_AGE_DAYS]; vaccines [VACCINE_MAX_AGE_DAYS]; facts [FACT_MAX_AGE_MONTHS] ([factIsFresh]).
 * Datasets that have one limit only hide their content past it, so they have no "getting old".
 * A missing date is unknown, except for climate, which has no rule.
 */
internal fun dataStatusOf(kind: DatasetKind, asOf: LocalDate?, today: LocalDate): DataStatus {
    if (kind == DatasetKind.CLIMATE) return DataStatus.NO_LIMIT
    if (asOf == null) return DataStatus.UNKNOWN
    return when (kind) {
        DatasetKind.VISA -> visaFreshness(asOf.toString(), today).toStatus()
        DatasetKind.ADVISORY -> advisoryFreshness(asOf, today).toStatus()
        DatasetKind.ENTRY -> if (!asOf.isBefore(today.minusDays(ENTRY_MAX_AGE_DAYS))) DataStatus.CURRENT else DataStatus.OUT_OF_DATE
        DatasetKind.VACCINES -> if (!asOf.isBefore(today.minusDays(VACCINE_MAX_AGE_DAYS))) DataStatus.CURRENT else DataStatus.OUT_OF_DATE
        DatasetKind.FACTS -> if (factIsFresh(asOf.toString(), "", today)) DataStatus.CURRENT else DataStatus.OUT_OF_DATE
        DatasetKind.CLIMATE -> DataStatus.NO_LIMIT
    }
}

private fun Freshness.toStatus() = when (this) {
    Freshness.FRESH -> DataStatus.CURRENT
    Freshness.OUTDATED -> DataStatus.GETTING_OLD
    Freshness.VERY_OUTDATED -> DataStatus.OUT_OF_DATE
    Freshness.UNKNOWN -> DataStatus.UNKNOWN
}

/**
 * [hidden] is given for entry links and facts when their entries could be counted: some hidden is its own status, and
 * none hidden is current whatever the file's date. Without a count the file's date decides, as for the other datasets.
 */
internal fun datasetStatusRow(kind: DatasetKind, asOf: LocalDate?, downloaded: Boolean, today: LocalDate, hidden: HiddenCount? = null): DatasetStatusRow {
    val status = when {
        hidden == null -> dataStatusOf(kind, asOf, today)
        hidden.hidden > 0 -> DataStatus.SOME_HIDDEN
        else -> DataStatus.CURRENT
    }
    return DatasetStatusRow(kind, asOf, status, downloaded, hidden)
}

/** The entry links the sheet would drop for age, by the rule of [com.riedel.beyondborders.ui.places.entryRowFor]; null when the file is unreadable. */
internal fun hiddenEntryLinks(links: Map<String, EntryLink>?, today: LocalDate): HiddenCount? =
    links?.let { l -> HiddenCount(l.values.count { it.checkedAt.isBefore(today.minusDays(ENTRY_MAX_AGE_DAYS)) }, l.size) }

/**
 * The facts the sheet would drop for age, by [factIsFresh], counted per field; null when the file is unreadable.
 * Holidays are also dropped whole when the file's years do not include the current one (see
 * [com.riedel.beyondborders.ui.places.holidaysInfo]), whatever their own date says.
 */
internal fun hiddenFacts(facts: FactsData?, today: LocalDate): HiddenCount? {
    facts ?: return null
    var hidden = 0
    var total = 0
    fun count(asOf: String, alsoHidden: Boolean = false) {
        total++
        if (alsoHidden || !factIsFresh(asOf, facts.generatedAt, today)) hidden++
    }
    val yearCovered = today.year in facts.holidayYears
    facts.places.values.forEach { p ->
        listOfNotNull(p.plugs?.asOf, p.currencies?.asOf, p.timezones?.asOf, p.driving?.asOf).forEach { count(it) }
        p.holidays?.let { count(it.asOf, alsoHidden = !yearCovered) }
    }
    return HiddenCount(hidden, total)
}

/** One passport's visa dataset in use: its as-of date and whether it is a downloaded copy rather than the bundled one. */
internal data class VisaCopy(val asOf: String, val downloaded: Boolean)

/**
 * The passports whose visa data the visa surfaces show outside partner mode: the user's own and the second one
 * (partner mode is a toggle inside the Places tab that Settings cannot see). None chosen reads the default
 * passport, as before this screen existed.
 */
internal fun visaPassportsInUse(own: String?, second: String?, default: String): List<String> =
    listOfNotNull(own, second).distinct().ifEmpty { listOf(default) }

/**
 * The copy that supplies the date every visa surface shows, the oldest ([oldestVisaAsOf]'s rule, so one unreadable
 * date makes the whole answer undated). Its origin is the row's origin: a downloaded copy of another passport must
 * not make a bundled, older one read as downloaded.
 */
internal fun displayedVisaCopy(copies: List<VisaCopy>): VisaCopy? {
    val asOf = oldestVisaAsOf(copies.map { it.asOf })
    if (asOf.isEmpty()) return copies.takeIf { it.isNotEmpty() }?.let { VisaCopy("", false) }
    return copies.first { it.asOf == asOf }
}

/** An ISO day (or the first ten characters of a timestamp), null when it is not one. */
internal fun parseDataDay(text: String?): LocalDate? =
    text?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

internal enum class AgeUnit { TODAY, DAYS, WEEKS, MONTHS, YEARS }

internal data class DataAge(val unit: AgeUnit, val count: Int)

/**
 * The age in plain words: today, days up to two weeks, weeks up to two months, months up to two
 * years, then years. A date in the future (clock skew) counts as today, as it counts as fresh elsewhere.
 */
internal fun dataAge(asOf: LocalDate, today: LocalDate): DataAge {
    val days = ChronoUnit.DAYS.between(asOf, today)
    return when {
        days <= 0 -> DataAge(AgeUnit.TODAY, 0)
        days < 14 -> DataAge(AgeUnit.DAYS, days.toInt())
        days < 60 -> DataAge(AgeUnit.WEEKS, (days / 7).toInt())
        days < 730 -> DataAge(AgeUnit.MONTHS, (days / 30).toInt())
        else -> DataAge(AgeUnit.YEARS, (days / 365).toInt())
    }
}

/** The numbers each row's "when it is old" line quotes, taken from the rules themselves so they cannot drift. */
internal val VISA_LIMITS = VISA_SOFT_AFTER_DAYS to VISA_STRONG_AFTER_DAYS
internal val ADVISORY_LIMITS = ADVISORY_SOFT_AFTER_DAYS to ADVISORY_STRONG_AFTER_DAYS

internal const val ENTRY_LIMIT_DAYS = ENTRY_MAX_AGE_DAYS.toInt()
internal const val VACCINE_LIMIT_DAYS = VACCINE_MAX_AGE_DAYS.toInt()
internal const val FACT_LIMIT_MONTHS = FACT_MAX_AGE_MONTHS.toInt()
