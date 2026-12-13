package com.riedel.beyondborders.data.info

import android.content.Context
import com.riedel.beyondborders.data.info.update.DatasetEnv
import com.riedel.beyondborders.data.info.update.FileDatasetStore
import com.riedel.beyondborders.data.info.update.StoredDataset
import com.riedel.beyondborders.data.info.update.chooseStored
import com.riedel.beyondborders.data.info.update.datasetSpec
import com.riedel.beyondborders.data.info.update.defaultDatasetEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One place's monthly climate, January to December. Temperatures are degrees Celsius, rainfall millimetres per month. */
data class ClimateEntry(val tempC: List<Double>, val precipMm: List<Int>, val regionVaries: Boolean)

data class ClimateData(val places: Map<String, ClimateEntry>)

/** A fact with the as-of the build stamped on it: a date, or a release name such as "49.0.0" for versioned sources. */
data class Fact<T>(val value: T, val asOf: String)

data class FactLanguages(val official: List<String>, val regional: List<String>)

/** [monthDay] is "MM-DD"; [name] is stored in the language [FactHolidays.lang]. */
data class Holiday(val monthDay: String, val name: String)

data class FactHolidays(val lang: String, val years: Map<Int, List<Holiday>>)

/**
 * What a source may say a number is for. Closed on purpose: the build whitelists the same three, and an id
 * this app does not know (a later build's) is dropped rather than shown. Declared in display order.
 */
enum class EmergencyRole(val id: String) {
    POLICE("police"), FIRE("fire"), AMBULANCE("ambulance");

    companion object {
        fun fromId(id: Any?): EmergencyRole? = entries.firstOrNull { it.id == id }
    }
}

data class PlaceFacts(
    val emergency: Fact<List<String>>? = null,
    /** Roles per number in [emergency], only for numbers the source labels; absent means shown bare. */
    val emergencyRoles: Map<String, List<EmergencyRole>> = emptyMap(),
    val plugs: Fact<List<String>>? = null,
    val currencies: Fact<List<String>>? = null,
    val timezones: Fact<List<String>>? = null,
    val driving: Fact<String>? = null,
    val callingCodes: Fact<List<String>>? = null,
    val languages: Fact<FactLanguages>? = null,
    val holidays: Fact<FactHolidays>? = null,
)

data class FactsData(val generatedAt: String, val holidayYears: List<Int>, val places: Map<String, PlaceFacts>)

/** One place's official application link: [url] is https, [host] is read from it, [checkedAt] is the day the build last saw it answer. */
data class EntryLink(
    val url: String,
    val host: String,
    val checkedAt: java.time.LocalDate,
)

/** How a destination counts its passport-validity rule: from the day of arrival or of departure. */
enum class ValidityFrom { ARRIVAL, DEPARTURE }

/** The destination's own passport-validity rule: [n] months or days, counted [from] arrival or departure. */
data class PassportValidity(val n: Int, val inDays: Boolean, val from: ValidityFrom)

/** What the bundled files held; each part is null when its file is missing or unreadable. */
data class CountryInfoData(
    val climate: ClimateData?,
    val facts: FactsData?,
    val entry: Map<String, EntryLink>? = null,
    /** Per-place passport-validity rules from entry.json; most places have one without having a portal link. */
    val entryValidity: Map<String, PassportValidity>? = null,
    val vaccines: VaccineData? = null,
    val regions: Map<String, ZoneSet>? = null,
)

private fun JSONArray.strings(): List<String>? {
    val out = ArrayList<String>(length())
    for (i in 0 until length()) out += (opt(i) as? String)?.takeIf { it.isNotBlank() } ?: return null
    return out
}

/**
 * Parses climate.json. A malformed file is null ("no climate anywhere"), and a malformed place is
 * dropped on its own, so one bad row never costs the others. A row needs twelve numbers of each kind.
 */
fun parseClimate(text: String): ClimateData? = runCatching {
    val places = JSONObject(text).getJSONObject("places")
    val out = LinkedHashMap<String, ClimateEntry>()
    for (code in places.keys()) {
        runCatching {
            val row = places.getJSONObject(code)
            val t = row.getJSONArray("t")
            val p = row.getJSONArray("p")
            if (t.length() != 12 || p.length() != 12) return@runCatching
            // Tenths of a degree in the file.
            val temps = List(12) { t.getDouble(it) / 10.0 }
            val rain = List(12) { Math.round(p.getDouble(it)).toInt() }
            out[code.uppercase()] = ClimateEntry(temps, rain, row.optBoolean("regionVaries", false))
        }
    }
    ClimateData(out)
}.getOrNull()

