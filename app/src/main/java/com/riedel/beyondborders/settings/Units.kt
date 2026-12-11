package com.riedel.beyondborders.settings

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** What the display actually uses. */
enum class UnitSystem { METRIC, IMPERIAL }

/**
 * What the user picked in Settings. [AUTOMATIC] is stored as an absent key, so it keeps
 * following the phone's region if that changes later.
 */
enum class UnitPreference { AUTOMATIC, METRIC, IMPERIAL }

/** Countries whose everyday weather units are imperial: the United States, Liberia, Myanmar. */
private val IMPERIAL_COUNTRIES = setOf("US", "LR", "MM")

/** The system the phone's region implies; anything else, or no region at all, is metric. */
internal fun systemForLocale(locale: Locale): UnitSystem =
    if (locale.country.uppercase(Locale.ROOT) in IMPERIAL_COUNTRIES) UnitSystem.IMPERIAL else UnitSystem.METRIC

/** Stored name to preference; an absent or unknown value is [UnitPreference.AUTOMATIC]. */
internal fun parseUnitPreference(stored: String?): UnitPreference =
    UnitPreference.entries.firstOrNull { it.name == stored } ?: UnitPreference.AUTOMATIC

internal fun resolveUnitSystem(preference: UnitPreference, locale: Locale): UnitSystem = when (preference) {
    UnitPreference.AUTOMATIC -> systemForLocale(locale)
    UnitPreference.METRIC -> UnitSystem.METRIC
    UnitPreference.IMPERIAL -> UnitSystem.IMPERIAL
}

/** Rounds half away from zero, so -0.5 and 0.5 are as far from 0 as each other. */
private fun roundWhole(x: Double): Int = (if (x < 0) -floor(-x + 0.5) else floor(x + 0.5)).toInt()

/**
 * A temperature given in tenths of a degree Celsius, as "12°C" or "54°F": whole degrees,
 * a real minus sign, and never "-0" (-0.4 C reads "0°C").
 */
fun formatTemperature(celsiusTenths: Int, system: UnitSystem): String {
    val whole = when (system) {
        UnitSystem.METRIC -> roundWhole(celsiusTenths / 10.0)
        UnitSystem.IMPERIAL -> roundWhole(celsiusTenths / 10.0 * 9.0 / 5.0 + 32.0)
    }
    val unit = if (system == UnitSystem.METRIC) "°C" else "°F"
    return (if (whole < 0) "−${abs(whole)}" else "$whole") + unit
}

private const val MM_PER_INCH = 25.4

/** Precipitation as "45 mm" (whole millimetres) or "1.8 in" (one decimal). */
fun formatPrecipitation(millimetres: Double, system: UnitSystem, locale: Locale = Locale.getDefault()): String =
    when (system) {
        UnitSystem.METRIC -> "${roundWhole(millimetres)} mm"
        UnitSystem.IMPERIAL -> String.format(locale, "%.1f in", millimetres / MM_PER_INCH)
    }
