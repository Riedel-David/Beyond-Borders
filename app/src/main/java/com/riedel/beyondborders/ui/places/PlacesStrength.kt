package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.ui.oldestVisaAsOf
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope

/** One candidate second passport and how many places it would newly open without a visa. */
internal data class SecondPassportGain(val passport: String, val extraVisaFree: Int)

/** One line of the full ranking; [rank] is a competition rank (equal scores share it). */
internal data class RankedPassport(val passport: String, val score: Int, val rank: Int)

/**
 * Where the primary passport stands among the passports on the device, from the visa files
 * alone. [rank] is a competition rank (1224): equal scores share a rank, and the next rank
 * skips, so nobody is placed below a passport they tie with.
 */
internal data class PassportStrength(
    val rank: Int,
    val ofTotal: Int,
    /** [strengthScore] of the primary passport. */
    val score: Int,
    /** Everybody including the primary, best first, ties by code. */
    val ranking: List<RankedPassport>,
    /** Every candidate that adds something, most first, ties by code. Excludes the primary and any held second passport. */
    val gains: List<SecondPassportGain>,
    /** The second passport the gains are on top of, if the user holds one. */
    val heldSecond: String?,
    /** The oldest as-of among every dataset read; "" when any of them is not a date. */
    val asOf: String,
)

/**
 * The score a passport is ranked by: places reachable without an embassy appointment, that is
 * [VisaRegistry.easyCount] (visa-free incl. the home place, eTA, visa on arrival). It is exactly
 * the sum of the Visa Lens legend's VISA_FREE, ETA and VISA_ON_ARRIVAL band counts for a single
 * passport, so the number here matches the one on the map. Territories are counted as the rows
 * the file has: a generic-tier passport has no row (no answer) for many territories, which
 * is why the card says "by this dataset" rather than claiming an official ranking.
 */
internal fun strengthScore(visa: VisaRegistry): Int = visa.easyCount

/**
 * How many places become visa-free if the holder of [primary] (and [held], a second passport
 * they already have) also held [other]: the places where [combineRequirements] (the same
 * "better answer wins" the map and the two-passport legend use) lands on a visa-free winner
 * although the base answer, [primary] combined with [held], is not visa-free there.
 */
internal fun secondPassportGain(primary: VisaRegistry, other: VisaRegistry, held: VisaRegistry? = null): Int =
    secondPassportGainRequirements(primary, other, held).size

/**
 * The places [secondPassportGain] counts, each as the answer [other] brings (the winning
 * requirement of the combination, so its category and stay are the second passport's).
 * The count and this list are one computation, so they cannot disagree.
 */
internal fun secondPassportGainRequirements(
    primary: VisaRegistry,
    other: VisaRegistry,
    held: VisaRegistry? = null,
): List<VisaRequirement> {
    val codes = LinkedHashSet<String>(primary.requirements.size + other.requirements.size)
    primary.requirements.mapTo(codes) { it.code }
    held?.requirements?.mapTo(codes) { it.code }
    other.requirements.mapTo(codes) { it.code }
    return codes.mapNotNull { code ->
        val base: VisaRequirement? = combineRequirements(primary[code], held?.get(code))?.winner
        if (base?.isVisaFree == true) null
        else combineRequirements(base, other[code])?.winner?.takeIf { it.isVisaFree }
    }
}

/**
 * Rank, full ranking and all second-passport gains of [primary] against [others]. A registry
 * for the primary's (or [held]'s) own code in [others] is ignored as a candidate; the primary
 * is counted once. [others] is consumed once, lazily, so a caller can stream registries from
 * disk without holding all 198 in memory; [scope] lets that stop promptly when cancelled.
 */
internal fun passportStrength(
    primary: VisaRegistry,
    others: Sequence<VisaRegistry>,
    held: VisaRegistry? = null,
    scope: CoroutineScope? = null,
): PassportStrength {
    val own = strengthScore(primary)
    val scores = mutableMapOf(primary.passport to own)
    val asOfs = mutableListOf(primary.asOf)
    held?.let { asOfs += it.asOf }
    val gains = mutableListOf<SecondPassportGain>()
    for (other in others) {
        scope?.ensureActive()
        if (other.passport == primary.passport) continue
        asOfs += other.asOf
        scores[other.passport] = strengthScore(other)
        if (other.passport == held?.passport) continue
        val gain = secondPassportGain(primary, other, held)
        if (gain > 0) gains += SecondPassportGain(other.passport, gain)
    }
    val sorted = scores.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
    val ranking = sorted.map { e -> RankedPassport(e.key, e.value, 1 + sorted.count { it.value > e.value }) }
    return PassportStrength(
        rank = 1 + sorted.count { it.value > own },
        ofTotal = sorted.size,
        score = own,
        ranking = ranking,
        gains = gains.sortedWith(compareByDescending<SecondPassportGain> { it.extraVisaFree }.thenBy { it.passport }),
        heldSecond = held?.passport,
        asOf = oldestVisaAsOf(asOfs),
    )
}
