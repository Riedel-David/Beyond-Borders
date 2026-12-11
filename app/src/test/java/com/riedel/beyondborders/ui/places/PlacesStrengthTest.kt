package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.data.visa.VisaRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacesStrengthTest {

    private fun reg(passport: String, asOf: String = "2026-01-01", vararg rows: Pair<String, String>) = VisaRegistry.parse(
        """{"passport":"$passport","asOf":"$asOf",
        "dataset":{"name":"n","url":"https://e.org","licence":"L"},"iataUrl":"https://e.org",
        "requirements":[${rows.joinToString(",") { """{"code":"${it.first}","category":"${it.second}","source":"dataset"}""" }}]}"""
    )

    private val primary = reg("AA", rows = arrayOf("BB" to "VISA_FREE", "CC" to "VISA_REQUIRED", "DD" to "VISA_REQUIRED", "EE" to "E_VISA"))

    @Test
    fun `score counts visa-free, eTA and visa on arrival and nothing else`() {
        val r = reg("AA", rows = arrayOf("A" to "HOME", "B" to "VISA_FREE", "C" to "ETA", "D" to "VISA_ON_ARRIVAL", "E" to "E_VISA", "F" to "CHECK"))
        assertEquals(4, strengthScore(r))
    }

    @Test
    fun `score equals the single-passport map legend sum for visa-free, eTA and on-arrival bands`() {
        val de = VisaRegistry.parse(File("src/main/assets/visa.json").readText())
        val bands = combinedBandCounts(de, null)
        val sum = listOf(VisaBand.VISA_FREE, VisaBand.ETA, VisaBand.VISA_ON_ARRIVAL).sumOf { bands[it] ?: 0 }
        assertEquals(sum, strengthScore(de))
    }

    @Test
    fun `ties share a rank and the next rank skips`() {
        val strong = reg("S1", rows = arrayOf("X" to "VISA_FREE", "Y" to "VISA_FREE", "Z" to "VISA_FREE"))
        val strong2 = reg("S2", rows = arrayOf("X" to "VISA_FREE", "Y" to "VISA_FREE", "Z" to "VISA_FREE"))
        val me = reg("ME", rows = arrayOf("X" to "VISA_FREE", "Y" to "VISA_FREE"))
        val weak = reg("W1", rows = arrayOf("X" to "VISA_FREE"))
        val s = passportStrength(me, sequenceOf(strong, strong2, weak))
        assertEquals(3, s.rank)
        assertEquals(4, s.ofTotal)
        val tied = passportStrength(strong, sequenceOf(strong2, me, weak))
        assertEquals(1, tied.rank)
    }

    @Test
    fun `the primary passport appearing in the field is counted once`() {
        val s = passportStrength(primary, sequenceOf(primary, reg("BB", rows = arrayOf("AA" to "VISA_FREE"))))
        assertEquals(2, s.ofTotal)
    }

    @Test
    fun `a second passport only adds places that were not already visa-free`() {
        val other = reg("XX", rows = arrayOf("BB" to "VISA_FREE", "CC" to "VISA_FREE", "DD" to "ETA", "EE" to "HOME"))
        // CC and EE become visa-free; BB already was; DD is only an eTA.
        assertEquals(2, secondPassportGain(primary, other))
    }

    @Test
    fun `a place only the other passport answers counts when it is visa-free`() {
        val other = reg("XX", rows = arrayOf("ZZ" to "VISA_FREE"))
        assertEquals(1, secondPassportGain(primary, other))
    }

    @Test
    fun `every candidate that adds something comes back by gain then code and zero gains are dropped`() {
        val c = listOf(
            reg("P1", rows = arrayOf("CC" to "VISA_FREE")),
            reg("P2", rows = arrayOf("CC" to "VISA_FREE", "DD" to "VISA_FREE")),
            reg("P3", rows = arrayOf("CC" to "VISA_FREE", "DD" to "VISA_FREE", "EE" to "VISA_FREE")),
            reg("P0", rows = arrayOf("CC" to "VISA_FREE")),
            reg("NO", rows = arrayOf("BB" to "VISA_FREE")),
            reg("P4", rows = arrayOf("CC" to "VISA_FREE")),
        )
        val s = passportStrength(primary, c.asSequence())
        assertEquals(listOf("P3", "P2", "P0", "P1", "P4"), s.gains.map { it.passport })
        assertEquals(listOf(3, 2, 1, 1, 1), s.gains.map { it.extraVisaFree })
    }

    @Test
    fun `as-of is the oldest dataset and blank when any is not a date`() {
        val old = reg("OL", asOf = "2025-06-01", rows = arrayOf("BB" to "VISA_FREE"))
        assertEquals("2025-06-01", passportStrength(primary, sequenceOf(old)).asOf)
        val bad = reg("BD", asOf = "unknown", rows = arrayOf("BB" to "VISA_FREE"))
        assertEquals("", passportStrength(primary, sequenceOf(bad)).asOf)
    }

    @Test
    fun `with a held second passport gains are on top of it and the held one is not a candidate`() {
        val held = reg("HH", rows = arrayOf("CC" to "VISA_FREE"))
        val other = reg("XX", rows = arrayOf("CC" to "VISA_FREE", "DD" to "VISA_FREE"))
        // CC is already open through the held passport, so only DD is new.
        assertEquals(1, secondPassportGain(primary, other, held))
        val s = passportStrength(primary, sequenceOf(held, other), held = held)
        assertEquals(listOf("XX"), s.gains.map { it.passport })
        assertEquals("HH", s.heldSecond)
    }

    @Test
    fun `the ranking lists everyone best first with shared ranks for ties`() {
        val a = reg("A1", rows = arrayOf("X" to "VISA_FREE", "Y" to "VISA_FREE"))
        val b = reg("B1", rows = arrayOf("X" to "VISA_FREE", "Y" to "VISA_FREE"))
        val me = reg("ME", rows = arrayOf("X" to "VISA_FREE"))
        val s = passportStrength(me, sequenceOf(b, a))
        assertEquals(listOf("A1" to 1, "B1" to 1, "ME" to 3), s.ranking.map { it.passport to it.rank })
    }

    @Test
    fun `the places listed for a candidate are exactly the ones its gain number counts`() {
        val held = reg("HH", rows = arrayOf("CC" to "VISA_FREE"))
        val other = reg("XX", rows = arrayOf("BB" to "VISA_FREE", "CC" to "VISA_FREE", "DD" to "VISA_FREE", "EE" to "ETA", "ZZ" to "VISA_FREE"))
        for (h in listOf(null, held)) {
            val list = secondPassportGainRequirements(primary, other, h)
            assertEquals(secondPassportGain(primary, other, h), list.size)
            assertTrue(list.all { it.isVisaFree })
        }
        assertEquals(setOf("CC", "DD", "ZZ"), secondPassportGainRequirements(primary, other).map { it.code }.toSet())
        assertEquals(setOf("DD", "ZZ"), secondPassportGainRequirements(primary, other, held).map { it.code }.toSet())
    }

    @Test
    fun `DE ranks against shipped passports with a sensible field`() {
        val de = VisaRegistry.parse(File("src/main/assets/visa.json").readText())
        val others = File("src/main/assets").listFiles { f -> f.name.startsWith("visa_") && f.name.endsWith(".json") }!!
            .asSequence().map { VisaRegistry.parse(it.readText()) }
        val s = passportStrength(de, others)
        assertTrue(s.ofTotal > 150)
        assertTrue(s.rank in 1..s.ofTotal)
    }
}
