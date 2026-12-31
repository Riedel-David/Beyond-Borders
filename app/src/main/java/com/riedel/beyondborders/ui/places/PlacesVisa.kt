package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.data.place.INFORMAL_REGIONS
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.place.foldForSearch
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.data.visa.VisaCategory
import com.riedel.beyondborders.data.visa.VisaConfidence
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.data.visa.band
import com.riedel.beyondborders.ui.oldestVisaAsOf
import com.riedel.beyondborders.ui.theme.RegionSlots
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull

/**
 * Bucket every requirement into its map band.
 *
 * Returns an empty map when the lens is off or the asset failed to load, which the
 * map reads as "paint nothing" — so a missing visa.json costs the lens and nothing
 * else. When two passports are configured, uses the combined (less restrictive)
 * requirement.
 */
internal fun bandCodes(
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    lens: Boolean,
): Map<VisaBand, Set<String>> {
    if (visa == null || !lens) return emptyMap()

    // All codes that at least one registry covers
    val allCodes = (visa.requirements.map { it.code } + (secondVisa?.requirements?.map { it.code } ?: emptyList())).toSet()

    return allCodes
        .mapNotNull { code ->
            val combined = combineRequirements(visa[code], secondVisa?.get(code))
            combined?.let { code to it.winner.category.band }
        }
        .groupBy({ it.second }, { it.first })
        .mapValues { (_, codes) -> codes.toSet() }
}

/** The better answer per place across both passports, as the list and the map show it. */
private fun combinedWinners(visa: VisaRegistry?, secondVisa: VisaRegistry?): List<VisaRequirement> {
    if (visa == null) return emptyList()
    val codes = visa.requirements.map { it.code } + (secondVisa?.requirements?.map { it.code } ?: emptyList())
    return codes.toSet().mapNotNull { combineRequirements(visa[it], secondVisa?.get(it))?.winner }
}

/** How many places have each category once the two passports are combined. */
internal fun combinedCategoryCounts(
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
): Map<VisaCategory, Int> =
    combinedWinners(visa, secondVisa).groupingBy { it.category }.eachCount()

/** The headline numbers of the combined result: places answered, visa-free, and easy. */
internal data class CombinedTotals(val answered: Int, val visaFree: Int, val easy: Int)

internal fun combinedTotals(visa: VisaRegistry?, secondVisa: VisaRegistry?): CombinedTotals {
    val winners = combinedWinners(visa, secondVisa)
    return CombinedTotals(winners.size, winners.count { it.isVisaFree }, winners.count { it.isEasy })
}

/**
 * How many places the map paints in each band, from the same combined result as
 * [bandCodes]. The legends and the summary bar read this rather than one registry's
 * own counts, so with two passports a band the map draws always has a legend entry
 * and the numbers add up to what is painted.
 */
internal fun combinedBandCounts(
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
): Map<VisaBand, Int> =
    bandCodes(visa, secondVisa, lens = true).mapValues { it.value.size }

/**
 * Every place this passport's [VisaRegistry] has no requirement for at all.
 *
 * DE's dataset covers all 252 places, so this is always empty for it; every other
 * passport is generic-tier and only has real answers where a specific programme
 * rule applies. Returns empty when the lens is
 * off or the asset failed to load, the same as [bandCodes]. When two passports are
 * configured, this becomes places where neither passport has an answer — the
 * complement of the union of the two covered sets.
 */
internal fun noDataCodes(
    places: List<Place>,
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    lens: Boolean,
): Set<String> {
    if (visa == null || !lens) return emptySet()
    return places.mapNotNullTo(mutableSetOf()) { it.code.takeUnless { code -> hasVisaAnswer(code, visa, secondVisa) } }
}

/** Whether at least one passport has an answer for [code]: the union that [noDataCodes] and the map card share. */
internal fun hasVisaAnswer(code: String, visa: VisaRegistry?, secondVisa: VisaRegistry?): Boolean =
    visa?.get(code) != null || secondVisa?.get(code) != null

/** The honest-gap case for one place, for surfaces that must not depend on the lens: a registry is loaded and neither passport answers. */
internal fun lacksVisaAnswer(code: String, visa: VisaRegistry?, secondVisa: VisaRegistry?): Boolean =
    visa != null && !hasVisaAnswer(code, visa, secondVisa)

