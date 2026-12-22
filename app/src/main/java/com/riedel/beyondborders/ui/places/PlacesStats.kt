package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.place.INFORMAL_REGIONS
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.settings.Denominator
import com.riedel.beyondborders.settings.PassportSlot
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.settings.ExpiryStatus
import com.riedel.beyondborders.ui.settings.expiryStatus
import com.riedel.beyondborders.ui.settings.worstFirst
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * "2 places from finishing Europe" — the continent closest to done that is not
 * already done, ties broken alphabetically so the message is stable. Null if
 * every continent is either untouched or already finished, since there is
 * nothing left to nudge towards.
 */
internal fun almostFinishedNudgeText(continents: List<ContinentStat>): UiText? {
    val candidate = continents
        .filter { it.been > 0 && it.been < it.total }
        .minWithOrNull(compareBy({ it.total - it.been }, { it.continent }))
        ?: return null
    val remaining = candidate.total - candidate.been
    return UiText.Plural(R.plurals.places_nudge, remaining, remaining, geoNameText(candidate.continent))
}

/**
 * "Oceania — 2 of 25" — the continent furthest from done, for the stats screen's
 * "Least covered" line. Ties broken by the smaller [ContinentStat.been], then by
 * name, so the result never flickers between two continents with the same ratio.
 * Null with nothing marked at all (every continent 0/total says nothing worth a
 * line) and null once every continent is finished (nothing left to point at).
 */
internal fun leastCoveredContinentText(continents: List<ContinentStat>): UiText? {
    if (continents.all { it.been == 0 }) return null
    val worst = continents
        .filter { it.total > 0 && it.been < it.total }
        .minWithOrNull(compareBy(
            { it.been.toDouble() / it.total },
            { it.been },
            { it.continent },
        ))
        ?: return null
    return UiText.Res(R.string.places_least_covered, geoNameText(worst.continent), worst.been, worst.total)
}

/**
 * "9 of your 12 wishlist places need no embassy" — the one line neither the
 * travel history nor the visa asset can say alone. Null with nothing to join:
 * no visa data, no wishlist, or a wishlist with nothing easy in it.
 *
 * Follows the chosen [denominator] like [computeStats] does, so this line's "of your N
 * wishlist places" agrees with the wishlist count on the stats card above it.
 */
internal fun computeWishlistEasyText(
    places: List<Place>,
    statuses: Map<String, PlaceStatus>,
    visa: VisaRegistry?,
    denominator: Denominator = Denominator.ALL,
    secondVisa: VisaRegistry? = null,
): UiText? {
    if (visa == null) return null
    val countedCodes = places.filter(denominator::includes).map { it.code }.toSet()
    val wishlistCodes = statuses.filter { it.value == PlaceStatus.WISHLIST && it.key in countedCodes }.keys
    if (wishlistCodes.isEmpty()) return null
    val easy = wishlistCodes.count { code ->
        combineRequirements(visa[code], secondVisa?.get(code))?.winner?.isEasy == true
    }
    if (easy == 0) return null
    val wishlist = wishlistCodes.size
    return UiText.Plural(R.plurals.places_wishlist_easy, wishlist, easy, wishlist)
}

/** Whether [place] counts towards the chosen [Denominator]. */
internal fun Denominator.includes(place: Place): Boolean = when (this) {
    Denominator.ALL -> true
    Denominator.UN_MEMBER -> place.unMember
    Denominator.INHABITED -> !place.uninhabited
}

