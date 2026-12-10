package com.riedel.beyondborders.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** An in-memory SharedPreferences: there is no Robolectric here, so the store runs on a fake. */
private class FakePrefs : SharedPreferences {
    val map = mutableMapOf<String, Any?>()
    override fun getAll(): MutableMap<String, *> = map.toMutableMap()
    override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? {
        @Suppress("UNCHECKED_CAST")
        return map[key] as? MutableSet<String> ?: defValues
    }
    override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
    override fun contains(key: String) = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()
        private var clear = false
        private fun put(k: String, v: Any?) = apply { pending[k] = v; removed.remove(k) }
        override fun putString(k: String, v: String?) = put(k, v)
        override fun putStringSet(k: String, v: MutableSet<String>?) = put(k, v)
        override fun putInt(k: String, v: Int) = put(k, v)
        override fun putLong(k: String, v: Long) = put(k, v)
        override fun putFloat(k: String, v: Float) = put(k, v)
        override fun putBoolean(k: String, v: Boolean) = put(k, v)
        override fun remove(k: String) = apply { pending.remove(k); removed.add(k) }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean { apply(); return true }
        override fun apply() {
            if (clear) map.clear()
            removed.forEach { map.remove(it) }
            map.putAll(pending)
        }
    }
}

private fun storeOn(prefs: FakePrefs = FakePrefs()): SettingsStore {
    val context = object : ContextWrapper(null) {
        private val device = FakePrefs()
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            if (name == SettingsStore.SETTINGS_FILE) prefs else device
    }
    return SettingsStore(context as Context)
}

class PassportExpiryStoreTest {
    private val dateA = LocalDate.of(2030, 1, 2)
    private val dateB = LocalDate.of(2031, 3, 4)

    private fun twoPassports(): SettingsStore = storeOn().apply {
        setNationality("DE")
        setSecondNationality("FR")
        setPassportExpiry(PassportSlot.PRIMARY, dateA)
        setPassportExpiry(PassportSlot.SECOND, dateB)
    }

    @Test
    fun `swapping the passports primary first moves each date with its country`() {
        val s = twoPassports()
        s.setNationality("FR")
        s.setSecondNationality("DE")
        assertEquals(dateB, s.passportExpiry(PassportSlot.PRIMARY).value)
        assertEquals(dateA, s.passportExpiry(PassportSlot.SECOND).value)
    }

    @Test
    fun `swapping the passports second first moves each date with its country`() {
        val s = twoPassports()
        s.setSecondNationality("DE")
        s.setNationality("FR")
        assertEquals(dateB, s.passportExpiry(PassportSlot.PRIMARY).value)
        assertEquals(dateA, s.passportExpiry(PassportSlot.SECOND).value)
    }

    @Test
    fun `a different country still clears the date`() {
        val s = twoPassports()
        s.setNationality("IT")
        assertNull(s.passportExpiry(PassportSlot.PRIMARY).value)
        assertEquals(dateB, s.passportExpiry(PassportSlot.SECOND).value)
    }

    @Test
    fun `an unrelated change after the first swap step does not keep the parked date`() {
        val s = twoPassports()
        s.setNationality("FR")
        s.setSecondNationality("IT")
        assertNull(s.passportExpiry(PassportSlot.SECOND).value)
    }

    @Test
    fun `picking the same country again keeps the date`() {
        val s = twoPassports()
        s.setNationality("DE")
        assertEquals(dateA, s.passportExpiry(PassportSlot.PRIMARY).value)
    }

    @Test
    fun `resetAll clears both expiry dates and their stored keys`() {
        val prefs = FakePrefs()
        val s = storeOn(prefs).apply {
            setNationality("DE")
            setSecondNationality("FR")
            setPassportExpiry(PassportSlot.PRIMARY, dateA)
            setPassportExpiry(PassportSlot.SECOND, dateB)
        }
        s.resetAll()
        assertNull(s.passportExpiry(PassportSlot.PRIMARY).value)
        assertNull(s.passportExpiry(PassportSlot.SECOND).value)
        assertFalse(prefs.contains(SettingsStore.KEY_EXPIRY_PRIMARY))
        assertFalse(prefs.contains(SettingsStore.KEY_EXPIRY_SECOND))
    }

    // The backup export (data/backup) never touches the settings prefs at all, and Auto Backup
    // only keeps the device file, so there is no export function to assert on; what can be
    // pinned is that the expiry keys are not among those resetAll leaves behind.
    @Test
    fun `the expiry keys are not among the keys a reset keeps`() {
        assertFalse(SettingsStore.KEY_EXPIRY_PRIMARY in SettingsStore.KEPT_KEYS)
        assertFalse(SettingsStore.KEY_EXPIRY_SECOND in SettingsStore.KEPT_KEYS)
    }
}