/** A region or named grouping as the region view draws it. */
internal data class RegionGroup(val name: String, val slot: Int, val codes: Set<String>)

/**
 * The groups of [mode], in the order that decides which one a place belongs to on screen.
 *
 * Informal groupings overlap (Scandinavia sits inside the Nordics), but a place can
 * only be painted once. The grouping listed first in [INFORMAL_REGIONS] claims it,
 * so Norway, Sweden and Denmark show as Scandinavia and the Nordics layer keeps
 * only Finland and Iceland. A tap resolves in the same order, so the card names the
 * group whose colour was tapped. The order is the list's, not the stats' (those are
 * re-sorted by progress), so a place does not change colour as you travel.
 */
internal fun regionGroups(mode: RegionMode, stats: TravelStats): List<RegionGroup> = when (mode) {
    RegionMode.OFF -> emptyList()
    RegionMode.OFFICIAL -> stats.regions.map { RegionGroup(it.region, RegionSlots.forOfficial(it.region), it.codes) }
    RegionMode.INFORMAL -> stats.informalRegions
        .sortedBy { s -> INFORMAL_REGIONS.indexOfFirst { it.name == s.name }.let { if (it < 0) Int.MAX_VALUE else it } }
        .map { RegionGroup(it.name, RegionSlots.forInformal(it.name), it.codes) }
}

/**
 * Sorts every place of the region view into its layer: its group's hue slot
 * ([RegionSlots]), and whether it has been travelled.
 *
 * A travelled place that no group claims goes to [RegionSlots.UNGROUPED]; one not yet
 * travelled stays plain land. That includes places the counting setting leaves out.
 *
 * Returns an empty map when the mode is off, which the map reads the same way it
 * reads an empty visa-band map: paint nothing.
 */
internal fun regionBandCodes(
    mode: RegionMode,
    stats: TravelStats,
    statuses: Map<String, PlaceStatus>,
): Map<RegionStyleKey, Set<String>> {
    val result = mutableMapOf<RegionStyleKey, MutableSet<String>>()
    val claimed = mutableSetOf<String>()
    regionGroups(mode, stats).forEach { group ->
        group.codes.filter { claimed.add(it) }.forEach { code ->
            val band = if (statuses[code]?.isBeen == true) RegionBand.BEEN else RegionBand.NOT_YET
            result.getOrPut(RegionStyleKey(group.slot, band)) { mutableSetOf() }.add(code)
        }
    }
    if (mode != RegionMode.OFF) {
        val ungrouped = statuses.filterValues { it.isBeen }.keys - claimed
        if (ungrouped.isNotEmpty()) {
            result[RegionStyleKey(RegionSlots.UNGROUPED, RegionBand.BEEN)] = ungrouped.toMutableSet()
        }
    }
    return result
}

/** What the region card shows for the group [tapped] belongs to. */
internal data class RegionContent(
    val name: String,
    val tapped: String,
    val toGo: List<Place>,
    val been: List<Place>,
) {
    val total: Int get() = toGo.size + been.size
    val codes: Set<String> get() = (toGo + been).mapTo(mutableSetOf()) { it.code }
}

/**
 * The card for a tap on [tapped], built from the live stats and statuses so that marking a
 * country elsewhere shows on return. Null when nothing was tapped, the mode is off, or the
 * place is in no group (open sea, outside every grouping, or not counted). Both lists are in
 * the passport's A-Z order, uninhabited places last.
 */
internal fun regionContent(
    tapped: String?,
    mode: RegionMode,
    stats: TravelStats,
    statuses: Map<String, PlaceStatus>,
    places: List<Place>,
): RegionContent? {
    if (tapped == null) return null
    val group = regionGroups(mode, stats).firstOrNull { tapped in it.codes } ?: return null
    val (been, toGo) = places.filter { it.code in group.codes }
        .sortedWith(compareBy<Place> { it.uninhabited }.thenBy { it.sortKey })
        .partition { statuses[it.code]?.isBeen == true }
    return RegionContent(group.name, tapped, toGo = toGo, been = been)
}

