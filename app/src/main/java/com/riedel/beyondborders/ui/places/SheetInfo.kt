package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.data.info.ClimateZone
import com.riedel.beyondborders.data.info.ZoneSet
import com.riedel.beyondborders.data.info.CountryInfoData
import com.riedel.beyondborders.data.info.EntryLink
import com.riedel.beyondborders.data.info.Fact
import com.riedel.beyondborders.data.info.Holiday
import com.riedel.beyondborders.data.info.VaccineAdvice
import com.riedel.beyondborders.data.info.vaccineAdviceFor
import com.riedel.beyondborders.data.visa.VisaCategory
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A fact whose as-of is older than this is hidden rather than softened: a wrong plug type is worse than none. */
internal const val FACT_MAX_AGE_MONTHS = 18L

internal data class WeatherInfo(
    val tempC: List<Double>,
    val precipMm: List<Int>,
    val regionVaries: Boolean,
    /** The country's climate zones when climate_regions.json has them; null means no picker. */
    val zones: ZoneSet? = null,
)

/** The numbers to draw: the country's own, or the chosen region's. The colour bands and ranges follow from these. */
internal fun weatherDataFor(base: WeatherInfo, region: ClimateZone?): WeatherInfo =
    if (region == null) base else base.copy(tempC = region.tempC, precipMm = region.precipMm)

/** [label] is "UTC+1" (or the zone id when the JVM does not know it); [andOthers] when the zones differ in offset. */
internal data class ZoneSummary(val label: String, val andOthers: Boolean)

internal data class BasicsInfo(
    val zone: ZoneSummary?,
    /** The place's tz ids as the file lists them; the sheet recomputes the offset and the local time from these as the clock moves. */
    val zoneIds: List<String> = emptyList(),
    /** The destination's driving side, or null when the row should not be shown (see [drivingRowFor]). */
    val drivesLeft: Boolean?,
) {
    val isEmpty get() = zone == null && drivesLeft == null
}

internal data class HolidayYear(val year: Int, val days: List<Holiday>)

internal data class HolidaysInfo(val langTag: String, val years: List<HolidayYear>)

/** Everything the sheet shows below the visa and advisory for one place; a null or empty member is an absent section. */
internal data class SheetInfo(
    val weather: WeatherInfo? = null,
    val plugs: List<String> = emptyList(),
    val currencies: List<String> = emptyList(),
    val basics: BasicsInfo? = null,
    val holidays: HolidaysInfo? = null,
    val plugHint: PlugHint? = null,
    val entry: EntryLink? = null,
    val vaccines: VaccineAdvice? = null,
    /** True when the file holds something for this place that the age rules dropped: see [hiddenForAge]. */
    val hiddenForAge: Boolean = false,
) {
    /** The sections this place has, in the order the sheet shows them. */
    fun sections(): List<SheetSectionId> = buildList {
        if (vaccines != null) add(SheetSectionId.VACCINES)
        if (weather != null) add(SheetSectionId.WEATHER)
        if (plugs.isNotEmpty()) add(SheetSectionId.PLUGS)
        if (currencies.isNotEmpty()) add(SheetSectionId.MONEY)
        if (basics != null) add(SheetSectionId.BASICS)
        if (holidays != null) add(SheetSectionId.HOLIDAYS)
    }

    val hasFacts get() = plugs.isNotEmpty() || currencies.isNotEmpty() || basics != null || holidays != null
}

/**
 * The day a fact was stamped. Date-stamped fields use their own; versioned ones ("49.0.0", "2026f",
 * "0.110") have no date of their own, so they take the day the file was built. An unreadable
 * stamp on both is not a reason to hide a field, so it counts as fresh.
 */
internal fun factIsFresh(asOf: String, generatedAt: String, today: LocalDate): Boolean {
    val day = runCatching { LocalDate.parse(asOf) }.getOrNull()
        ?: runCatching { LocalDate.parse(generatedAt.take(10)) }.getOrNull()
        ?: return true
    return !day.isBefore(today.minusMonths(FACT_MAX_AGE_MONTHS))
}