private fun JSONObject.fact(key: String): JSONObject? =
    optJSONObject(key)?.takeIf { it.has("v") && it.optString("a").isNotBlank() }

private fun <T : Any> JSONObject.field(key: String, read: (Any) -> T?): Fact<T>? = runCatching {
    val f = fact(key) ?: return null
    read(f.get("v"))?.let { Fact(it, f.getString("a")) }
}.getOrNull()

private fun readHolidays(v: Any): FactHolidays? {
    val o = v as? JSONObject ?: return null
    val yearsObj = o.optJSONObject("years") ?: return null
    val years = LinkedHashMap<Int, List<Holiday>>()
    for (y in yearsObj.keys()) {
        val year = y.toIntOrNull() ?: continue
        val rows = yearsObj.optJSONArray(y) ?: continue
        val days = ArrayList<Holiday>()
        for (i in 0 until rows.length()) {
            val pair = rows.optJSONArray(i) ?: continue
            val md = pair.optString(0)
            val name = pair.optString(1)
            if (md.isNotBlank() && name.isNotBlank()) days += Holiday(md, name)
        }
        years[year] = days
    }
    return FactHolidays(o.optString("lang"), years)
}

/**
 * The `roles` member of an emergency field: {number: [role ids]}. Defensive in every direction: anything that is
 * not that shape yields no roles at all, a number the list does not contain is dropped (a label never outlives
 * its number), unknown role ids are dropped, and a number left with no role stays bare. Never throws.
 */
internal fun readEmergencyRoles(roles: Any?, numbers: List<String>): Map<String, List<EmergencyRole>> {
    val o = roles as? JSONObject ?: return emptyMap()
    val out = LinkedHashMap<String, List<EmergencyRole>>()
    for (n in numbers) {
        val arr = runCatching { o.optJSONArray(n) }.getOrNull() ?: continue
        val found = (0 until arr.length()).mapNotNull { EmergencyRole.fromId(arr.opt(it)) }.distinct().sorted()
        if (found.isNotEmpty()) out[n] = found
    }
    return out
}

/** Parses facts.json with the same tolerance as [parseClimate]: a bad field is simply absent. */
fun parseFacts(text: String): FactsData? = runCatching {
    val root = JSONObject(text)
    val places = root.getJSONObject("places")
    val years = root.optJSONArray("holidayYears")
    val holidayYears = if (years == null) emptyList() else List(years.length()) { years.optInt(it, -1) }.filter { it > 0 }
    val out = LinkedHashMap<String, PlaceFacts>()
    for (code in places.keys()) {
        runCatching {
            val p = places.getJSONObject(code)
            out[code.uppercase()] = PlaceFacts(
                emergency = p.field("emergency") { (it as? JSONArray)?.strings()?.takeIf(List<String>::isNotEmpty) },
                emergencyRoles = runCatching {
                    val f = p.fact("emergency")
                    readEmergencyRoles(f?.opt("roles"), (f?.opt("v") as? JSONArray)?.strings().orEmpty())
                }.getOrDefault(emptyMap()),
                plugs = p.field("plugs") { (it as? JSONArray)?.strings()?.takeIf(List<String>::isNotEmpty) },
                currencies = p.field("currencies") { (it as? JSONArray)?.strings()?.takeIf(List<String>::isNotEmpty) },
                // The file's key is "timezones".
                timezones = p.field("timezones") { (it as? JSONArray)?.strings()?.takeIf(List<String>::isNotEmpty) },
                driving = p.field("driving") { (it as? String)?.takeIf { s -> s == "left" || s == "right" } },
                callingCodes = p.field("callingCodes") { (it as? JSONArray)?.strings()?.takeIf(List<String>::isNotEmpty) },
                languages = p.field("languages") { v ->
                    val o = v as? JSONObject ?: return@field null
                    val official = o.optJSONArray("official")?.strings().orEmpty()
                    if (official.isEmpty()) null else FactLanguages(official, o.optJSONArray("regional")?.strings().orEmpty())
                },
                holidays = p.field("holidays", ::readHolidays),
            )
        }
    }
    FactsData(root.optString("generatedAt"), holidayYears, out)
}.getOrNull()

/**
 * One place's `validity` object: `n` (a positive count), `u` ("m" months, "d" days) and `f` ("a" from
 * arrival, "l" from departure). Anything missing or unknown is null rather than a guess, and extra
 * keys are ignored, so a newer file never breaks an older app.
 */
internal fun readValidity(o: JSONObject?): PassportValidity? {
    o ?: return null
    val n = (o.opt("n") as? Number)?.toInt()?.takeIf { it in 1..1200 } ?: return null
    val inDays = when (o.optString("u")) { "m" -> false; "d" -> true; else -> return null }
    val from = when (o.optString("f")) { "a" -> ValidityFrom.ARRIVAL; "l" -> ValidityFrom.DEPARTURE; else -> return null }
    return PassportValidity(n, inDays, from)
}