/**
 * The chips the visa list offers, left to right.
 *
 * [VisaFilter.All] and [VisaFilter.Easy] always, then one chip per category the
 * bundled asset actually uses. Offering a category with nothing in it would be a
 * filter that can only ever empty the list, and the count of empty ones changes with
 * the dataset rather than with the build.
 *
 * [VisaCategory.HOME] is left out on purpose: it is one place, it is the passport's
 * own country, and the user knows they can go home.
 */
internal fun visaFilters(visa: VisaRegistry?, secondVisa: VisaRegistry? = null): List<VisaFilter> {
    if (visa == null) return emptyList()
    // From the combined result the list itself shows, so with two passports every
    // category in the list has a chip and no chip is empty.
    val counts = combinedCategoryCounts(visa, secondVisa)
    return buildList {
        add(VisaFilter.All)
        add(VisaFilter.Easy)
        add(VisaFilter.LongStay)
        VisaCategory.entries.forEach { category ->
            if (category == VisaCategory.HOME) return@forEach
            if ((counts[category] ?: 0) > 0) add(VisaFilter.Category(category))
        }
    }
}

/** [current] if the chip row still offers it, otherwise back to [VisaFilter.All]. */
internal fun visaFilterStillOffered(current: VisaFilter, offered: List<VisaFilter>): VisaFilter =
    if (current in offered) current else VisaFilter.All

/**
 * The visa list, filtered and ordered.
 *
 * Ordered by requirement first and name second, so the answer to "where can I go"
 * is the top of the list rather than something to scroll for. [VisaCategory]'s own
 * declaration order is the ramp — easiest first — so `ordinal` is the sort key on
 * purpose rather than by accident.
 *
 * Uninhabited places sort last within their category for the same reason they do
 * in the travel list: Bouvet Island should never be above Spain. When two passports
 * are configured, uses the combined (less restrictive) requirement.
 */
internal fun buildVisaRows(
    places: List<Place>,
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    statuses: Map<String, PlaceStatus>,
    query: String,
    filter: VisaFilter,
    wishlistOnly: Boolean = false,
): List<VisaRow> {
    if (visa == null) return emptyList()
    val needle = query.trim().foldForSearch()
    return places.asSequence()
        .filter { needle.isEmpty() || it.searchKey.contains(needle) }
        // A place with no requirement is dropped rather than shown blank. The
        // build script guarantees there are none; this keeps the list honest if a
        // future asset disagrees with a future registry. When two passports are
        // configured, a place with no answer from either is also dropped.
        .mapNotNull { place ->
            combineRequirements(visa[place.code], secondVisa?.get(place.code))?.let { combined ->
                VisaRow(place, combined.winner, statuses[place.code] ?: PlaceStatus.NONE)
            }
        }
        // Composes with the chip: "My wishlist" + "No embassy" is the easy wishlist places.
        .filter { !wishlistOnly || it.status == PlaceStatus.WISHLIST }
        .filter {
            when (filter) {
                VisaFilter.All -> true
                VisaFilter.Easy -> it.requirement.isEasy
                VisaFilter.LongStay ->
                    it.requirement.category == VisaCategory.VISA_FREE && (it.requirement.days ?: 0) >= 90
                is VisaFilter.Category -> it.requirement.category == filter.category
            }
        }
        .sortedWith(
            compareBy(
                { it.requirement.category.ordinal },
                { it.place.uninhabited },
                { it.place.sortKey },
            )
        )
        .toList()
}

/**
 * The result of combining two passport's visa requirements for one place.
 *
 * [winner] is the complete requirement from whichever passport won — never a
 * synthesized one, so curated fields stay intact. [fromPrimary] distinguishes
 * ties and single-sided answers so the UI can attribute correctly.
 */
data class CombinedRequirement(
    val winner: VisaRequirement,
    val fromPrimary: Boolean,
    /** Set only by partner mode: both people's answers and who limits the pair. */
    val partner: PartnerComparison? = null,
) {
    /**
     * Whether a dual-passport comparison was won by the second passport, the only case
     * that needs attributing to it. Always false in partner mode, where [fromPrimary]
     * only says whose answer limits the pair and there is no second passport to credit.
     */
    val secondWon: Boolean get() = partner == null && !fromPrimary
}