/**
 * Builds the sheet's data sections for [code]. The place is looked up by its own ISO code only,
 * so a territory shows what the files hold for it (inherited rows are marked in the file itself).
 * Climate never goes stale by age; facts older than [FACT_MAX_AGE_MONTHS] are dropped.
 */
internal fun sheetInfoFor(
    code: String,
    data: CountryInfoData?,
    today: LocalDate,
    now: Instant,
    homeCode: String? = null,
    visaCategory: VisaCategory? = null,
): SheetInfo = factsView(code, data, today, now, homeCode, ageFilter = true).copy(
    entry = entryLinkFor(code, data, visaCategory, today),
    vaccines = vaccineAdviceFor(code, data, today),
    hiddenForAge = hiddenForAge(code, data, visaCategory, today, now, homeCode),
)

/**
 * Whether the files hold vaccine advice, an entry link or a fact for [code] that the sheet leaves out
 * only because it is too old, so the sheet can say so. Facts (the place's own, the holiday year check,
 * and the passport country's plugs and driving side behind the plug hint and the driving row) are not
 * re-derived: the facts view is built twice, with the age rules on and off, and any difference is a
 * hidden item. Vaccines and entry links ask [vaccineAdviceFor] and [entryRowFor] directly. A place the
 * files simply do not cover, or a fact with nothing in it, is not hidden for age.
 */
internal fun hiddenForAge(
    code: String,
    data: CountryInfoData?,
    visaCategory: VisaCategory?,
    today: LocalDate,
    now: Instant,
    homeCode: String? = null,
): Boolean {
    data ?: return false
    val key = code.uppercase()
    val vaccines = data.vaccines?.let { key in it.places && vaccineAdviceFor(key, data, today) == null } == true
    val entry = (visaCategory == VisaCategory.E_VISA || visaCategory == VisaCategory.ETA) &&
        data.entry?.get(key)?.let { entryRowFor(visaCategory, it, today) == null } == true
    val facts = factsView(code, data, today, now, homeCode, ageFilter = true) != factsView(code, data, today, now, homeCode, ageFilter = false)
    return vaccines || entry || facts
}

/** The facts-driven parts of the sheet; [ageFilter] false keeps what the age rules would drop. */
private fun factsView(code: String, data: CountryInfoData?, today: LocalDate, now: Instant, homeCode: String?, ageFilter: Boolean): SheetInfo {
    fun fresh(asOf: String, generatedAt: String) = !ageFilter || factIsFresh(asOf, generatedAt, today)
    val base = factsInfoFor(code, data, today, now, ::fresh, ageFilter)
    val home = homeCode?.uppercase()?.takeIf { it != code.uppercase() }
    val homePlugs = home?.let { h -> data?.facts?.let { f -> f.places[h]?.plugs?.takeIf { fresh(it.asOf, f.generatedAt) }?.value } }
    val homeLeft = homeCode?.let { h -> data?.facts?.let { f -> f.places[h.uppercase()]?.driving?.takeIf { fresh(it.asOf, f.generatedAt) }?.value } }
        ?.let { it == "left" }
    val basics = base.basics?.let { it.copy(drivesLeft = drivingRowFor(it.drivesLeft, homeLeft)) }?.takeUnless { it.isEmpty }
    return base.copy(basics = basics, plugHint = plugHint(base.plugs, homePlugs))
}

private fun factsInfoFor(
    code: String,
    data: CountryInfoData?,
    today: LocalDate,
    now: Instant,
    isFresh: (String, String) -> Boolean,
    ageFilter: Boolean,
): SheetInfo {
    if (data == null) return SheetInfo()
    val key = code.uppercase()
    val climate = data.climate?.places?.get(key)?.let { WeatherInfo(it.tempC, it.precipMm, it.regionVaries, data.regions?.get(key)) }
    val facts = data.facts ?: return SheetInfo(weather = climate)
    val p = facts.places[key] ?: return SheetInfo(weather = climate)
    fun <T> Fact<T>?.fresh(): T? = this?.takeIf { isFresh(it.asOf, facts.generatedAt) }?.value

    val basics = BasicsInfo(
        zone = p.timezones.fresh()?.let { zoneSummary(it, now) },
        zoneIds = p.timezones.fresh().orEmpty(),
        drivesLeft = p.driving.fresh()?.let { it == "left" },
    ).takeUnless { it.isEmpty }

    // Unfiltered, the file's year list is taken to include this year, so only the holiday data itself decides.
    val fileYears = if (ageFilter) facts.holidayYears else facts.holidayYears + today.year
    return SheetInfo(
        weather = climate,
        plugs = p.plugs.fresh().orEmpty(),
        currencies = p.currencies.fresh().orEmpty(),
        basics = basics,
        holidays = p.holidays.fresh()?.let { holidaysInfo(it.lang, it.years, fileYears, today.year) },
    )
}

