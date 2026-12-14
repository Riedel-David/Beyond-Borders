package com.riedel.beyondborders.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLanguageTest {

    @Test
    fun `the language picker maps application locale tags to options`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTags(""))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTags("en"))
        assertEquals(AppLanguage.GERMAN, AppLanguage.fromTags("de-DE"))
        assertEquals(AppLanguage.GERMAN, AppLanguage.fromTags("de,en"))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.fromTags("ru-RU"))
        assertEquals("de", AppLanguage.GERMAN.tag)
    }

    @Test
    fun `a language the picker does not offer reads as the system choice`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTags("ja"))
    }

    @Test
    fun `each removed language falls back to the system choice`() {
        for (tag in listOf("es", "es-MX", "fr", "fr-CA", "pt", "pt-BR", "pt-PT", "pt-PT,en", "uk", "uk-UA", "es,en")) {
            assertEquals(tag, AppLanguage.SYSTEM, AppLanguage.fromTags(tag))
            assertTrue(tag, AppLanguage.isStale(tag))
        }
    }

    @Test
    fun `the widget ignores tags it has no strings for and keeps the ones it has`() {
        assertEquals("", AppLanguage.supportedTags("es"))
        assertEquals("", AppLanguage.supportedTags("pt-PT,en"))
        assertEquals("", AppLanguage.supportedTags(""))
        assertEquals("de-DE", AppLanguage.supportedTags("de-DE"))
        assertEquals("ru", AppLanguage.supportedTags("ru"))
    }

    @Test
    fun `a stored locale is only stale when this build has no strings for it`() {
        assertFalse(AppLanguage.isStale(""))
        assertFalse(AppLanguage.isStale("en"))
        assertFalse(AppLanguage.isStale("de-DE"))
        assertFalse(AppLanguage.isStale("ru"))
    }
}
