package com.riedel.beyondborders.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaccinesCollapsedStoreTest {
    @Test
    fun `a fresh install has Vaccinations folded`() {
        assertTrue(storeOn().vaccinesCollapsed.value)
    }

    @Test
    fun `unfolding is written through and a new store on the same file reads it back`() {
        val prefs = FakePrefs()
        storeOn(prefs).setVaccinesCollapsed(false)
        assertEquals(false, prefs.map[SettingsStore.KEY_VACCINES_COLLAPSED])
        assertFalse(storeOn(prefs).vaccinesCollapsed.value)
    }

    @Test
    fun `folding again is remembered too`() {
        val prefs = FakePrefs()
        val s = storeOn(prefs)
        s.setVaccinesCollapsed(false)
        s.setVaccinesCollapsed(true)
        assertTrue(storeOn(prefs).vaccinesCollapsed.value)
    }

    @Test
    fun `resetAll folds it again and removes the key`() {
        val prefs = FakePrefs()
        val s = storeOn(prefs)
        s.setVaccinesCollapsed(false)
        s.resetAll()
        assertTrue(s.vaccinesCollapsed.value)
        assertFalse(prefs.map.containsKey(SettingsStore.KEY_VACCINES_COLLAPSED))
    }

    @Test
    fun `the fold key is not kept by resetAll`() {
        assertFalse(SettingsStore.KEY_VACCINES_COLLAPSED in SettingsStore.KEPT_KEYS)
    }
}
