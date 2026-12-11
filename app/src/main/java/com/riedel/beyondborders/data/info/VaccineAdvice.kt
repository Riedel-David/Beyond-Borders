package com.riedel.beyondborders.data.info

import com.riedel.beyondborders.settings.VaccineId
import java.text.Collator
import java.time.LocalDate
import java.util.Locale
import org.json.JSONObject

/**
 * One place's row of vaccines.json (UKHSA TravelHealthPro, tools/vaccines): ids per tier, the page the
 * tiers were read from, and whether the page says the advice differs by region. Ids only: the app's own
 * words describe them, and no id sits in two tiers (the highest wins).
 */
data class VaccinePlace(
    val required: List<VaccineId>,
    val most: List<VaccineId>,
    val some: List<VaccineId>,
    val url: String,
    val regional: Boolean,
)

data class VaccineData(val asOf: LocalDate, val places: Map<String, VaccinePlace>)

/** A place's advice together with the file's as-of, which is what the sheet and the Passport row both draw from. */
data class VaccineAdvice(val asOf: LocalDate, val place: VaccinePlace)

/** Red, orange, grey. Declaration order is the display order. */
enum class VaccineTier { REQUIRED, MOST, SOME }

/** One vaccine of a place as shown: its tier, and whether the user ticked it in Settings (then it is drawn green, in the same position). */
data class VaccineChip(val id: VaccineId, val tier: VaccineTier, val ticked: Boolean)

/** The summary line above the chips; counts only the certificate and most-travellers tiers, never the grey one. */
sealed interface VaccineSummary {
    data object AllTicked : VaccineSummary

    data class NotTicked(val count: Int) : VaccineSummary
}

/** Longest the file may be old before the whole section is hidden: vaccine advice that has aged out is worse than none. */
const val VACCINE_MAX_AGE_DAYS = 180L

private val vaccineByName: Map<String, VaccineId> = VaccineId.entries.associateBy { it.name }

private fun JSONObject.vaccineIds(key: String): List<VaccineId> {
    val arr = optJSONArray(key) ?: return emptyList()
    return (0 until arr.length()).mapNotNull { vaccineByName[arr.opt(it) as? String] }.distinct()
}

/**
 * Parses vaccines.json. A malformed file (no readable asOf, no places object) is null, a malformed place
 * (no https url with a host, nothing left after unknown ids are dropped) is dropped on its own, and an id
 * this build does not know (a later build's) is dropped rather than shown. Never throws.
 */
fun parseVaccineAdvice(text: String): VaccineData? = runCatching {
    val root = JSONObject(text)
    val asOf = LocalDate.parse(root.getString("asOf").take(10))
    val places = root.getJSONObject("places")
    val out = LinkedHashMap<String, VaccinePlace>()
    for (code in places.keys()) {
        runCatching {
            val row = places.getJSONObject(code)
            val url = row.getString("url").trim()
            val uri = java.net.URI(url)
            if (uri.scheme != "https" || uri.host.isNullOrBlank()) return@runCatching
            val req = row.vaccineIds("req")
            val most = row.vaccineIds("most").filter { it !in req }
            val some = row.vaccineIds("some").filter { it !in req && it !in most }
            if (req.isEmpty() && most.isEmpty() && some.isEmpty()) return@runCatching
            out[code.uppercase()] = VaccinePlace(req, most, some, url, row.optBoolean("regional", false))
        }
    }
    VaccineData(asOf, out)
}.getOrNull()

/**
 * The one rule both the country sheet and the Passport tab's expanded row use: the place's advice, or null
 * when the file does not list the place or is older than [VACCINE_MAX_AGE_DAYS].
 */
fun vaccineAdviceFor(code: String, data: CountryInfoData?, today: LocalDate): VaccineAdvice? {
    val v = data?.vaccines ?: return null
    if (v.asOf.isBefore(today.minusDays(VACCINE_MAX_AGE_DAYS))) return null
    return v.places[code.uppercase()]?.let { VaccineAdvice(v.asOf, it) }
}

/**
 * The chips in display order: certificate tier, then most travellers, then some, each alphabetical by the
 * localised label. A ticked vaccine keeps its tier's position; only its colour changes.
 */
fun vaccineChips(advice: VaccineAdvice, ticked: Set<VaccineId>, labelOf: (VaccineId) -> String, locale: Locale): List<VaccineChip> {
    val collator = Collator.getInstance(locale)
    fun tier(ids: List<VaccineId>, t: VaccineTier) =
        ids.sortedWith { a, b -> collator.compare(labelOf(a), labelOf(b)) }.map { VaccineChip(it, t, it in ticked) }
    return tier(advice.place.required, VaccineTier.REQUIRED) +
        tier(advice.place.most, VaccineTier.MOST) +
        tier(advice.place.some, VaccineTier.SOME)
}

/** Null when the place lists nothing in the two recommended tiers, so there is nothing to sum up. */
fun vaccineSummary(advice: VaccineAdvice, ticked: Set<VaccineId>): VaccineSummary? {
    val recommended = advice.place.required + advice.place.most
    if (recommended.isEmpty()) return null
    val missing = recommended.count { it !in ticked }
    return if (missing == 0) VaccineSummary.AllTicked else VaccineSummary.NotTicked(missing)
}

/**
 * The generic certificate line (yellow fever, polio and meningococcal examples) is shown unless yellow fever is
 * the only certificate vaccine: its own row already says exactly when the certificate applies.
 */
fun showsGenericCertificateHint(advice: VaccineAdvice): Boolean =
    advice.place.required.any { it != VaccineId.YELLOW_FEVER }
