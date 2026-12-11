package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.data.info.ClimateRegion
import com.riedel.beyondborders.data.info.CountryInfoData
import com.riedel.beyondborders.data.info.EmergencyRole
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

/** A fact whose as-of is older than this is hidden rather than softened: a wrong emergency number is worse than none. */
internal const val FACT_MAX_AGE_MONTHS = 18L

internal data class WeatherInfo(
    val tempC: List<Double>,
    val precipMm: List<Int>,
    val regionVaries: Boolean,
    /** The country's sub-national regions when climate_regions.json has them; empty means no picker. */
    val regions: List<ClimateRegion> = emptyList(),
)

/** The numbers to draw: the country's own, or the chosen region's. The colour bands and ranges follow from these. */
internal fun weatherDataFor(base: WeatherInfo, region: ClimateRegion?): WeatherInfo =
    if (region == null) base else base.copy(tempC = region.tempC, precipMm = region.precipMm)

/** [label] is "UTC+1" (or the zone id when the JVM does not know it); [andOthers] when the zones differ in offset. */
internal data class ZoneSummary(val label: String, val andOthers: Boolean)

internal data class BasicsInfo(
    val zone: ZoneSummary?,
    /** The place's tz ids as the file lists them; the sheet recomputes the offset and the local time from these as the clock moves. */
    val zoneIds: List<String> = emptyList(),
    val drivesLeft: Boolean?,
    val callingCodes: List<String>,
    val languageTags: List<String>,
) {
    val isEmpty get() = zone == null && drivesLeft == null && callingCodes.isEmpty() && languageTags.isEmpty()
}

internal data class HolidayYear(val year: Int, val days: List<Holiday>)

internal data class HolidaysInfo(val langTag: String, val years: List<HolidayYear>)

/** Everything the sheet shows below the visa and advisory for one place; a null or empty member is an absent section. */
internal data class SheetInfo(
    val weather: WeatherInfo? = null,
    val emergency: List<String> = emptyList(),
    val emergencyRoles: Map<String, List<EmergencyRole>> = emptyMap(),
    val plugs: List<String> = emptyList(),
    val currencies: List<String> = emptyList(),
    val basics: BasicsInfo? = null,
    val holidays: HolidaysInfo? = null,
    val plugHint: PlugHint? = null,
    val entry: EntryLink? = null,
    val vaccines: VaccineAdvice? = null,
) {
    /** The sections this place has, in the order the sheet shows them. */
    fun sections(): List<SheetSectionId> = buildList {
        if (vaccines != null) add(SheetSectionId.VACCINES)
        if (weather != null) add(SheetSectionId.WEATHER)
        if (emergency.isNotEmpty()) add(SheetSectionId.EMERGENCY)
        if (plugs.isNotEmpty()) add(SheetSectionId.PLUGS)
        if (currencies.isNotEmpty()) add(SheetSectionId.MONEY)
        if (basics != null) add(SheetSectionId.BASICS)
        if (holidays != null) add(SheetSectionId.HOLIDAYS)
    }

    val hasFacts get() = emergency.isNotEmpty() || plugs.isNotEmpty() || currencies.isNotEmpty() || basics != null || holidays != null
}

/** One line of the emergency list: a number and the roles the source gave that exact number, possibly none. */
internal data class EmergencyRow(val number: String, val roles: List<EmergencyRole>)

/**
 * The universal general numbers. Wikidata often gives one of them a single role (South Africa's 112 as
 * police, fire and ambulance, Saudi Arabia's 911 as ambulance only, Turkey's 112 as police), which reads
 * as "this is the police number" when it reaches whichever service the country routes it to. A fixed
 * rule rather than a per-country list, so nothing needs upkeep: these four never carry a role label.
 */
internal val GENERAL_EMERGENCY_NUMBERS = setOf("112", "911", "999", "000")

/** The rows in the file's order. A role is only ever attached to the number it was stated for, and never to a general number. */
internal fun emergencyRows(numbers: List<String>, roles: Map<String, List<EmergencyRole>>): List<EmergencyRow> =
    numbers.map {
        EmergencyRow(it, if (it in GENERAL_EMERGENCY_NUMBERS) emptyList() else roles[it].orEmpty().distinct().sorted())
    }