internal fun computeStats(
    places: List<Place>,
    statuses: Map<String, PlaceStatus>,
    denominator: Denominator = Denominator.ALL,
): TravelStats {
    // Filtered once, up front: the denominator changes what counts as "been" too,
    // not only the total, so a place marked outside the chosen set (e.g. a
    // dependency, while counting only UN members) contributes to neither side of
    // the fraction rather than inflating "been" past a shrunken "total".
    val counted = places.filter(denominator::includes)
    val countedCodes = counted.map { it.code }.toSet()

    val continents = counted
        .groupBy { it.continent }
        .map { (continent, group) ->
            ContinentStat(
                continent = continent,
                been = group.count { statuses[it.code]?.isBeen == true },
                total = group.size,
                codes = group.map { it.code }.toSet(),
            )
        }
        // Biggest achievement first, then alphabetically so the order is stable.
        .sortedWith(compareByDescending<ContinentStat> { it.been }.thenBy { it.continent })

    val regions = counted
        .groupBy { it.region }
        .map { (region, group) ->
            RegionStat(
                region = region,
                been = group.count { statuses[it.code]?.isBeen == true },
                total = group.size,
                codes = group.map { it.code }.toSet(),
            )
        }
        .sortedWith(compareByDescending<RegionStat> { it.been }.thenBy { it.region })

    val countedStatuses = statuses.filterKeys { it in countedCodes }

    return TravelStats(
        visited = countedStatuses.count { it.value == PlaceStatus.VISITED },
        lived = countedStatuses.count { it.value == PlaceStatus.LIVED },
        wishlist = countedStatuses.count { it.value == PlaceStatus.WISHLIST },
        total = counted.size,
        continents = continents,
        regions = regions,
        informalRegions = computeInformalRegionStats(countedCodes, statuses),
        coverageText = worldCoverageText(counted, statuses),
        coverageChipText = worldCoverageText(counted, statuses, short = true),
    )
}

/**
 * Membership, not a grouping: a place belongs to zero or one of [INFORMAL_REGIONS],
 * unlike continent/region, which partition every place. [countedCodes] is already
 * the denominator-filtered set, so a group's `total` shrinks the same way a
 * continent's does when e.g. only UN members are counted.
 */
internal fun computeInformalRegionStats(
    countedCodes: Set<String>,
    statuses: Map<String, PlaceStatus>,
): List<NamedGroupStat> = INFORMAL_REGIONS
    .map { group ->
        val codes = group.codes intersect countedCodes
        NamedGroupStat(
            name = group.name,
            been = codes.count { statuses[it]?.isBeen == true },
            total = codes.size,
            codes = codes,
        )
    }
    .sortedWith(compareByDescending<NamedGroupStat> { it.been }.thenBy { it.name })

/**
 * "11% of the world's land area, 47% of its population" — a number 40 of 252
 * cannot say, because it distinguishes Russia from Monaco. Built entirely from
 * fields the asset already carries (see `tools/geo/build_geo.py`), so this
 * needs no new asset field or download, only the join. Null until at least one
 * place with area or population behind it has been marked.
 *
 * Callers pass the denominator-filtered places (see [computeStats]), so the share is
 * of the chosen set: with UN members only, Greenland's area is in neither side.
 */
internal fun worldCoverageText(places: List<Place>, statuses: Map<String, PlaceStatus>, short: Boolean = false): UiText? {
    val totalArea = places.sumOf { it.areaKm2 }
    val totalPop = places.sumOf { it.popEst }
    if (totalArea == 0L || totalPop == 0L) return null
    val been = places.filter { statuses[it.code]?.isBeen == true }
    val beenArea = been.sumOf { it.areaKm2 }
    val beenPop = been.sumOf { it.popEst }
    if (beenArea == 0L && beenPop == 0L) return null
    return UiText.Res(if (short) R.string.places_coverage_short else R.string.places_coverage, (beenArea * 100 / totalArea).toInt(), (beenPop * 100 / totalPop).toInt())
}

/** One own passport with an expiry date set. */
data class ExpiryEntry(val slot: PassportSlot, val code: String, val date: java.time.LocalDate)

/** A passport that needs the Passport tab's banner, with how urgent it is. */
data class ExpiryAlert(val entry: ExpiryEntry, val status: ExpiryStatus)

/** Entries that are WATCH or RENEW as of [today], most urgent first; empty (no banner) when all are fine. */
internal fun expiryAlerts(entries: List<ExpiryEntry>, today: java.time.LocalDate): List<ExpiryAlert> =
    worstFirst(entries.map { ExpiryAlert(it, expiryStatus(it.date, today)) }) { it.status }
        .filter { it.status != ExpiryStatus.GOOD }