/** What the visa surfaces read: the registries to show, and the partner's when partner mode is in force. */
internal data class VisaViews(
    val visa: VisaRegistry?,
    val second: VisaRegistry?,
    val partner: VisaRegistry?,
    val sources: PartnerSources? = null,
)

/** The three real registries behind a partner-mode view, which all need crediting. */
internal data class PartnerSources(val you: VisaRegistry, val second: VisaRegistry?, val partner: VisaRegistry) {
    val all: List<VisaRegistry> get() = listOfNotNull(you, second, partner)
    val own: List<VisaRegistry> get() = listOfNotNull(you, second)
}

/** The registry a row's links and credit come from: the partner's where their answer limits the pair. */
internal fun rowSource(visa: VisaRegistry, sources: PartnerSources?, comparison: PartnerComparison?): VisaRegistry =
    if (sources != null && comparison?.blocker == PartnerBlocker.PARTNER) sources.partner else visa

/** [mode], or [PassportMode.TRAVEL] when there is no registry for the Visa tab to show. */
internal fun modeOrTravel(mode: PassportMode, visa: VisaRegistry?): PassportMode =
    if (visa == null) PassportMode.TRAVEL else mode

/** The chip to keep after the registries behind [views] changed: the selected one if still offered, else All. */
internal fun revalidatedFilter(selected: VisaFilter, views: VisaViews): VisaFilter =
    filterOrAll(selected, visaFilters(views.visa, views.second))

/** The selected chip if the new list still offers it, otherwise back to All. */
internal fun filterOrAll(selected: VisaFilter, offered: List<VisaFilter>): VisaFilter =
    if (selected in offered) selected else VisaFilter.All

/** Which of the two travellers' passports sets the pair's answer. */
enum class PartnerBlocker { YOU, PARTNER, NEITHER }

/** Both answers behind a partner-mode result, so the sheet can show "You" and "Partner". */
data class PartnerComparison(
    val you: VisaRequirement,
    val partner: VisaRequirement,
    val blocker: PartnerBlocker,
    /** The user's passport that gave their side, when it is their second one ("via FR"). */
    val youVia: String? = null,
)

/**
 * Combine two passports' requirements for one place, choosing the less restrictive.
 *
 * The rule is comparison on [VisaCategory.ordinal] (documented as load-bearing, lower
 * is better), so the traveller is shown the best path either passport offers: HOME,
 * VISA_FREE, ETA, VISA_ON_ARRIVAL, E_VISA, VISA_REQUIRED, CHECK, PERMIT_REQUIRED,
 * NO_ADMISSION. A definite visa path therefore beats the other passport's unknown
 * CHECK, and CHECK beats a definite permit or refusal, which is the same order
 * buildVisaRows sorts by. Returns the whole winning requirement — never a synthesized one — so
 * curated fields (`note`, `confidence`, `sourceUrl`, `origin`, `datasetSaid`,
 * `officialUrl`, `officialFor`) all belong to the passport whose answer won.
 *
 * Ties on category go to the primary passport, so a user whose two passports agree
 * sees text identical to today's single-passport experience, unless both state a
 * number of days and the second allows strictly more: the longer stay is the less
 * restrictive answer. A missing [VisaRequirement.days] is not read as zero, so it
 * never loses a tie on its own. One side missing a
 * requirement means the side that has one wins.
 */
internal fun combineRequirements(
    primary: VisaRequirement?,
    second: VisaRequirement?,
): CombinedRequirement? {
    if (primary == null && second == null) return null
    if (primary == null) return CombinedRequirement(second!!, fromPrimary = false)
    if (second == null) return CombinedRequirement(primary, fromPrimary = true)

    // Lower ordinal wins; on equal categories the longer stated stay wins, and
    // anything still tied goes to primary.
    val winner = when {
        primary.category.ordinal != second.category.ordinal ->
            if (primary.category.ordinal < second.category.ordinal) primary else second
        primary.days != null && second.days != null && second.days > primary.days -> second
        else -> primary
    }
    return CombinedRequirement(winner, fromPrimary = winner === primary)
}

