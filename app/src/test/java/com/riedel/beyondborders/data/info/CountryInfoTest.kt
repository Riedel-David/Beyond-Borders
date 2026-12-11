package com.riedel.beyondborders.data.info

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CountryInfoTest {
    private val climateRow = """{"p":[1,2,3,4,5,6,7,8,9,10,11,12],"t":[-15,0,10,20,30,40,50,60,70,80,90,100],"regionVaries":true}"""

    @Test
    fun `climate rows are read with tenths of a degree turned into degrees`() {
        val c = parseClimate("""{"places":{"ao":$climateRow}}""")!!
        val e = c.places["AO"]!!
        assertEquals(-1.5, e.tempC[0], 0.0)
        assertEquals(10.0, e.tempC[11], 0.0)
        assertEquals(12, e.precipMm[11])
        assertTrue(e.regionVaries)
    }

    @Test
    fun `a climate row without twelve months is dropped and the others survive`() {
        val c = parseClimate("""{"places":{"XX":{"p":[1],"t":[1]},"AO":$climateRow}}""")!!
        assertEquals(setOf("AO"), c.places.keys)
    }

    @Test
    fun `malformed climate or facts text is null rather than a crash`() {
        assertNull(parseClimate("not json"))
        assertNull(parseClimate("""{"nope":1}"""))
        assertNull(parseFacts(""))
        assertNull(parseFacts("""{"places":[]}"""))
    }

    @Test
    fun `facts keep what is valid in a place and drop what is not`() {
        val f = parseFacts(
            """{"generatedAt":"2026-12-11T00:00:00Z","holidayYears":[2026,2027],"places":{"AD":{
              "emergency":{"a":"2026-12-11","s":"wd","v":["112"]},
              "driving":{"a":"2026-12-11","s":"wd","v":"sideways"},
              "plugs":{"a":"2026-12-11","s":"wd","v":[]},
              "currencies":{"a":"49.0.0","s":"cldr","v":["EUR"]},
              "timezones":{"a":"2026f","s":"tz","v":["Europe/Andorra"]},
              "languages":{"a":"49.0.0","s":"cldr","v":{"official":["ca"],"regional":[]}},
              "holidays":{"a":"0.110","s":"hol","v":{"lang":"en_US","years":{"2026":[["01-01","New Year's Day"]],"x":[]}}}
            }}}""",
        )!!
        val p = f.places["AD"]!!
        assertEquals(listOf("112"), p.emergency!!.value)
        assertNull("an unknown driving side is absent", p.driving)
        assertNull("an empty list is absent", p.plugs)
        assertEquals(listOf("Europe/Andorra"), p.timezones!!.value)
        assertEquals(listOf("ca"), p.languages!!.value.official)
        assertEquals("New Year's Day", p.holidays!!.value.years[2026]!![0].name)
        assertEquals(listOf(2026, 2027), f.holidayYears)
    }

    private fun rolesOf(emergency: String) =
        parseFacts("""{"places":{"CH":{"emergency":$emergency}}}""")!!.places["CH"]!!.emergencyRoles

    @Test
    fun `roles are read per number in file order of the roles and unknown ids are dropped`() {
        val r = rolesOf("""{"a":"2026-12-11","v":["112","117","118"],"roles":{"117":["police"],"118":["ambulance","fire","laser"]}}""")
        assertEquals(mapOf("117" to listOf(EmergencyRole.POLICE), "118" to listOf(EmergencyRole.FIRE, EmergencyRole.AMBULANCE)), r)
    }

    @Test
    fun `a file without roles is the old shape and has no roles`() {
        assertTrue(rolesOf("""{"a":"2026-12-11","v":["112"]}""").isEmpty())
    }

    @Test
    fun `a role for a number the list does not hold or with only unknown ids is dropped`() {
        val r = rolesOf("""{"a":"2026-12-11","v":["112","117"],"roles":{"999":["police"],"117":["laser"],"112":[]}}""")
        assertTrue(r.isEmpty())
    }

    @Test
    fun `malformed roles never crash and leave the numbers shown`() {
        for (bad in listOf("[]", "\"x\"", "7", "null", """{"117":"police"}""", """{"117":[1,null,{}]}""", """{"117":{"a":1}}""")) {
            val f = parseFacts("""{"places":{"CH":{"emergency":{"a":"2026-12-11","v":["112","117"],"roles":$bad}}}}""")!!.places["CH"]!!
            assertEquals(listOf("112", "117"), f.emergency!!.value)
            assertTrue(bad, f.emergencyRoles.isEmpty())
        }
    }

    @Test
    fun `a field without an as-of is dropped`() {
        val f = parseFacts("""{"places":{"AD":{"emergency":{"v":["112"]}}}}""")!!
        assertNull(f.places["AD"]!!.emergency)
    }

    @Test
    fun `the bundled assets parse and cover a known place`() {
        val assets = File("src/main/assets")
        val c = parseClimate(File(assets, "climate.json").readText())
        val f = parseFacts(File(assets, "facts.json").readText())
        assertNotNull(c)
        assertNotNull(f)
        assertTrue("DE" in c!!.places)
        assertFalse(f!!.places["DE"]!!.emergency!!.value.isEmpty())
        assertEquals(listOf(EmergencyRole.POLICE), f.places["DE"]!!.emergencyRoles["110"])
        assertNull("an unqualified number stays bare", f.places["DE"]!!.emergencyRoles["112"])
        assertTrue(f.holidayYears.isNotEmpty())
    }

    @Test
    fun `the repository tolerates missing files`() {
        val repo = CountryInfoRepository { null }
        val data = kotlinx.coroutines.runBlocking { repo.current() }
        assertNull(data.climate)
        assertNull(data.facts)
        assertEquals(data, repo.cached())
    }
}