/**
 * The current and the next calendar year, as the facts file lists them. If the file does not
 * cover the current year at all the whole section is absent: a list that has aged past its range
 * must not be presented as this year's. A year that is already past is never shown.
 */
internal fun holidaysInfo(
    lang: String,
    years: Map<Int, List<Holiday>>,
    fileYears: List<Int>,
    thisYear: Int,
): HolidaysInfo? {
    if (thisYear !in fileYears) return null
    val shown = listOf(thisYear, thisYear + 1)
        .filter { it in fileYears }
        .mapNotNull { y -> years[y]?.takeIf { it.isNotEmpty() }?.let { HolidayYear(y, it) } }
    return shown.takeIf { it.isNotEmpty() }?.let { HolidaysInfo(lang, it) }
}

/** "UTC+1", "UTC+5:30", "UTC-3", "UTC" for an offset in seconds. */
internal fun formatUtcOffset(totalSeconds: Int): String {
    if (totalSeconds == 0) return "UTC"
    val abs = kotlin.math.abs(totalSeconds)
    val h = abs / 3600
    val m = abs % 3600 / 60
    return "UTC" + (if (totalSeconds < 0) "-" else "+") + h + if (m != 0) ":%02d".format(m) else ""
}

/**
 * One zone label from tz ids: the first zone's current UTC offset, flagged "and others" when some
 * zone of the place has a different offset (a country that spans several time zones). Zones that
 * share an offset, such as Berlin and Zurich, are one zone to a traveller. An id the JVM does not
 * know is shown as its own name rather than dropped.
 */
internal fun zoneSummary(ids: List<String>, now: Instant): ZoneSummary? {
    if (ids.isEmpty()) return null
    val offsets = ids.map { id -> runCatching { ZoneId.of(id).rules.getOffset(now).totalSeconds }.getOrNull() }
    val first = offsets.first()
    val label = if (first != null) formatUtcOffset(first) else ids.first()
    val others = offsets.indices.any { offsets[it] != first }
    return ZoneSummary(label, others)
}

/** "EUR" as "EUR · Euro" in [locale]; a code the JDK does not know stays bare. */
internal fun currencyLabels(codes: List<String>, locale: Locale): List<String> =
    codes.map { code ->
        val name = runCatching { java.util.Currency.getInstance(code).getDisplayName(locale) }.getOrNull()
        if (name.isNullOrBlank() || name == code) code else "$code \u00B7 $name"
    }

/**
 * The language of the stored holiday names, "German" for "de_DE", but only when it needs saying: the
 * sheet is read in English or in the user's own language without a note. The list falls back to the
 * holiday library's default language where English is unsupported, so a name can arrive in a tongue
 * the reader does not speak. Null for a blank or unparseable tag.
 */
internal fun holidayLanguageNote(tag: String, locale: Locale): String? {
    if (tag.isBlank()) return null
    val lang = Locale.forLanguageTag(tag.replace('_', '-'))
    if (lang.language.isBlank() || lang.language == "en" || lang.language == locale.language) return null
    return lang.getDisplayLanguage(locale).takeIf { it.isNotBlank() }
}

/** "3 Apr 2026" in the user's locale; a date that does not exist (a Feb 29 in a common year) is null and skipped. */
internal fun formatHoliday(h: Holiday, year: Int, locale: Locale): String? = runCatching {
    val md = MonthDay.parse("--" + h.monthDay)
    // atYear would quietly turn Feb 29 into Feb 28, a different day.
    require(md.isValidYear(year))
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(md.atYear(year))
}.getOrNull()

