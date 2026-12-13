package com.riedel.beyondborders.ui.settings

import com.riedel.beyondborders.data.info.PassportValidity
import com.riedel.beyondborders.data.info.ValidityFrom
import com.riedel.beyondborders.data.info.parseEntry
import com.riedel.beyondborders.data.info.parseEntryValidity
import com.riedel.beyondborders.data.info.readValidity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PassportValidityRuleTest {
    private val today = LocalDate.of(2026, 12, 13)
    private fun rule(n: Int, days: Boolean = false) = PassportValidity(n, days, ValidityFrom.ARRIVAL)

    private fun entry(extra: String) =
        """{"places":{"th":{"url":"https://e.example.gov/","checkedAt":"2026-12-01"$extra}}}"""

    @Test
    fun `a months rule counted from arrival is read`() {
        val v = parseEntryValidity(entry(""","validity":{"n":6,"u":"m","f":"a"}"""))!!["TH"]
        assertEquals(PassportValidity(6, false, ValidityFrom.ARRIVAL), v)
    }

    @Test
    fun `a days rule counted from departure is read`() {
        val v = parseEntryValidity(entry(""","validity":{"n":30,"u":"d","f":"l"}"""))!!["TH"]
        assertEquals(PassportValidity(30, true, ValidityFrom.DEPARTURE), v)
    }

    @Test
    fun `a place without the field has no rule and still parses`() {
        assertNull(parseEntryValidity(entry(""))!!["TH"])
        assertEquals("https://e.example.gov/", parseEntry(entry(""))!!["TH"]!!.url)
    }

    @Test
    fun `unknown keys beside the rule are ignored`() {
        val v = parseEntryValidity(entry(""","validity":{"n":3,"u":"m","f":"a","src":"x"},"future":1"""))!!["TH"]
        assertEquals(PassportValidity(3, false, ValidityFrom.ARRIVAL), v)
    }

    @Test
    fun `a malformed rule is dropped without losing the place`() {
        listOf(
            """{"n":0,"u":"m","f":"a"}""", """{"n":6,"u":"y","f":"a"}""", """{"n":6,"u":"m","f":"x"}""",
            """{"u":"m","f":"a"}""", """{"n":"6","u":"m","f":"a"}""", """{}""",
        ).forEach { assertNull(it, readValidity(JSONObject(it))) }
        assertNull(readValidity(null))
        assertEquals("https://e.example.gov/", parseEntry(entry(""","validity":{"n":6,"u":"q","f":"a"}"""))!!["TH"]!!.url)
    }

    @Test
    fun `a place with a rule but no portal url still gets its rule`() {
        val text = """{"places":{"xx":{"validity":{"n":6,"u":"m","f":"a"}}}}"""
        assertEquals(PassportValidity(6, false, ValidityFrom.ARRIVAL), parseEntryValidity(text)!!["XX"])
        assertNull(parseEntry(text)?.get("XX"))
    }

    @Test
    fun `the bundled entry file carries rules for places that have no portal link`() {
        val text = java.io.File("src/main/assets/entry.json").readText()
        val rules = parseEntryValidity(text)!!
        val links = parseEntry(text)!!
        assertEquals(PassportValidity(6, false, ValidityFrom.ARRIVAL), rules["TH"])
        assertTrue("rules without a portal link: ${rules.keys - links.keys}", (rules.keys - links.keys).size > 50)
    }

    @Test
    fun `an expiry exactly on the last required month is enough`() {
        assertTrue(expiryCoversRule(LocalDate.of(2027, 6, 13), rule(6), today))
        assertFalse(expiryCoversRule(LocalDate.of(2027, 6, 12), rule(6), today))
    }

    @Test
    fun `days are counted as days and months as calendar months`() {
        assertTrue(expiryCoversRule(LocalDate.of(2027, 1, 12), rule(30, days = true), today))
        assertFalse(expiryCoversRule(LocalDate.of(2027, 1, 11), rule(30, days = true), today))
        assertFalse(expiryCoversRule(LocalDate.of(2027, 1, 12), rule(1), LocalDate.of(2026, 12, 13).plusDays(1)))
        assertTrue(expiryCoversRule(LocalDate.of(2027, 1, 13), rule(1), today))
    }

    @Test
    fun `an already expired passport covers no rule`() {
        assertFalse(expiryCoversRule(today.minusDays(1), rule(1, days = true), today))
    }

    @Test
    fun `a stricter rule than the generic six months can fail where the generic status is fine`() {
        val expiry = LocalDate.of(2027, 9, 13)
        assertEquals(ExpiryStatus.GOOD, expiryStatus(expiry, today))
        assertFalse(expiryCoversRule(expiry, rule(12), today))
    }
}
