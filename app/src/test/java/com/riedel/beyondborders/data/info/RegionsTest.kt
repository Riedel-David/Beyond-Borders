package com.riedel.beyondborders.data.info

import com.riedel.beyondborders.ui.places.WeatherInfo
import com.riedel.beyondborders.ui.places.weatherDataFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class RegionsTest {
    private fun region(id: String, name: String, names: Map<String, String> = emptyMap(), nearest: Boolean = false) =
        ClimateRegion(id, name, names, List(12) { 200.0 }, List(12) { 50 }, nearest)

    @Test
    fun `a region is named in the app language when the file has it and in English otherwise`() {
        val r = region("X-1", "Bavaria", mapOf("de" to "Bayern", "pt" to "Baviera"))
        assertEquals("Bayern", regionLabel(r, Locale.GERMAN))
        assertEquals("Baviera", regionLabel(r, Locale.forLanguageTag("pt-PT")))
        assertEquals("Baviera", regionLabel(r, Locale.forLanguageTag("pt-BR")))
        assertEquals("Bavaria", regionLabel(r, Locale.FRENCH))
        assertEquals("Bavaria", regionLabel(r, Locale.ENGLISH))
    }

    @Test
    fun `rows are sorted with the locale collator so an accented name sits with its plain letter`() {
        val rs = listOf(region("A-1", "Zeta"), region("A-2", "Östergötland"), region("A-3", "Oslo"), region("A-4", "Alpha"))
        assertEquals(listOf("Alpha", "Oslo", "Östergötland", "Zeta"), regionRows(rs, Locale.GERMAN).map { it.label })
        // Swedish puts Ö after Z.
        assertEquals(listOf("Alpha", "Oslo", "Zeta", "Östergötland"), regionRows(rs, Locale.forLanguageTag("sv")).map { it.label })
    }

    @Test
    fun `search folds case and diacritics and also finds the English name`() {
        val rows = regionRows(
            listOf(region("A-1", "Zurich", mapOf("de" to "Zürich")), region("A-2", "Łódź"), region("A-3", "Bern")),
            Locale.GERMAN,
        )
        assertEquals(listOf("Zürich"), filterRegionRows(rows, "zuri").map { it.label })
        assertEquals(listOf("Zürich"), filterRegionRows(rows, "ZÜRICH").map { it.label })
        assertEquals(listOf("Łódź"), filterRegionRows(rows, "lodz").map { it.label })
        assertEquals(3, filterRegionRows(rows, "  ").size)
        assertTrue(filterRegionRows(rows, "xyz").isEmpty())
    }

    @Test
    fun `only regions sharing a name within the country get the id suffix`() {
        val rows = regionRows(listOf(region("ARG-10", "Buenos Aires"), region("ARG-11", "Buenos Aires"), region("ARG-12", "Salta")), Locale.ENGLISH)
        assertEquals(listOf("10", "11", null), rows.map { it.secondary })
        assertEquals(listOf("ARG-10", "ARG-11", "ARG-12"), rows.map { it.id })
    }

    @Test
    fun `a selection from another place never resolves and an unknown id falls back to the whole country`() {
        val rs = listOf(region("THA-1", "Ranong"))
        assertSame(rs[0], selectedRegion("TH", regionSelectionKey("th", "THA-1"), rs))
        assertNull(selectedRegion("RU", regionSelectionKey("TH", "THA-1"), rs))
        assertNull(selectedRegion("TH", regionSelectionKey("TH", "THA-9"), rs))
        assertNull(selectedRegion("TH", null, rs))
    }

    @Test
    fun `the data for a selection is the region's numbers and the country's own when nothing is chosen`() {
        val base = WeatherInfo(List(12) { 10.0 }, List(12) { 5 }, true, listOf(region("A-1", "R")))
        assertSame(base, weatherDataFor(base, null))
        val r = ClimateRegion("A-1", "R", emptyMap(), List(12) { 30.5 }, List(12) { 99 }, false)
        val out = weatherDataFor(base, r)
        assertEquals(30.5, out.tempC[3], 0.0)
        assertEquals(99, out.precipMm[11])
        assertTrue(out.regionVaries)
    }

    @Test
    fun `a duplicated region id within a country keeps only the first`() {
        fun r(name: String) = """{"id":"A-1","name":"$name","t":[1,2,3,4,5,6,7,8,9,10,11,12],"p":[1,2,3,4,5,6,7,8,9,10,11,12]}"""
        val parsed = parseRegions("""{"countries":{"AA":{"regions":[${r("First")},${r("Second")}]}}}""")!!
        assertEquals(listOf("First"), parsed["AA"]!!.map { it.name })
    }

    @Test
    fun `the parser drops a bad region and a bad country but keeps the rest, and a broken file is null`() {
        val ok = """{"id":"A-1","name":"One","names":{"de":"Eins"},"t":[1,2,3,4,5,6,7,8,9,10,11,12],"p":[1,2,3,4,5,6,7,8,9,10,11,12],"flags":["nearest"]}"""
        val short = """{"id":"A-2","name":"Two","t":[1],"p":[1]}"""
        val text = """{"countries":{"aa":{"regions":[$ok,$short]},"BB":{"regions":"oops"},"CC":{}}}"""
        val parsed = parseRegions(text)!!
        assertEquals(setOf("AA"), parsed.keys)
        val r = parsed["AA"]!!.single()
        assertTrue(r.nearest)
        assertEquals(0.1, r.tempC[0], 1e-9)
        assertEquals("Eins", r.names["de"])
        assertNull(parseRegions("not json"))
        assertNull(parseRegions("""{"x":1}"""))
    }

    @Test
    fun `the bundled file parses and Thailand's two coasts peak in different months`() {
        val all = parseRegions(File("src/main/assets/climate_regions.json").readText())
        assertNotNull(all)
        val th = all!!.getValue("TH")
        fun peak(n: String) = th.first { it.name == n }.precipMm.let { it.indexOf(it.max()) }
        assertTrue(peak("Ranong") != peak("Songkhla"))
        assertTrue(all.getValue("RU").size > 70)
        assertTrue(all.values.all { rs -> rs.all { it.tempC.size == 12 && it.precipMm.size == 12 } })
    }
}