/**
 * Bar heights, 0..1, for a row of values. Rainfall starts at zero; temperature starts at the
 * lowest value when that is below zero, so a freezing month still has a bar to draw. Every bar
 * keeps a visible stub so a zero reads as a bar, not as a gap.
 */
internal fun barFractions(values: List<Double>, minStub: Float = 0.04f): List<Float> {
    if (values.isEmpty()) return emptyList()
    val lo = minOf(values.min(), 0.0)
    val hi = maxOf(values.max(), lo + 1.0)
    return values.map { (((it - lo) / (hi - lo)).toFloat()).coerceIn(minStub, 1f) }
}

/**
 * The visible text of the one footer for the whole expanded sheet, once each: the visa notice (which
 * carries its own "check official government sources"), the advisory's as-of, the climate credit.
 * Where there is no visa notice but something else wants the official-sources wording, it is added
 * on its own so the sentence still appears exactly once.
 */
internal fun sheetFooterLines(
    visaNotice: String?,
    advisoryAsOf: String?,
    climateCredit: String?,
    hasFacts: Boolean,
    checkOfficial: String,
    entryCredit: String? = null,
    vaccineCredit: String? = null,
    hiddenForAgeNote: String? = null,
): List<String> = buildList {
    visaNotice?.let(::add)
    advisoryAsOf?.let(::add)
    entryCredit?.let(::add)
    vaccineCredit?.let(::add)
    if (visaNotice == null && (advisoryAsOf != null || hasFacts)) add(checkOfficial)
    climateCredit?.let(::add)
    hiddenForAgeNote?.let(::add)
}

/**
 * Whether the driving-side row is shown, and what it says. Most countries drive on the right, so a
 * left-hand country is the surprise for a right-hand traveller and the other way round: the row
 * appears only when the destination's side differs from the passport country's. With no passport, or
 * no driving side on file for it, there is nothing to compare against, so the row is always shown.
 * Returns the destination's side (true = left) to show, or null for no row.
 */
internal fun drivingRowFor(destinationLeft: Boolean?, homeLeft: Boolean?): Boolean? {
    if (destinationLeft == null) return null
    return if (homeLeft == null || homeLeft != destinationLeft) destinationLeft else null
}

/**
 * The destination plug letters to flag with a "!": those no home plug fits (see [plugHint]). A place
 * that shares no letter with home flags every letter; no hint (no passport or no home data) flags nothing.
 */
internal fun flaggedPlugs(plugs: List<String>, hint: PlugHint?): Set<String> = when (hint) {
    is PlugHint.Fits -> plugs.filter { it !in hint.shared }.toSet()
    PlugHint.NeedsAdapter -> plugs.toSet()
    null -> emptySet()
}

/** The plug advice against the user's own passport country; only what the data can say. */
internal sealed interface PlugHint {
    /** At least one home plug fits; [shared] is the destination letters that do, in the destination's order. */
    data class Fits(val shared: List<String>) : PlugHint

    data object NeedsAdapter : PlugHint
}

/**
 * Which socket letters a plug letter physically fits, besides its own. The data names plug types
 * per country in one letter vocabulary, so the home letters are read as plugs and the destination
 * letters as sockets. Deliberately short: a pair is listed only when it is well established.
 *  - C (Europlug, 2.5 A, no earth) fits E, F, J, K, L and N sockets.
 *  - A fits B sockets (the B socket is an A socket with an earth hole).
 *  - E fits F sockets (the F socket earths through side clips, not a pin).
 * F does not fit E: the E socket's earth pin has no hole in an F plug.
 */
private val PLUG_FITS_SOCKETS: Map<String, Set<String>> = mapOf(
    "C" to setOf("E", "F", "J", "K", "L", "N"),
    "A" to setOf("B"),
    "E" to setOf("F"),
)

private fun plugFitsSocket(plug: String, socket: String) =
    plug == socket || PLUG_FITS_SOCKETS[plug]?.contains(socket) == true

/**
 * Conservative on purpose: a destination letter is fine when any home plug letter is the same or
 * is in [PLUG_FITS_SOCKETS]; anything else is "probably needs an adapter" rather than a verdict.
 * [PlugHint.Fits.shared] holds those destination letters, so [flaggedPlugs] agrees with the hint.
 * No home data (null or empty) is no hint.
 */
