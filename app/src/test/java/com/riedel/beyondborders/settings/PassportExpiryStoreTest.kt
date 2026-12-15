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
internal class FakePrefs : SharedPreferences {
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

internal fun storeOn(prefs: FakePrefs = FakePrefs()): SettingsStore {
    val context = object : ContextWrapper(null) {
        private val device = FakePrefs()
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            if (name == SettingsStore.SETTINGS_FILE) prefs else device
    }
    return SettingsStore(context as Context)
}

class PassportExpiryStoreTest {

    @Test
    fun `removing the second passport drops its date so re-adding it starts empty`() {
        val store = storeOn()
        store.setNationality("DE")
        store.setSecondNationality("FR")
        store.setPassportExpiry(PassportSlot.SECOND, dateA)
        store.setSecondNationality(null)
        store.setSecondNationality("FR")
        assertNull(store.passportExpiry(PassportSlot.SECOND).value)
    }

    @Test
    fun `removing a second passport that is also the primary keeps the shared date`() {
        val store = storeOn()
        store.setNationality("FR")
        store.setSecondNationality("FR")
        store.setPassportExpiry(PassportSlot.PRIMARY, dateA)
        store.setSecondNationality(null)
        assertEquals(dateA, store.passportExpiry(PassportSlot.PRIMARY).value)
    }
    private val dateA = LocalDate.of(2030, 1, 2)
    private val dateB = LocalDate.of(2031, 3, 4)

    private fun twoPassports(prefs: FakePrefs = FakePrefs()): SettingsStore = storeOn(prefs).apply {
        setNationality("DE")
        setSecondNationality("FR")
        setPassportExpiry(PassportSlot.PRIMARY, dateA)
        setPassportExpiry(PassportSlot.SECOND, dateB)
    }

    private fun SettingsStore.primary() = passportExpiry(PassportSlot.PRIMARY).value
    private fun SettingsStore.second() = passportExpiry(PassportSlot.SECOND).value

    @Test
    fun `swapping the passports primary first keeps each date on its country`() {
        val s = twoPassports()
        s.setNationality("FR")
        s.setSecondNationality("DE")
        assertEquals(dateB, s.primary())
        assertEquals(dateA, s.second())
    }

    @Test
    fun `swapping the passports second first keeps each date on its country`() {
        val s = twoPassports()
        s.setSecondNationality("DE")
        s.setNationality("FR")
        assertEquals(dateB, s.primary())
        assertEquals(dateA, s.second())
    }

    @Test
    fun `an aborted swap and its undo leave both dates on their countries`() {
        val s = twoPassports()
        s.setNationality("FR")
        assertEquals(dateB, s.primary())
        s.setNationality("DE")
        assertEquals(dateA, s.primary())
        assertEquals(dateB, s.second())
    }

    @Test
    fun `an empty primary then the second's country moves nothing wrongly`() {
        val s = storeOn()
        s.setSecondNationality("FR")
        s.setPassportExpiry(PassportSlot.SECOND, dateB)
        s.setPassportExpiry(PassportSlot.PRIMARY, dateA)
        assertNull(s.primary())
        s.setNationality("FR")
        assertEquals(dateB, s.primary())
        assertEquals(dateB, s.second())
        s.setSecondNationality(null)
        assertEquals(dateB, s.primary())
    }

    @Test
    fun `changing a slot to another country keeps the old country's date`() {
        val s = twoPassports()
        s.setNationality("IT")
        assertNull(s.primary())
        s.setNationality("DE")
        assertEquals(dateA, s.primary())
    }

    @Test
    fun `a country held in neither slot is pruned when a new store is built`() {
        val prefs = FakePrefs()
        twoPassports(prefs).apply {
            setNationality("IT")
            setSecondNationality(null)
        }
        val fresh = storeOn(prefs)
        assertFalse(prefs.contains(SettingsStore.KEY_EXPIRY_PREFIX + "FR"))
        assertFalse(prefs.contains(SettingsStore.KEY_EXPIRY_PREFIX + "DE"))
        fresh.setNationality("DE")
        assertNull(fresh.primary())
    }

    @Test
    fun `held countries keep their dates across a new store`() {
        val prefs = FakePrefs()
        twoPassports(prefs)
        val fresh = storeOn(prefs)
        assertEquals(dateA, fresh.primary())
        assertEquals(dateB, fresh.second())
    }

    @Test
    fun `resetAll clears every date and its key`() {
        val prefs = FakePrefs()
        val s = twoPassports(prefs)
        s.resetAll()
        assertNull(s.primary())
        assertNull(s.second())
        assertFalse(prefs.map.keys.any { it.startsWith(SettingsStore.KEY_EXPIRY_PREFIX) })
        s.setNationality("DE")
        assertNull(s.primary())
    }

    @Test
    fun `setting a date on an empty slot does nothing`() {
        val s = storeOn()
        s.setPassportExpiry(PassportSlot.SECOND, dateA)
        assertNull(s.second())
    }

    @Test
    fun `an unparseable stored value reads as unset`() {
        val prefs = FakePrefs()
        prefs.map["nationality"] = "DE"
        prefs.map[SettingsStore.KEY_EXPIRY_PREFIX + "DE"] = "not-a-date"
        assertNull(storeOn(prefs).primary())
    }

    @Test
    fun `the expiry keys are not kept by resetAll`() {
        assertFalse(SettingsStore.KEPT_KEYS.any { it.startsWith(SettingsStore.KEY_EXPIRY_PREFIX) })
    }
}