/**
 * Combine the user's answer and the travel partner's for one place: the pair is only as
 * easy as the harder of the two, the opposite of [combineRequirements].
 *
 * "Harder" is the higher [VisaCategory.ordinal], which already puts a definite permit or
 * refusal above an unknown ([VisaCategory.CHECK]), and CHECK above every easier answer: a
 * definite "no" must not be hidden behind "unknown", while CHECK still stops the pair
 * claiming a certainty the data lacks. When the categories tie, the stricter stay is
 * shown, as the stay the pair can count on; a stated limit is stricter than none, and only
 * two unstated or two equal limits are a tie, which goes to [you]. The winning requirement
 * is returned whole so its note and source belong to the passport that sets the answer,
 * except that LOW confidence on either side is carried onto the result. [youVia] names
 * the user's second passport when it gave their side, for the "via" wording.
 *
 * Null when either side has no answer: one person's unknown cannot make a place "easy
 * for both", and the map draws that as no data.
 */
internal fun combineForPartners(
    you: VisaRequirement?,
    partner: VisaRequirement?,
    youVia: String? = null,
): CombinedRequirement? {
    if (you == null || partner == null) return null
    // Precedence is the category order itself: a definite permit or refusal outranks an
    // unknown (CHECK), which outranks any easier definite answer. Within a category the
    // stricter stay decides.
    val blocker = when {
        you.category.ordinal != partner.category.ordinal ->
            if (you.category.ordinal > partner.category.ordinal) PartnerBlocker.YOU else PartnerBlocker.PARTNER
        else -> stricterStay(you.days, partner.days)
    }
    var winner = if (blocker == PartnerBlocker.PARTNER) partner else you
    // A shaky answer on either side must not be laundered by the other side's solid one.
    if ((you.confidence == VisaConfidence.LOW || partner.confidence == VisaConfidence.LOW) &&
        winner.confidence != VisaConfidence.LOW
    ) winner = winner.copy(confidence = VisaConfidence.LOW)
    return CombinedRequirement(
        winner,
        fromPrimary = blocker != PartnerBlocker.PARTNER,
        PartnerComparison(you, partner, blocker, youVia),
    )
}

/** The partner passport to use: none if it is one of the user's own, which is no partner at all. */
internal fun effectivePartner(partner: String?, own: String?, second: String?): String? =
    partner?.takeIf { it != own && it != second }

/** Who the shorter stay belongs to: a stated limit beats an unstated one, equal (or both unstated) is neither. */
private fun stricterStay(you: Int?, partner: Int?): PartnerBlocker = when {
    you == partner -> PartnerBlocker.NEITHER
    you == null -> PartnerBlocker.PARTNER
    partner == null -> PartnerBlocker.YOU
    you < partner -> PartnerBlocker.YOU
    else -> PartnerBlocker.PARTNER
}

/**
 * One registry holding, per place, the pair's answer from [combineForPartners]. The user's
 * side is their own best-of ([combineRequirements] over [visa] and [second]) computed
 * first, so a dual national is judged on the passport that serves them best. Places either
 * side has no answer for are absent, which the map reads as no data. Dated by the oldest
 * of the datasets involved, the only honest date for a mixture.
 */
internal fun partnerRegistry(visa: VisaRegistry, second: VisaRegistry?, partner: VisaRegistry): VisaRegistry {
    val codes = visa.requirements.map { it.code } + (second?.requirements?.map { it.code } ?: emptyList())
    val answers = codes.toSet().mapNotNull { code ->
        combineForPartners(combineRequirements(visa[code], second?.get(code))?.winner, partner[code])?.winner
    }
    val asOf = oldestVisaAsOf(listOfNotNull(visa.asOf, second?.asOf, partner.asOf))
    return visa.withRequirements(answers, asOf)
}

/** The registries the visa surfaces should read: the user's own, or in partner mode the pair's. */
internal fun visaViews(
    visa: VisaRegistry?,
    second: VisaRegistry?,
    partner: VisaRegistry?,
    partnerMode: Boolean,
): Pair<VisaRegistry?, VisaRegistry?> =
    if (partnerMode && visa != null && partner != null) partnerRegistry(visa, second, partner) to null
    else visa to second
