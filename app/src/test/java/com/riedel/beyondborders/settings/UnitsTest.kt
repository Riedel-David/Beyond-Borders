package com.riedel.beyondborders.settings

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UnitsTest {

    @Test
    fun `the United States, Liberia and Myanmar follow the phone to imperial`() {
        listOf("US", "LR", "MM").forEach {
            assertEquals(UnitSystem.IMPERIAL, systemForLocale(Locale("en", it)))
        }
    }

    @Test
    fun `every other region and a locale without one are metric`() {
        assertEquals(UnitSystem.METRIC, systemForLocale(Locale.GERMANY))
        assertEquals(UnitSystem.METRIC, systemForLocale(Locale.UK))
        assertEquals(UnitSystem.METRIC, systemForLocale(Locale.ENGLISH))
    }

    @Test
    fun `an absent or unknown stored value is automatic`() {
        assertEquals(UnitPreference.AUTOMATIC, parseUnitPreference(null))
        assertEquals(UnitPreference.AUTOMATIC, parseUnitPreference("FURLONGS"))
        assertEquals(UnitPreference.IMPERIAL, parseUnitPreference("IMPERIAL"))
    }

    @Test
    fun `an explicit choice beats the phone and automatic follows it`() {
        assertEquals(UnitSystem.METRIC, resolveUnitSystem(UnitPreference.METRIC, Locale.US))
        assertEquals(UnitSystem.IMPERIAL, resolveUnitSystem(UnitPreference.IMPERIAL, Locale.GERMANY))
        assertEquals(UnitSystem.IMPERIAL, resolveUnitSystem(UnitPreference.AUTOMATIC, Locale.US))
        assertEquals(UnitSystem.METRIC, resolveUnitSystem(UnitPreference.AUTOMATIC, Locale.GERMANY))
    }

    @Test
    fun `celsius rounds to whole degrees and half rounds away from zero`() {
        assertEquals("12°C", formatTemperature(124, UnitSystem.METRIC))
        assertEquals("13°C", formatTemperature(125, UnitSystem.METRIC))
        assertEquals("−2°C", formatTemperature(-15, UnitSystem.METRIC))
        assertEquals("−1°C", formatTemperature(-6, UnitSystem.METRIC))
    }

    @Test
    fun `a slightly negative temperature never reads minus zero`() {
        assertEquals("0°C", formatTemperature(-4, UnitSystem.METRIC))
        assertFalse(formatTemperature(-4, UnitSystem.IMPERIAL).contains("−0"))
    }

    @Test
    fun `fahrenheit converts then rounds`() {
        assertEquals("32°F", formatTemperature(0, UnitSystem.IMPERIAL))
        assertEquals("212°F", formatTemperature(1000, UnitSystem.IMPERIAL))
        assertEquals("54°F", formatTemperature(120, UnitSystem.IMPERIAL))
        assertEquals("−40°F", formatTemperature(-400, UnitSystem.IMPERIAL))
        assertEquals("31°F", formatTemperature(-4, UnitSystem.IMPERIAL))
        assertEquals("0°F", formatTemperature(-178, UnitSystem.IMPERIAL))
    }

    @Test
    fun `precipitation is whole millimetres or inches to one decimal`() {
        assertEquals("45 mm", formatPrecipitation(45.0, UnitSystem.METRIC, Locale.US))
        assertEquals("0 mm", formatPrecipitation(0.4, UnitSystem.METRIC, Locale.US))
        assertEquals("1.8 in", formatPrecipitation(45.0, UnitSystem.IMPERIAL, Locale.US))
        assertEquals("0.0 in", formatPrecipitation(0.0, UnitSystem.IMPERIAL, Locale.US))
        assertEquals("1,8 in", formatPrecipitation(45.0, UnitSystem.IMPERIAL, Locale.GERMANY))
    }

    @Test
    fun `Delete everything clears the unit preference`() {
        assertFalse(SettingsStore.KEY_UNIT_SYSTEM in SettingsStore.KEPT_KEYS)
    }
}