/** Roles are shown only when at least one number has one; otherwise the list stays the flat line it always was. */
internal fun showsEmergencyRoles(rows: List<EmergencyRow>): Boolean = rows.any { it.roles.isNotEmpty() }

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
): SheetInfo {
    val base = factsInfoFor(code, data, today, now)
    val home = homeCode?.uppercase()?.takeIf { it != code.uppercase() }
    val homePlugs = home?.let { h -> data?.facts?.let { f -> f.places[h]?.plugs?.takeIf { factIsFresh(it.asOf, f.generatedAt, today) }?.value } }
    return base.copy(
        plugHint = plugHint(base.plugs, homePlugs),
        entry = entryLinkFor(code, data, visaCategory, today),
        vaccines = vaccineAdviceFor(code, data, today),
    )
}

private fun factsInfoFor(code: String, data: CountryInfoData?, today: LocalDate, now: Instant): SheetInfo {
    if (data == null) return SheetInfo()
    val key = code.uppercase()
    val climate = data.climate?.places?.get(key)?.let { WeatherInfo(it.tempC, it.precipMm, it.regionVaries, data.regions?.get(key).orEmpty()) }
    val facts = data.facts ?: return SheetInfo(weather = climate)
    val p = facts.places[key] ?: return SheetInfo(weather = climate)
    fun <T> Fact<T>?.fresh(): T? = this?.takeIf { factIsFresh(it.asOf, facts.generatedAt, today) }?.value

    val basics = BasicsInfo(
        zone = p.timezones.fresh()?.let { zoneSummary(it, now) },
        zoneIds = p.timezones.fresh().orEmpty(),
        drivesLeft = p.driving.fresh()?.let { it == "left" },
        callingCodes = p.callingCodes.fresh().orEmpty(),
        languageTags = p.languages.fresh()?.official.orEmpty(),
    ).takeUnless { it.isEmpty }

    return SheetInfo(
        weather = climate,
        emergency = p.emergency.fresh().orEmpty(),
        // The roles belong to the emergency fact and go stale with it.
        emergencyRoles = if (p.emergency.fresh() != null) p.emergencyRoles else emptyMap(),
        plugs = p.plugs.fresh().orEmpty(),
        currencies = p.currencies.fresh().orEmpty(),
        basics = basics,
        holidays = p.holidays.fresh()?.let { holidaysInfo(it.lang, it.years, facts.holidayYears, today.year) },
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

/** Display names in [locale]; a tag the JDK cannot name comes back as the tag itself. */
internal fun languageNames(tags: List<String>, locale: Locale): List<String> =
    tags.map { tag ->
        val l = Locale.forLanguageTag(tag.replace('_', '-'))
        l.getDisplayName(locale).takeIf { it.isNotBlank() } ?: tag
    }

/** "EUR" as "EUR · Euro" in [locale]; a code the JDK does not know stays bare. */
internal fun currencyLabels(codes: List<String>, locale: Locale): List<String> =
    codes.map { code ->
        val name = runCatching { java.util.Currency.getInstance(code).getDisplayName(locale) }.getOrNull()
        if (name.isNullOrBlank() || name == code) code else "$code \u00B7 $name"
    }

/** The language of the stored holiday names, e.g. "en_US" as "English (United States)". */
internal fun holidayLanguageName(tag: String, locale: Locale): String? =
    languageNames(listOf(tag), locale).firstOrNull()?.takeIf { tag.isNotBlank() }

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
): List<String> = buildList {
    visaNotice?.let(::add)
    advisoryAsOf?.let(::add)
    entryCredit?.let(::add)
    vaccineCredit?.let(::add)
    if (visaNotice == null && (advisoryAsOf != null || hasFacts)) add(checkOfficial)
    climateCredit?.let(::add)
}

/** The plug advice against the user's own passport country; only what the data can say. */
internal sealed interface PlugHint {
    /** At least one plug type is shared; [shared] is those letters in the destination's order. */
    data class Fits(val shared: List<String>) : PlugHint

    data object NeedsAdapter : PlugHint
}

/**
 * Conservative on purpose: types are compared by letter only. A C plug works in many E and F
 * sockets, but that is not in the data, so a place sharing no letter with home is "probably needs
 * an adapter" rather than a verdict. No home data (null or empty) is no hint.
 */
internal fun plugHint(destination: List<String>, home: List<String>?): PlugHint? {
    if (destination.isEmpty() || home.isNullOrEmpty()) return null
    val shared = destination.filter { it in home }.distinct()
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

/** How many holidays the year really has in the list (those whose date exists). */
internal fun holidayCountFor(info: HolidaysInfo, year: Int): Int =
    info.years.firstOrNull { it.year == year }?.days?.count { runCatching { MonthDay.parse("--" + it.monthDay).isValidYear(year) }.getOrDefault(false) } ?: 0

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
