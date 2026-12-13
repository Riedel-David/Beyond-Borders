package com.riedel.beyondborders.data.info

import com.riedel.beyondborders.ui.places.WeatherInfo
import com.riedel.beyondborders.ui.places.weatherDataFor
import com.riedel.beyondborders.ui.mapSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class RegionsTest {
    private fun zone(id: String, name: String, names: Map<String, String> = emptyMap()) =
        ClimateZone(id, name, names, List(12) { 20.0 }, List(12) { 50 }, emptyList())

    @Test
    fun `a zone reads in the locale language, pt covers both Portuguese locales, and English is the fallback`() {
        val z = zone("N", "North", mapOf("de" to "Norden", "pt" to "Norte"))
        assertEquals("Norden", zoneLabel(z, Locale.GERMAN))
        assertEquals("Norte", zoneLabel(z, Locale.forLanguageTag("pt-PT")))
        assertEquals("Norte", zoneLabel(z, Locale.forLanguageTag("pt-BR")))
        assertEquals("North", zoneLabel(z, Locale.FRENCH))
        assertEquals("North", zoneLabel(z, Locale.ENGLISH))
    }

    @Test
    fun `the selection key is per place and a stale or unknown one means the whole country`() {
        val zs = listOf(zone("N", "North"), zone("S", "South"))
        assertSame(zs[0], selectedRegion("TH", regionSelectionKey("th", "N"), zs))
        assertNull(selectedRegion("RU", regionSelectionKey("TH", "N"), zs))
        assertNull(selectedRegion("TH", regionSelectionKey("TH", "THA-427"), zs))
        assertNull(selectedRegion("TH", null, zs))
    }

    @Test
    fun `choosing a zone swaps the numbers and leaves the rest of the block alone`() {
        val base = WeatherInfo(List(12) { 10.0 }, List(12) { 5 }, true, ZoneSet(500, 1000, listOf(zone("N", "North"), zone("S", "South"))))
        assertSame(base, weatherDataFor(base, null))
        val z = ClimateZone("N", "North", emptyMap(), List(12) { 30.5 }, List(12) { 99 }, emptyList())
        val w = weatherDataFor(base, z)
        assertEquals(List(12) { 30.5 }, w.tempC)
        assertEquals(List(12) { 99 }, w.precipMm)
        assertTrue(w.regionVaries)
        assertSame(base.zones, w.zones)
    }

    private fun z(id: String, rings: String = "[[0,0,100,0,100,100]]") =
        """{"id":"$id","name":"$id","names":{"de":"${id}de","fr":""},"t":[${(1..12).joinToString(",") { "250" }}],"p":[${(1..12).joinToString(",") { "50" }}],"rings":$rings}"""

    private fun doc(body: String, schema: Int = 2) = """{"schema":$schema,"countries":{$body}}"""

    @Test
    fun `a zone file parses with its box, names, values and outlines`() {
        val parsed = parseRegions(doc(""""aa":{"box":[600,1000],"zones":[${z("N")},${z("S")}]}"""))!!
        val set = parsed.getValue("AA")
        assertEquals(600, set.width)
        assertEquals(1000, set.height)
        assertEquals(listOf("N", "S"), set.zones.map { it.id })
        assertEquals(mapOf("de" to "Nde"), set.zones[0].names)
        assertEquals(25.0, set.zones[0].tempC[0], 0.0)
        assertEquals(50, set.zones[0].precipMm[11])
        assertEquals(1, set.zones[0].rings.size)
    }

    @Test
    fun `the old per-province file is refused, so a stale download falls back to the bundled zones`() {
        assertNull(parseRegions(doc(""""TH":{"regions":[]}""", schema = 1)))
        assertNull(parseRegions("""{"countries":{}}"""))
    }

    @Test
    fun `a bad zone, ring or country is dropped on its own and a country needs two zones`() {
        val badRing = z("E", rings = "[[0,0,100,0,100,2000],[0,0,5,5],[1,1,2,2,3,3]]")
        val text = doc(
            """"AA":{"box":[10,1000],"zones":[${z("N")},{"id":"S","name":"S","t":[1],"p":[1]},${z("E")},${z("N")}]},""" +
                """"BB":{"box":[10,1000],"zones":[${z("N")}]},""" +
                """"CC":{"box":[0,1000],"zones":[${z("N")},${z("S")}]},""" +
                """"DD":{"box":[10,1000],"zones":[${z("N")},$badRing]}""",
        )
        val parsed = parseRegions(text)!!
        assertEquals(listOf("AA", "DD"), parsed.keys.toList())
        assertEquals(listOf("N", "E"), parsed.getValue("AA").zones.map { it.id })
        assertEquals(1, parsed.getValue("DD").zones[1].rings.size)
        assertTrue(parsed.getValue("DD").zones[1].rings[0].size == 6)
    }

    @Test
    fun `garbage is null`() {
        assertNull(parseRegions("not json"))
        assertNull(parseRegions("""{"x":1}"""))
    }

    @Test
    fun `the map keeps the country's proportions with the longer side fixed`() {
        val (w, h) = mapSize(250, 1000)
        assertEquals(h.value / 4, w.value, 0.01f)
        val (w2, h2) = mapSize(1000, 500)
        assertEquals(w2.value / 2, h2.value, 0.01f)
    }

    @Test
    fun `the bundled file parses and every country has zones, a home row to default to, and a drawable outline`() {
        val all = parseRegions(File("src/main/assets/climate_regions.json").readText())
        assertNotNull(all)
        assertTrue("expected dozens of countries, got ${all!!.size}", all.size >= 50)
        val climate = parseClimate(File("src/main/assets/climate.json").readText())!!
        for ((code, set) in all) {
            assertTrue("$code has no country row to default to", code in climate.places)
            assertTrue("$code: ${set.zones.size} zones", set.zones.size in 2..4)
            for (z in set.zones) assertTrue("$code/${z.id} has no outline", z.rings.isNotEmpty())
        }
        for (code in listOf("TH", "VN", "US", "RU", "IN", "CL")) assertTrue("$code missing", code in all)
        assertEquals(listOf("N", "C", "S"), all.getValue("TH").zones.map { it.id })
    }
}
