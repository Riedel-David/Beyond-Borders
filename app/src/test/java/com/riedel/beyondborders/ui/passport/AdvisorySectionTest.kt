package com.riedel.beyondborders.ui.passport

import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.advisory.AdvisoryEntry
import com.riedel.beyondborders.data.advisory.agreementOf
import com.riedel.beyondborders.data.advisory.Agreement
import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AdvisorySectionTest {
    @Test
    fun `each stance maps to its own tone and stance 0 is neutral`() {
        assertEquals(AdvisoryTone.NEUTRAL, advisoryTone(0))
        assertEquals(AdvisoryTone.CAUTION, advisoryTone(1))
        assertEquals(AdvisoryTone.WARNING, advisoryTone(2))
        assertEquals(AdvisoryTone.DANGER, advisoryTone(3))
    }

    @Test
    fun `a stance outside the range is neutral rather than alarming`() {
        assertEquals(AdvisoryTone.NEUTRAL, advisoryTone(-1))
        assertEquals(AdvisoryTone.NEUTRAL, advisoryTone(9))
    }

    @Test
    fun `the updated date follows the locale and an unreadable one is shown as given`() {
        // The exact German pattern varies with the JDK's locale data; that it differs from US is the claim.
        assertNotEquals(formatAdvisoryDate("2026-10-02", Locale.US), formatAdvisoryDate("2026-10-02", Locale.GERMANY))
        assertEquals("Oct 2, 2026", formatAdvisoryDate("2026-10-02", Locale.US))
        assertEquals("yesterday", formatAdvisoryDate("yesterday", Locale.US))
    }

    // --- headline ----------------------------------------------------------------

    @Test
    fun `the agreement line is hidden when no source advises against travel`() {
        // Bahrain: nothing at stance 3, yet the German note advises against travel; "0 of 3" would contradict it.
        assertNull(advisoryHeadline(Agreement(0, 3)))
        assertNull(advisoryHeadline(Agreement(0, 1)))
    }

    @Test
    fun `the agreement line shows its count from one source up`() {
        val (res, args) = advisoryHeadline(Agreement(1, 3))!!
        assertEquals(R.string.advisory_agreement, res)
        assertEquals(listOf<Any>(1, 3), args.toList())
        assertEquals(listOf<Any>(2, 2), advisoryHeadline(Agreement(2, 2))!!.second.toList())
    }

    @Test
    fun `a place with no data from any source still says so`() {
        assertEquals(R.string.advisory_none, advisoryHeadline(Agreement(0, 0))!!.first)
    }

    // --- notes -------------------------------------------------------------------

    @Test
    fun `German notes are quoted with German marks and English notes with English ones`() {
        assertEquals("„Von Reisen wird abgeraten.“", quoteAdvisoryNote("DE", "Von Reisen wird abgeraten."))
        assertEquals("“Avoid the border area.”", quoteAdvisoryNote("UK", "Avoid the border area."))
        assertEquals("“Do not travel to X.”", quoteAdvisoryNote("US", "Do not travel to X."))
    }

    // --- colours -----------------------------------------------------------------

    private fun luminance(argb: Int): Double {
        fun lin(c: Int): Double { val v = c / 255.0; return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
        return 0.2126 * lin(argb shr 16 and 255) + 0.7152 * lin(argb shr 8 and 255) + 0.0722 * lin(argb and 255)
    }

    private fun contrast(a: Int, b: Int): Double {
        val (hi, lo) = luminance(a).let { x -> luminance(b).let { y -> maxOf(x, y) to minOf(x, y) } }
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun `badge text has at least 4_5 to 1 contrast on its fill in both themes`() {
        for (dark in listOf(false, true)) for (tone in AdvisoryTone.values()) {
            val (fill, text) = advisoryPalette(tone, dark)
            assertTrue("$tone dark=$dark ${contrast(fill, text)}", contrast(fill, text) >= 4.5)
        }
    }

    @Test
    fun `in dark theme the fills never get paler as the stance rises and danger is the strongest`() {
        val l = AdvisoryTone.values().map { luminance(advisoryPalette(it, true).first) }
        assertTrue(l.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(l.max(), l.last(), 0.0)
    }

    @Test
    fun `in light theme stance 0 is blue-grey and stance 1 is clearly amber`() {
        val neutral = advisoryPalette(AdvisoryTone.NEUTRAL, false).first
        val caution = advisoryPalette(AdvisoryTone.CAUTION, false).first
        assertTrue((neutral and 255) > (neutral shr 16 and 255))
        assertTrue((caution shr 16 and 255) - (caution and 255) >= 0x40)
    }

    @Test
    fun `every pipeline label key maps to its own string and unknown or missing keys fall back to the label`() {
        val keys = listOf(
            "uk_none", "uk_all_whole", "uk_essential_whole", "uk_all_parts", "uk_essential_parts",
            "uk_all_parts_essential_other", "de_none", "de_advised_against", "de_partial", "de_warning",
        )
        val res = keys.map { advisoryLabelRes(it) }
        assertTrue(res.all { it != null })
        assertEquals(keys.size, res.toSet().size)
        assertNull(advisoryLabelRes(null))
        assertNull(advisoryLabelRes("uk_from_the_future"))
        assertNull(advisoryLabelRes(""))
    }

    @Test
    fun `the German advised-against label stops pointing at notes when the entry has none`() {
        assertNotEquals(advisoryLabelRes("de_advised_against", true), advisoryLabelRes("de_advised_against", false))
        assertEquals(advisoryLabelRes("de_advised_against"), advisoryLabelRes("de_advised_against", true))
        assertEquals(advisoryLabelRes("de_partial", true), advisoryLabelRes("de_partial", false))
    }

    @Test
    fun `the advisory is hidden on every own passport country and shown elsewhere`() {
        assertEquals(false, showsAdvisory("DE", listOf("DE")))
        assertEquals(false, showsAdvisory("fr", listOf("DE", "FR")))
        assertEquals(true, showsAdvisory("FR", listOf("DE")))
        assertEquals(true, showsAdvisory("FR", emptyList()))
    }

    @Test
    fun `a single passport hides only its own country`() {
        val own = ownPassportCodes("DE", null, null)
        assertEquals(false, showsAdvisory("DE", own))
        assertEquals(true, showsAdvisory("FR", own))
    }

    @Test
    fun `a second passport hides its country too`() {
        val own = ownPassportCodes("DE", "FR", null)
        assertEquals(false, showsAdvisory("FR", own))
        assertEquals(false, showsAdvisory("DE", own))
        assertEquals(true, showsAdvisory("IT", own))
    }

    @Test
    fun `in partner mode the partner's country shows while the user's own and second countries hide`() {
        val own = ownPassportCodes("DE", "FR", listOf("DE", "FR"))
        assertEquals(true, showsAdvisory("JP", own)) // the partner's passport country is not in `own`
        assertEquals(false, showsAdvisory("DE", own))
        assertEquals(false, showsAdvisory("FR", own))
    }

    @Test
    fun `own passport matching ignores case`() {
        val own = ownPassportCodes("de", null, listOf("Fr"))
        assertEquals(false, showsAdvisory("DE", own))
        assertEquals(false, showsAdvisory("fr", own))
    }

    @Test
    fun `a place with no data from any source has no toggle and one with some data has`() {
        assertEquals(false, advisoryHasDetails(Agreement(withData = 0, against = 0)))
        assertEquals(true, advisoryHasDetails(Agreement(withData = 1, against = 0)))
    }

    @Test
    fun `a text-only entry reads See text on the chip and the pill whatever its stance or notes`() {
        val e = AdvisoryEntry(0, "German page text only", "2026-01-01", "https://www.auswaertiges-amt.de/x", labelKey = "de_text_only", text = listOf("A"), textOnly = true)
        assertEquals(R.string.advisory_chip_level_text_only, advisoryChipLabelRes(0, hasNotes = false, textOnly = true))
        assertEquals(R.string.advisory_chip_level_text_only, advisoryChipLabelRes(0, hasNotes = true, textOnly = true))
        assertEquals(R.string.advisory_chip_level_text_only, advisoryEntryLabelRes(e))
        assertEquals(R.string.advisory_chip_level_text_only, advisoryEntryLabelRes(e.copy(labelKey = null)))
        assertEquals(R.string.advisory_chip_level_text_only, advisoryLabelRes("de_text_only"))
        assertEquals(AdvisoryTone.NEUTRAL, advisoryTone(e.stance))
        assertNotEquals(R.string.advisory_chip_level_0, advisoryChipLabelRes(e.stance, textOnly = true))
        assertNull(advisoryHeadline(agreementOf(mapOf("DE" to e))))
    }

    @Test
    fun `each stance has its own short chip label and an unknown one points at the details`() {
        val ids = (0..3).map { advisoryChipLabelRes(it) }
        assertEquals(4, ids.toSet().size)
        assertEquals(R.string.advisory_chip_level_unknown, advisoryChipLabelRes(7))
        assertEquals(R.string.advisory_chip_level_unknown, advisoryChipLabelRes(0, hasNotes = true))
        assertEquals(R.string.advisory_chip_level_0, advisoryChipLabelRes(0, hasNotes = false))
        assertEquals(R.string.advisory_chip_level_unknown, advisoryChipLabelRes(-1))
        assertNotEquals(R.string.advisory_chip_level_unknown, ids.first())
    }

    // --- preview note ------------------------------------------------------------

    private fun noted(stance: Int, vararg notes: String) =
        AdvisoryEntry(stance, "x", "2026-12-01", "https://example.org", notes = notes.toList())

    @Test
    fun `the preview note comes from the highest stance that has notes`() {
        val entries = mapOf("US" to noted(1, "us"), "UK" to noted(2, "uk"), "DE" to noted(0, "de"))
        assertEquals("UK" to "uk", advisoryPreviewNote(entries))
    }

    @Test
    fun `equal stances are broken in the order US UK DE`() {
        assertEquals("US" to "us", advisoryPreviewNote(mapOf("DE" to noted(2, "de"), "UK" to noted(2, "uk"), "US" to noted(2, "us"))))
        assertEquals("UK" to "uk", advisoryPreviewNote(mapOf("DE" to noted(2, "de"), "UK" to noted(2, "uk"))))
    }

    @Test
    fun `a stance 0 entry with notes still qualifies`() {
        assertEquals("DE" to "Von Reisen wird abgeraten", advisoryPreviewNote(mapOf("DE" to noted(0, "Von Reisen wird abgeraten"))))
    }

    @Test
    fun `a higher stance without notes does not hide a lower one with notes`() {
        assertEquals("UK" to "uk", advisoryPreviewNote(mapOf("US" to noted(3), "UK" to noted(1, "uk"))))
    }

    @Test
    fun `no notes anywhere gives no preview`() {
        assertNull(advisoryPreviewNote(mapOf("US" to noted(3), "DE" to noted(2))))
        assertNull(advisoryPreviewNote(emptyMap()))
    }

    @Test
    fun `the preview shows the first note exactly as published`() {
        val long = "Avoid the border regions " + "x".repeat(600) + "  trailing "
        assertEquals("US" to long, advisoryPreviewNote(mapOf("US" to noted(2, long, "second"))))
    }

    @Test
    fun `the German original tag shows for the German source in a non-German app`() {
        assertTrue(showsGermanOriginalTag("DE", "en"))
        assertTrue(showsGermanOriginalTag("DE", "ru"))
    }

    @Test
    fun `the German original tag is hidden for a German reader`() {
        assertFalse(showsGermanOriginalTag("DE", "de"))
    }

    @Test
    fun `the German original tag is never shown for the US or UK source`() {
        assertFalse(showsGermanOriginalTag("US", "en"))
        assertFalse(showsGermanOriginalTag("UK", "ru"))
        assertFalse(showsGermanOriginalTag("UK", "de"))
    }
    // --- full text preview ----------------------------------------------------------

    private val boiler = "Die Sicherheitslage in Ihrem Reiseland kann sich schnell verändern. Abonnieren Sie den Newsletter."

    @Test
    fun `the German newsletter notice before the first heading is skipped`() {
        val text = listOf(boiler, "# Aktuelles", "Von Reisen nach Niger wird abgeraten.")
        assertEquals("Von Reisen nach Niger wird abgeraten.", advisoryPreview("DE", text))
    }

    @Test
    fun `a text with no heading is not skipped for any source but German keeps its whole text`() {
        assertEquals("FCDO advises against all travel.", advisoryPreview("UK", listOf("FCDO advises against all travel.")))
        assertEquals(boiler, advisoryPreview("DE", listOf(boiler)))
    }

    @Test
    fun `consecutive headings are skipped and a list item counts as the first line, the next lines follow`() {
        val text = listOf("# Sicherheit", "# Terrorismus", "• Beachten Sie die Hinweise.", "Weiter.")
        assertEquals("• Beachten Sie die Hinweise.\nWeiter.", advisoryPreview("DE", text))
    }

    @Test
    fun `a long paragraph is cut at a sentence end and ends in an ellipsis`() {
        val first = "A".repeat(150) + "."
        val second = " " + "B".repeat(200) + "."
        val third = " " + "C".repeat(100) + "."
        val p = advisoryPreview("US", listOf(first + second + third))!!
        assertEquals(first + second + "\u2026", p)
        assertTrue(p.length <= ADVISORY_PREVIEW_CHARS + 1)
    }

    @Test
    fun `a sentence longer than the limit is cut at a word and still ends in an ellipsis`() {
        val p = advisoryPreview("US", listOf("word ".repeat(100)))!!
        assertTrue(p.endsWith("word\u2026"))
        assertTrue(p.length <= ADVISORY_PREVIEW_CHARS + 1)
    }

    @Test
    fun `a short text is shown whole without an ellipsis, one paragraph per line`() {
        assertEquals("Exercise normal precautions.\nSecond paragraph.", advisoryPreview("US", listOf("Exercise normal precautions.", "Second paragraph.")))
    }

    @Test
    fun `a title the next line repeats is skipped`() {
        val text = listOf("FCDO advises against all travel to Russia", "FCDO advises against all travel to Russia due to the risks.")
        assertEquals("FCDO advises against all travel to Russia due to the risks.", advisoryPreview("UK", text))
    }

    @Test
    fun `a period after an abbreviation is not a sentence end`() {
        val p = advisoryPreview("US", listOf("Leave now. " + "word ".repeat(30) + "All U.S. citizens should " + "word ".repeat(60)))!!
        assertTrue(!p.endsWith("U.S.\u2026"))
    }

    @Test
    fun `a dotted token followed by a capital is a sentence end`() {
        val p = advisoryPreview("US", listOf("Intro. " + "word ".repeat(30) + "Stay safe in the U.S. " + "Next sentence " + "word ".repeat(60)))!!
        assertTrue(p.endsWith("U.S.\u2026"))
    }

    @Test
    fun `a heading after the lead is a plain line of the preview`() {
        assertEquals("One.\nNext\nNever reached.", advisoryPreview("US", listOf("One.", "# Next", "Never reached.")))
    }

    @Test
    fun `the German newsletter notice before the first heading is not part of the body`() {
        val lines = advisoryBody("DE", listOf("Newsletter notice.", "# Sicherheit", "Text.")).map { it.text }
        assertEquals(listOf("Sicherheit", "Text."), lines)
        assertEquals(listOf("Newsletter notice.", "Text."), advisoryBody("US", listOf("Newsletter notice.", "Text.")).map { it.text })
    }

    @Test
    fun `a lead-in ending in a colon is joined with the list that follows it and the lines after`() {
        val text = listOf("FCDO advises against all travel to:", "• Agadez", "• Diffa", "# Other", "Never reached.")
        assertEquals("FCDO advises against all travel to:\n• Agadez\n• Diffa\nOther\nNever reached.", advisoryPreview("UK", text))
    }

    @Test
    fun `a long list after a lead-in is cut at a line end`() {
        val items = (1..40).map { "• Region number $it of the country" }
        val p = advisoryPreview("UK", listOf("Advises against travel to:") + items)!!
        assertTrue(p.endsWith("\u2026"))
        assertTrue(p.length <= ADVISORY_PREVIEW_CHARS + 1)
        assertFalse(p.dropLast(1).endsWith(" "))
    }

    @Test
    fun `no text gives no preview so the row falls back to notes`() {
        assertNull(advisoryPreview("US", emptyList()))
        assertNull(advisoryPreview("DE", listOf("# Only", "# Headings")))
    }

    @Test
    fun `line markers are removed and kinds are told apart`() {
        val l = advisoryLines(listOf("# Head", "• item", "plain", "# "))
        assertEquals(
            listOf(AdvisoryLineKind.HEADING to "Head", AdvisoryLineKind.ITEM to "item", AdvisoryLineKind.PARAGRAPH to "plain"),
            l.map { it.kind to it.text },
        )
    }
    @Test
    fun `a text that fits whole in the preview has nothing to expand`() {
        val text = listOf("One.", "\u2022 Two.")
        assertEquals(false, advisoryCanExpand("US", text, advisoryPreview("US", text)!!))
        val long = listOf("Lead.", "word ".repeat(200))
        assertEquals(true, advisoryCanExpand("US", long, advisoryPreview("US", long)!!))
    }

    @Test
    fun `a text-only source counts for details but not for the agreement`() {
        assertEquals(true, advisoryHasDetails(Agreement(against = 0, withData = 0, textOnly = 1)))
        assertNull(advisoryHeadline(Agreement(against = 0, withData = 0, textOnly = 1)))
        assertEquals(listOf<Any>(2, 2), advisoryHeadline(Agreement(2, 2, 1))!!.second.toList())
    }

}
