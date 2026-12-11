package com.riedel.beyondborders.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaccinesTest {

    @Test
    fun `parsing drops names this build does not know and keeps the rest`() {
        val parsed = parseVaccines(setOf("RABIES", "NOT_A_VACCINE", "typhoid", "TYPHOID"))
        assertEquals(setOf(VaccineId.RABIES, VaccineId.TYPHOID), parsed)
    }

    @Test
    fun `parsing null or empty storage gives the empty set`() {
        assertTrue(parseVaccines(null).isEmpty())
        assertTrue(parseVaccines(emptySet()).isEmpty())
    }

    @Test
    fun `encoding then parsing returns the same set for every vaccine`() {
        val all = VaccineId.entries.toSet()
        assertEquals(all, parseVaccines(encodeVaccines(all)))
    }

    @Test
    fun `ticking and unticking changes only that vaccine and is idempotent`() {
        val start = setOf(VaccineId.POLIO)
        val ticked = withVaccine(start, VaccineId.MMR, true)
        assertEquals(setOf(VaccineId.POLIO, VaccineId.MMR), ticked)
        assertEquals(ticked, withVaccine(ticked, VaccineId.MMR, true))
        assertEquals(start, withVaccine(ticked, VaccineId.MMR, false))
        assertEquals(start, withVaccine(start, VaccineId.MMR, false))
        assertEquals(setOf(VaccineId.POLIO), start)
    }

    @Test
    fun `held vaccines come back in display order whatever order they were ticked in`() {
        val held = linkedSetOf(VaccineId.INFLUENZA, VaccineId.HEPATITIS_A, VaccineId.RABIES)
        assertEquals(listOf(VaccineId.HEPATITIS_A, VaccineId.RABIES, VaccineId.INFLUENZA), heldVaccinesInOrder(held))
    }

    @Test
    fun `the persisted names are the contract so the list is the agreed seventeen`() {
        assertEquals(
            listOf(
                "HEPATITIS_A", "HEPATITIS_B", "TYPHOID", "YELLOW_FEVER", "RABIES", "JAPANESE_ENCEPHALITIS",
                "TICK_BORNE_ENCEPHALITIS", "MENINGOCOCCAL", "CHOLERA", "DENGUE", "CHIKUNGUNYA", "POLIO", "TUBERCULOSIS", "MMR",
                "TETANUS_DIPHTHERIA_PERTUSSIS", "COVID_19", "INFLUENZA",
            ),
            VaccineId.entries.map { it.name },
        )
    }

    @Test
    fun `Delete everything is not told to keep the vaccine key`() {
        assertFalse(SettingsStore.KEY_VACCINES in SettingsStore.KEPT_KEYS)
    }

    @Test
    fun `vaccination status is not written into the export or the staged snapshot`() {
        // Both files are built from the places only; a mention of vaccines here would be
        // the first step to health data riding along in a shared file or Auto Backup.
        listOf("TravelBackup.kt", "BackupMerge.kt", "CloudSnapshot.kt").forEach { name ->
            val text = File("src/main/java/com/riedel/beyondborders/data/backup/$name").readText()
            assertFalse("$name mentions vaccines", text.contains("vaccin", ignoreCase = true))
            assertFalse("$name touches VaccineId", text.contains("VaccineId"))
        }
    }

    @Test
    fun `the vaccine key lives in the excluded settings file and no backup rule includes anything`() {
        val store = File("src/main/java/com/riedel/beyondborders/settings/SettingsStore.kt").readText()
        assertTrue(store.contains("SETTINGS_FILE = \"beyondborders.settings\""))
        listOf("backup_rules.xml", "data_extraction_rules.xml").forEach { name ->
            val rules = File("src/main/res/xml/$name").readText()
            assertTrue("$name must exclude the settings prefs", rules.contains("""<exclude domain="sharedpref" path="beyondborders.settings.xml"/>"""))
            assertFalse("$name must not use include rules", rules.contains("<include"))
        }
    }
}
