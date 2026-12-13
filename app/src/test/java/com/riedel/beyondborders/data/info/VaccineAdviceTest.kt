package com.riedel.beyondborders.data.info

import com.riedel.beyondborders.settings.VaccineId
import com.riedel.beyondborders.ui.places.SheetSectionId
import com.riedel.beyondborders.ui.places.sheetFooterLines
import com.riedel.beyondborders.ui.places.sheetInfoFor
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaccineAdviceTest {
    private val today = LocalDate.of(2026, 12, 11)

    private fun file(places: String, asOf: String = "2026-12-11") = """{"asOf":"$asOf","places":{$places}}"""

    private val thailand = """"TH":{"req":["YELLOW_FEVER"],"most":["HEPATITIS_A","TETANUS_DIPHTHERIA_PERTUSSIS"],"some":["DENGUE","RABIES","TYPHOID"],"regional":false,"url":"https://travelhealthpro.org.uk/countries/thailand"}"""

    private fun advice(json: String = file(thailand), code: String = "TH") =
        vaccineAdviceFor(code, CountryInfoData(null, null, vaccines = parseVaccineAdvice(json)), today)

    private fun label(id: VaccineId) = id.name.lowercase()

    @Test
    fun `a malformed file is null and a file without places is null`() {
        assertNull(parseVaccineAdvice("not json"))
        assertNull(parseVaccineAdvice("""{"asOf":"2026-12-11"}"""))
        assertNull(parseVaccineAdvice("""{"places":{}}"""))
        assertNull(parseVaccineAdvice("""{"asOf":"yesterday","places":{}}"""))
    }

    @Test
    fun `a malformed place is dropped alone and unknown ids are dropped`() {
        val json = file(
            thailand + ""","XX":{"req":[],"most":[],"some":[],"url":"https://a.example/x"}""" +
                ""","BAD":{"req":["YELLOW_FEVER"],"most":[],"some":[],"url":"http://a.example/x"}""" +
                ""","NOURL":{"req":["YELLOW_FEVER"]}""" +
                ""","BR":{"req":[],"most":["HEPATITIS_A","FUTURE_VACCINE",7],"some":[],"regional":true,"url":"https://a.example/br"}""",
        )
        val d = parseVaccineAdvice(json)!!
        assertEquals(setOf("TH", "BR"), d.places.keys)
        assertEquals(listOf(VaccineId.HEPATITIS_A), d.places.getValue("BR").most)
        assertTrue(d.places.getValue("BR").regional)
    }

    @Test
    fun `an id listed in two tiers keeps only the highest one`() {
        val d = parseVaccineAdvice(file(""""FR":{"req":["POLIO"],"most":["POLIO","RABIES"],"some":["RABIES","MMR"],"url":"https://a.example/fr"}"""))!!
        val p = d.places.getValue("FR")
        assertEquals(listOf(VaccineId.POLIO), p.required)
        assertEquals(listOf(VaccineId.RABIES), p.most)
        assertEquals(listOf(VaccineId.MMR), p.some)
    }

    @Test
    fun `a place absent from the file has no advice`() {
        assertNull(advice(code = "GL"))
        assertNotNull(advice(code = "th"))
    }

    @Test
    fun `advice is hidden once the file is older than 180 days and shown on the last day`() {
        assertNotNull(vaccineAdviceFor("TH", CountryInfoData(null, null, vaccines = parseVaccineAdvice(file(thailand, "2026-06-14"))), today))
        assertNull(vaccineAdviceFor("TH", CountryInfoData(null, null, vaccines = parseVaccineAdvice(file(thailand, "2026-06-13"))), today))
        assertNull(vaccineAdviceFor("TH", null, today))
        assertNull(vaccineAdviceFor("TH", CountryInfoData(null, null), today))
    }

    @Test
    fun `chips run red then orange then grey each alphabetical by label and ticked ones keep their place`() {
        val chips = vaccineChips(advice()!!, setOf(VaccineId.HEPATITIS_A, VaccineId.RABIES), ::label, Locale.ENGLISH)
        assertEquals(
            listOf(
                VaccineChip(VaccineId.YELLOW_FEVER, VaccineTier.REQUIRED, false),
                VaccineChip(VaccineId.HEPATITIS_A, VaccineTier.MOST, true),
                VaccineChip(VaccineId.TETANUS_DIPHTHERIA_PERTUSSIS, VaccineTier.MOST, false),
                VaccineChip(VaccineId.DENGUE, VaccineTier.SOME, false),
                VaccineChip(VaccineId.RABIES, VaccineTier.SOME, true),
                VaccineChip(VaccineId.TYPHOID, VaccineTier.SOME, false),
            ),
            chips,
        )
    }

    @Test
    fun `the order follows the localised label and not the id`() {
        val labels = mapOf(VaccineId.DENGUE to "Zeta", VaccineId.RABIES to "Alpha", VaccineId.TYPHOID to "Mu")
        val chips = vaccineChips(advice()!!, emptySet(), { labels[it] ?: it.name }, Locale.ENGLISH)
        assertEquals(listOf(VaccineId.RABIES, VaccineId.TYPHOID, VaccineId.DENGUE), chips.filter { it.tier == VaccineTier.SOME }.map { it.id })
    }

    @Test
    fun `the summary counts certificate and most travellers only and never the grey tier`() {
        val a = advice()!!
        assertEquals(VaccineSummary(0, 3), vaccineSummary(a, emptySet()))
        assertEquals(VaccineSummary(1, 3), vaccineSummary(a, setOf(VaccineId.HEPATITIS_A, VaccineId.RABIES)))
        assertEquals(
            VaccineSummary(3, 3),
            vaccineSummary(a, setOf(VaccineId.YELLOW_FEVER, VaccineId.HEPATITIS_A, VaccineId.TETANUS_DIPHTHERIA_PERTUSSIS)),
        )
    }

    @Test
    fun `a place whose advice varies by region has no summary even when every listed vaccine is ticked`() {
        val a = advice(file(""""BR":{"req":[],"most":["HEPATITIS_A"],"regional":true,"url":"https://a.example/br"}"""), "BR")!!
        assertNull(vaccineSummary(a, setOf(VaccineId.HEPATITIS_A)))
    }

    @Test
    fun `a place with only grey vaccines has no summary`() {
        val a = advice(file(""""JP":{"req":[],"most":[],"some":["DENGUE"],"url":"https://a.example/jp"}"""), "JP")!!
        assertNull(vaccineSummary(a, emptySet()))
    }

    @Test
    fun `the generic certificate hint is skipped only when yellow fever is the whole red tier`() {
        assertFalse(showsGenericCertificateHint(advice()!!))
        val polio = advice(file(""""SA":{"req":["YELLOW_FEVER","POLIO"],"url":"https://a.example/sa"}"""), "SA")!!
        assertTrue(showsGenericCertificateHint(polio))
    }

    @Test
    fun `the regional flag is carried through`() {
        val a = advice(file(""""BR":{"most":["TYPHOID"],"regional":true,"url":"https://a.example/br"}"""), "BR")!!
        assertTrue(a.place.regional)
        assertFalse(advice()!!.place.regional)
    }

    @Test
    fun `the sheet puts vaccinations first among the data sections and credits them in the footer only when shown`() {
        val data = CountryInfoData(null, null, vaccines = parseVaccineAdvice(file(thailand)))
        val info = sheetInfoFor("TH", data, today, Instant.parse("2026-12-11T00:00:00Z"))
        assertEquals(listOf(SheetSectionId.VACCINES), info.sections())
        assertNull(sheetInfoFor("GL", data, today, Instant.now()).vaccines)
        val withCredit = sheetFooterLines(null, null, null, false, "check", vaccineCredit = "credit")
        assertTrue("credit" in withCredit)
        assertFalse("credit" in sheetFooterLines(null, null, null, false, "check"))
    }

    @Test
    fun `the bundled file parses and Thailand has yellow fever as certificate and Brazil none`() {
        val d = parseVaccineAdvice(File("src/main/assets/vaccines.json").readText())!!
        assertTrue(d.places.size > 100)
        assertEquals(listOf(VaccineId.YELLOW_FEVER), d.places.getValue("TH").required)
        assertTrue(d.places.getValue("BR").required.isEmpty())
        assertTrue(d.places.values.all { it.url.startsWith("https://") })
    }
}