/**
 * Parses entry.json. A malformed file is null, and a malformed place (no https url, no host in it,
 * an unreadable checkedAt) is dropped on its own. The host shown is read from the url itself, never
 * from the file's own host field, so what people see is where the link really goes.
 */
fun parseEntry(text: String): Map<String, EntryLink>? = runCatching {
    val places = JSONObject(text).getJSONObject("places")
    val out = LinkedHashMap<String, EntryLink>()
    for (code in places.keys()) {
        runCatching {
            val row = places.getJSONObject(code)
            val url = row.getString("url").trim()
            val uri = java.net.URI(url)
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return@runCatching
            if (uri.scheme != "https") return@runCatching
            out[code.uppercase()] = EntryLink(
                url, host, java.time.LocalDate.parse(row.getString("checkedAt").take(10)),
            )
        }
    }
    out
}.getOrNull()

/**
 * The validity rules in entry.json, read independently of the portal link: a place can carry a rule
 * without a url (the file has far more of those), so [parseEntry], which drops a row with no https
 * url, cannot be the reader. A malformed file is null; a malformed rule drops only its own place.
 */
fun parseEntryValidity(text: String): Map<String, PassportValidity>? = runCatching {
    val places = JSONObject(text).getJSONObject("places")
    val out = LinkedHashMap<String, PassportValidity>()
    for (code in places.keys()) {
        val rule = runCatching { readValidity(places.getJSONObject(code).optJSONObject("validity")) }.getOrNull()
        if (rule != null) out[code.uppercase()] = rule
    }
    out
}.getOrNull()

/**
 * Reads the data files once and keeps the result for the process. A missing or unparsable
 * file leaves its half null, which the sheet reads as "no such sections", never as an error.
 *
 * Each file comes from the bundled asset unless a downloaded copy passes [chooseStored] and parses; any
 * failure on that path (a thrown exception included) silently means the bundled text.
 */
class CountryInfoRepository internal constructor(
    private val read: (String) -> String?,
    private val readStored: (String) -> StoredDataset?,
    private val env: () -> DatasetEnv,
) {
    constructor(read: (String) -> String?) : this(read, { null }, ::defaultDatasetEnv)

    @Volatile
    private var cache: CountryInfoData? = null

    // Bumped by invalidate(): a load that started before it must not put its (older) result back.
    @Volatile
    private var generation = 0

    /** The data if [current] has already finished, else null; never touches the disk. */
    fun cached(): CountryInfoData? = cache

    /** Drops the parsed copies so the next [current] re-reads, picking up a finished download. */
    fun invalidate() {
        generation++
        cache = null
    }

    suspend fun current(): CountryInfoData = cache ?: withContext(Dispatchers.IO) {
        val started = generation
        val loaded = CountryInfoData(
            climate = load("climate", CLIMATE_FILE, ::parseClimate),
            facts = load("facts", FACTS_FILE, ::parseFacts),
            entry = load("entry", ENTRY_FILE, ::parseEntry),
            entryValidity = load("entry", ENTRY_FILE, ::parseEntryValidity),
            vaccines = load("vaccines", VACCINES_FILE, ::parseVaccineAdvice),
            regions = load("climate_regions", CLIMATE_REGIONS_FILE, ::parseRegions),
        )
        if (generation == started) cache = loaded
        loaded
    }

    private fun <T : Any> load(id: String, asset: String, parse: (String) -> T?): T? {
        val spec = datasetSpec(id)
        if (spec != null) {
            val fromStored = runCatching {
                val stored = readStored(id)
                if (chooseStored(spec, stored, env())) parse(stored!!.text) else null
            }.getOrNull()
            if (fromStored != null) return fromStored
        }
        return runCatching { read(asset)?.let(parse) }.getOrNull()
    }

    companion object {
        const val CLIMATE_FILE = "climate.json"
        const val FACTS_FILE = "facts.json"
        const val ENTRY_FILE = "entry.json"
        const val VACCINES_FILE = "vaccines.json"

        @Volatile
        private var shared: CountryInfoRepository? = null

        /** One repository per process, so the files are parsed once however many times the sheet opens. */
        fun shared(context: Context): CountryInfoRepository = shared ?: synchronized(this) {
            shared ?: run {
                val app = context.applicationContext
                val store = FileDatasetStore.forContext(app)
                CountryInfoRepository(
                    read = { name -> runCatching { app.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull() },
                    readStored = store::read,
                    env = ::defaultDatasetEnv,
                )
            }.also { shared = it }
        }
    }
}