internal fun plugHint(destination: List<String>, home: List<String>?): PlugHint? {
    if (destination.isEmpty() || home.isNullOrEmpty()) return null
    val shared = destination.filter { socket -> home.any { plugFitsSocket(it, socket) } }.distinct()
    return if (shared.isEmpty()) PlugHint.NeedsAdapter else PlugHint.Fits(shared)
}

/** Longest a link may go unchecked before the sheet stops offering it. */
internal const val ENTRY_MAX_AGE_DAYS = 120L

/**
 * The entry link, only where the visa answer is an e-visa or an ETA, there is a link, and the
 * build saw it answer within [ENTRY_MAX_AGE_DAYS]. Everything else is no row.
 */
internal fun entryRowFor(category: VisaCategory?, link: EntryLink?, today: LocalDate): EntryLink? {
    if (link == null || (category != VisaCategory.E_VISA && category != VisaCategory.ETA)) return null
    return link.takeIf { !it.checkedAt.isBefore(today.minusDays(ENTRY_MAX_AGE_DAYS)) }
}

/**
 * The one rule both the country sheet and the Passport tab's expanded row use to decide whether the
 * visa block carries the entry link: [entryRowFor] applied to the place's own entry in [data].
 */
internal fun entryLinkFor(code: String, data: CountryInfoData?, category: VisaCategory?, today: LocalDate): EntryLink? =
    entryRowFor(category, data?.entry?.get(code.uppercase()), today)

internal data class UpcomingHoliday(val date: LocalDate, val name: String)

/**
 * The holidays from [today] through [today] plus [days] (both ends in), over every year the sheet
 * holds, so a list read on 28 December reaches into January. A day that does not exist in its year
 * (a Feb 29 in a common year) is skipped, never moved.
 */
internal fun upcomingHolidays(info: HolidaysInfo, today: LocalDate, days: Long = 7): List<UpcomingHoliday> {
    val end = today.plusDays(days)
    return info.years.flatMap { y ->
        y.days.mapNotNull { h ->
            val md = runCatching { MonthDay.parse("--" + h.monthDay) }.getOrNull() ?: return@mapNotNull null
            if (!md.isValidYear(y.year)) return@mapNotNull null
            val d = md.atYear(y.year)
            if (d.isBefore(today) || d.isAfter(end)) null else UpcomingHoliday(d, h.name)
        }
    }.sortedBy { it.date }
}

/** How many rows the expanded list shows: every year's holidays whose date exists in that year. */
internal fun holidayCountFor(info: HolidaysInfo): Int =
    info.years.sumOf { y -> y.days.count { runCatching { MonthDay.parse("--" + it.monthDay).isValidYear(y.year) }.getOrDefault(false) } }

/** Cold below 10 C, mild from 10 to 22 C inclusive, hot above 22 C. Fixed thresholds, so colours mean the same everywhere. */
internal enum class TempBand { COLD, MILD, HOT }

internal fun tempBand(celsiusTenths: Int): TempBand = when {
    celsiusTenths < 100 -> TempBand.COLD
    celsiusTenths <= 220 -> TempBand.MILD
    else -> TempBand.HOT
}

internal fun celsiusTenths(c: Double): Int = Math.round(c * 10).toInt()

/** The month (0..11) under a touch at [x] across a row [width] px wide; a touch past either end clamps to the first or last. */
internal fun monthIndexAt(x: Float, width: Int): Int {
    if (width <= 0) return 0
    return (x / width * 12f).toInt().coerceIn(0, 11)
}

/** "14:32" or "2:32 PM" for the wall clock in [zoneId] at [now]; null when the JVM does not know the zone. */
internal fun localTimeText(now: Instant, zoneId: String, locale: Locale, is24Hour: Boolean): String? = runCatching {
    val pattern = if (is24Hour) "HH:mm" else "h:mm a"
    DateTimeFormatter.ofPattern(pattern, locale).format(now.atZone(ZoneId.of(zoneId)))
}.getOrNull()

/** Milliseconds until the next whole minute, never 0, so a clock tick never spins. */
internal fun millisToNextMinute(now: Instant): Long = 60_000L - now.toEpochMilli().mod(60_000L)
