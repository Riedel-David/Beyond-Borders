package com.riedel.beyondborders.data.info

import org.json.JSONObject
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** The bundled sub-national climate. Optional: the country row in climate.json is always the default. */
const val CLIMATE_REGIONS_FILE = "climate_regions.json"

/**
 * One admin-1 region's monthly climate. [names] holds only the languages whose name differs from
 * the English [name]; [nearest] means no grid cell fell inside it and the value is the nearest cell's.
 */
data class ClimateRegion(
    val id: String,
    val name: String,
    val names: Map<String, String>,
    val tempC: List<Double>,
    val precipMm: List<Int>,
    val nearest: Boolean,
)

/**
 * Parses climate_regions.json into regions per upper-case country code. A malformed file is null
 * and a malformed country or region is dropped on its own, so a bad row can never take the
 * picker (let alone the country bars) down with it.
 */
fun parseRegions(text: String): Map<String, List<ClimateRegion>>? = runCatching {
    val countries = JSONObject(text).getJSONObject("countries")
    val out = LinkedHashMap<String, List<ClimateRegion>>()
    for (code in countries.keys()) {
        runCatching {
            val arr = countries.getJSONObject(code).getJSONArray("regions")
            val list = ArrayList<ClimateRegion>(arr.length())
            for (i in 0 until arr.length()) {
                runCatching {
                    val r = arr.getJSONObject(i)
                    val t = r.getJSONArray("t")
                    val p = r.getJSONArray("p")
                    if (t.length() != 12 || p.length() != 12) return@runCatching
                    val names = LinkedHashMap<String, String>()
                    r.optJSONObject("names")?.let { n ->
                        for (k in n.keys()) n.optString(k).takeIf { it.isNotBlank() }?.let { names[k] = it }
                    }
                    val flags = r.optJSONArray("flags")
                    val nearest = flags != null && (0 until flags.length()).any { flags.optString(it) == "nearest" }
                    list += ClimateRegion(
                        id = r.getString("id").takeIf { it.isNotBlank() } ?: return@runCatching,
                        name = r.getString("name"),
                        names = names,
                        tempC = List(12) { t.getInt(it) / 10.0 },
                        precipMm = List(12) { Math.round(p.getDouble(it)).toInt() },
                        nearest = nearest,
                    )
                }
            }
            // A duplicated id would be one key twice in the dropdown; the first wins.
            val unique = list.distinctBy { it.id }
            if (unique.isNotEmpty()) out[code.uppercase()] = unique
        }
    }
    out
}.getOrNull()

/** The region's name in [locale]'s language where the file has one (pt-PT and pt-BR both read "pt"), else the English name. */
internal fun regionLabel(region: ClimateRegion, locale: Locale): String =
    region.names[locale.language]?.takeIf { it.isNotBlank() } ?: region.name

/** One dropdown row. [secondary] is only set when another region in the same country shows the same name. */
internal data class RegionRow(val id: String, val label: String, val secondary: String?, val english: String)

/** Rows sorted for [locale] with the collator, ties broken by id so the order is stable; duplicate names get the id's suffix. */
internal fun regionRows(regions: List<ClimateRegion>, locale: Locale): List<RegionRow> {
    val collator = Collator.getInstance(locale)
    val labelled = regions.map { it to regionLabel(it, locale) }
    val dupes = labelled.groupingBy { foldForSearch(it.second) }.eachCount().filterValues { it > 1 }.keys
    return labelled
        .sortedWith(compareBy<Pair<ClimateRegion, String>, String>(collator) { it.second }.thenBy { it.first.id })
        .map { (r, label) ->
            RegionRow(r.id, label, if (foldForSearch(label) in dupes) r.id.substringAfter('-') else null, r.name)
        }
}

/** Lower-cases and strips diacritics (NFD, then combining marks), plus the few letters NFD does not decompose. */
internal fun foldForSearch(s: String): String {
    val d = Normalizer.normalize(s.trim(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    return d.lowercase(Locale.ROOT)
        .replace("ß", "ss").replace("ø", "o").replace("đ", "d").replace("ł", "l").replace("ı", "i").replace("æ", "ae")
}

/** Rows whose shown or English name contains [query] (case and diacritics folded); a blank query keeps everything. */
internal fun filterRegionRows(rows: List<RegionRow>, query: String): List<RegionRow> {
    val q = foldForSearch(query)
    if (q.isEmpty()) return rows
    return rows.filter { foldForSearch(it.label).contains(q) || foldForSearch(it.english).contains(q) }
}

/** The selection is stored as "CC/id" so a value left over from another place can never resolve in this one. */
internal fun regionSelectionKey(code: String, id: String): String = "${code.uppercase()}/$id"

/** The chosen region, or null (whole country) when nothing is chosen, the key is another place's, or the id is gone. */
internal fun selectedRegion(code: String, key: String?, regions: List<ClimateRegion>): ClimateRegion? {
    if (key == null) return null
    val prefix = code.uppercase() + "/"
    if (!key.startsWith(prefix)) return null
    val id = key.removePrefix(prefix)
    return regions.firstOrNull { it.id == id }
}
