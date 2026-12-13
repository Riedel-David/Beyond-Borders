package com.riedel.beyondborders.data.info

import org.json.JSONObject
import java.util.Locale

/** The bundled climate zones. Optional: the country row in climate.json is always the default. */
const val CLIMATE_REGIONS_FILE = "climate_regions.json"

/** The file shape this parser reads; the schema-1 file (one row per admin-1 province) is refused, not guessed at. */
internal const val CLIMATE_REGIONS_SCHEMA = 2

/** The mini map's coordinates run 0..[ZONE_BOX] on the longer side. */
internal const val ZONE_BOX = 1000

/**
 * One climate zone of a country: a few neighbouring provinces whose year looks alike, merged by the
 * pipeline. [names] holds the languages whose name differs from the English [name]; [rings] is the
 * zone's outline, each ring a flat x0,y0,x1,y1,... in the country's [ZoneSet] box (even-odd filled).
 */
data class ClimateZone(
    val id: String,
    val name: String,
    val names: Map<String, String>,
    val tempC: List<Double>,
    val precipMm: List<Int>,
    val rings: List<List<Int>>,
)

/** A country's zones in the order to show them, and the outline box (width and height, the longer one [ZONE_BOX]). */
data class ZoneSet(val width: Int, val height: Int, val zones: List<ClimateZone>)

/**
 * Parses climate_regions.json into zones per upper-case country code. A malformed file or an old
 * schema is null and a malformed country or zone is dropped on its own, so a bad row can never
 * take the picker (let alone the country bars) down with it. A country needs at least two zones.
 */
fun parseRegions(text: String): Map<String, ZoneSet>? = runCatching {
    val root = JSONObject(text)
    if (root.optInt("schema", 0) != CLIMATE_REGIONS_SCHEMA) return@runCatching null
    val countries = root.getJSONObject("countries")
    val out = LinkedHashMap<String, ZoneSet>()
    for (code in countries.keys()) {
        runCatching {
            val c = countries.getJSONObject(code)
            val box = c.getJSONArray("box")
            val w = box.getInt(0)
            val h = box.getInt(1)
            if (w !in 1..ZONE_BOX || h !in 1..ZONE_BOX) return@runCatching
            val arr = c.getJSONArray("zones")
            val list = ArrayList<ClimateZone>(arr.length())
            for (i in 0 until arr.length()) {
                runCatching {
                    val z = arr.getJSONObject(i)
                    val t = z.getJSONArray("t")
                    val p = z.getJSONArray("p")
                    if (t.length() != 12 || p.length() != 12) return@runCatching
                    val names = LinkedHashMap<String, String>()
                    z.optJSONObject("names")?.let { n ->
                        for (k in n.keys()) n.optString(k).takeIf { it.isNotBlank() }?.let { names[k] = it }
                    }
                    list += ClimateZone(
                        id = z.getString("id").takeIf { it.isNotBlank() } ?: return@runCatching,
                        name = z.getString("name"),
                        names = names,
                        tempC = List(12) { t.getInt(it) / 10.0 },
                        precipMm = List(12) { Math.round(p.getDouble(it)).toInt() },
                        rings = parseRings(z.optJSONArray("rings")),
                    )
                }
            }
            // A duplicated id would be one chip key twice; the first wins.
            val unique = list.distinctBy { it.id }
            if (unique.size >= 2) out[code.uppercase()] = ZoneSet(w, h, unique)
        }
    }
    out
}.getOrNull()

/** Rings with an even count of at least three points, every coordinate inside the box; any other ring is skipped. */
private fun parseRings(arr: org.json.JSONArray?): List<List<Int>> {
    if (arr == null) return emptyList()
    val out = ArrayList<List<Int>>(arr.length())
    for (i in 0 until arr.length()) {
        val r = arr.optJSONArray(i) ?: continue
        if (r.length() < 6 || r.length() % 2 != 0) continue
        val pts = List(r.length()) { r.optInt(it, -1) }
        if (pts.all { it in 0..ZONE_BOX }) out += pts
    }
    return out
}

/** The zone's name in [locale]'s language where the file has one (pt-PT and pt-BR both read "pt"), else the English name. */
internal fun zoneLabel(zone: ClimateZone, locale: Locale): String =
    zone.names[locale.language]?.takeIf { it.isNotBlank() } ?: zone.name

/** The selection is stored as "CC/id" so a value left over from another place can never resolve in this one. */
internal fun regionSelectionKey(code: String, id: String): String = "${code.uppercase()}/$id"

/** The chosen zone, or null (whole country) when nothing is chosen, the key is another place's, or the id is gone. */
internal fun selectedRegion(code: String, key: String?, zones: List<ClimateZone>): ClimateZone? {
    if (key == null) return null
    val prefix = code.uppercase() + "/"
    if (!key.startsWith(prefix)) return null
    val id = key.removePrefix(prefix)
    return zones.firstOrNull { it.id == id }
}
