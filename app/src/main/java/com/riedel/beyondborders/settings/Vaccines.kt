package com.riedel.beyondborders.settings

/**
 * The closed list of vaccines the user can tick off in Settings. A fixed enum on
 * purpose: no free text means nothing the user types can end up stored, and the app
 * claims nothing about which vaccine any country needs: the country sheet's own advice
 * comes from a bundled file and only reads this list to colour what is ticked. Declaration order is the display order: the
 * usual travel vaccines first, then routine and seasonal ones.
 *
 * Persisted by [name], so a constant must never be renamed; one that disappears is
 * simply ignored on read by [parseVaccines].
 */
enum class VaccineId {
    HEPATITIS_A,
    HEPATITIS_B,
    TYPHOID,
    YELLOW_FEVER,
    RABIES,
    JAPANESE_ENCEPHALITIS,
    TICK_BORNE_ENCEPHALITIS,
    MENINGOCOCCAL,
    CHOLERA,
    DENGUE,
    CHIKUNGUNYA,
    POLIO,
    TUBERCULOSIS,
    MMR,
    TETANUS_DIPHTHERIA_PERTUSSIS,
    COVID_19,
    INFLUENZA,
}

/** Stored names to ids, dropping anything this build does not know (e.g. after a downgrade). */
internal fun parseVaccines(raw: Collection<String>?): Set<VaccineId> {
    if (raw == null) return emptySet()
    val known = VaccineId.entries.associateBy { it.name }
    return raw.mapNotNullTo(LinkedHashSet()) { known[it] }
}

internal fun encodeVaccines(held: Set<VaccineId>): Set<String> = held.mapTo(LinkedHashSet()) { it.name }

/** [held] with [id] set to [on]; the same instance of meaning, never mutating the argument. */
internal fun withVaccine(held: Set<VaccineId>, id: VaccineId, on: Boolean): Set<VaccineId> =
    if (on) held + id else held - id

/** The held vaccines in display order, for a sheet that lists them. */
fun heldVaccinesInOrder(held: Set<VaccineId>): List<VaccineId> = VaccineId.entries.filter { it in held }
