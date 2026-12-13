package com.riedel.beyondborders.ui.places

import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.place.foldForSearch
import com.riedel.beyondborders.data.place.foldForSort
import com.riedel.beyondborders.data.place.sortInitial
import kotlinx.coroutines.flow.map

internal fun buildRows(
    places: List<Place>,
    statuses: Map<String, PlaceStatus>,
    query: String,
    filter: StatusFilter,
    grouping: Grouping,
): List<PlaceRow> {
    val needle = query.trim().foldForSearch()
    val matching = places.asSequence()
        .filter { needle.isEmpty() || it.searchKey.contains(needle) }
        .map { PlaceRow(it, statuses[it.code] ?: PlaceStatus.NONE) }
        .filter {
            when (filter) {
                StatusFilter.ALL -> true
                StatusFilter.BEEN -> it.status.isBeen
                StatusFilter.LIVED -> it.status == PlaceStatus.LIVED
                StatusFilter.WISHLIST -> it.status == PlaceStatus.WISHLIST
                StatusFilter.NONE -> it.status == PlaceStatus.NONE
            }
        }

    // Uninhabited places (Bouvet Island, Heard Island) always sort last: they are
    // real places and stay selectable, but they should never be in the way of
    // finding Spain.
    val comparator: Comparator<PlaceRow> = when (grouping) {
        Grouping.CONTINENT -> compareBy({ it.place.continent }, { it.place.uninhabited }, { it.place.sortKey })
        Grouping.REGION -> compareBy({ it.place.region }, { it.place.uninhabited }, { it.place.sortKey })
        Grouping.ALPHABETICAL -> compareBy({ it.place.uninhabited }, { it.place.sortKey })
    }
    return matching.sortedWith(comparator).toList()
}

/** The one header the uninhabited block sits under; see [sectionHeader]. */
internal const val UNINHABITED_HEADER = "Uninhabited"

/**
 * Which section header a row belongs under.
 *
 * Two things here are not obvious. Letters come off [Place.sortKey], so a place is
 * filed under the same letter the sort just ordered it by — Åland Islands under A
 * rather than under its own Å at the bottom of the list.
 *
 * And the uninhabited places get one header of their own instead of a second run of
 * letters. They sort last as a block, and all seven of them start with a letter some
 * inhabited place already used, so per-letter headers there repeated the alphabet at
 * the foot of the list *and* gave the LazyColumn two items with the same key — which
 * throws ("Key header-S was used multiple times") the moment a filter or a search
 * brings both runs on screen together, as searching "south" in A-Z order did.
 *
 * Continent and region grouping need neither: the uninhabited places sort last inside
 * their own continent or region, so every header stays one contiguous run.
 */
internal fun sectionHeader(place: Place, grouping: Grouping): String = when (grouping) {
    Grouping.CONTINENT -> place.continent
    Grouping.REGION -> place.region
    Grouping.ALPHABETICAL ->
        if (place.uninhabited) UNINHABITED_HEADER else sortInitial(place.sortKey)
}

/** A code's display name: the localized one wins, the English one covers the moment before
 * the localized list loads, the code itself is the last resort. */
internal fun localizedName(code: String, localized: Map<String, String>, english: Map<String, String>): String =
    localized[code] ?: english[code] ?: code

internal fun mergeNames(
    codes: Iterable<String>,
    localized: Map<String, String>,
    english: Map<String, String>,
): Map<String, String> = codes.associateWith { localizedName(it, localized, english) }

/**
 * Continent and region sections are keyed and sorted by their English name, which is the
 * wrong order once the headers read in another language (Ostafrika after Melanesien). This
 * re-orders whole sections by the folded display label; [rows] keep their order inside a
 * section (the sort is stable) and A-Z grouping, whose headers are letters, is untouched.
 */
internal fun sortSectionsByLabel(rows: List<PlaceRow>, grouping: Grouping, label: (String) -> String): List<PlaceRow> {
    if (grouping == Grouping.ALPHABETICAL) return rows
    val folded = HashMap<String, String>()
    return rows.sortedBy { row ->
        val key = sectionHeader(row.place, grouping)
        folded.getOrPut(key) { label(key).foldForSort() }
    }
}

/**
 * Sovereign-by-data places that search does not widen to: Northern Cyprus and Somaliland are
 * not recognised states, so Quick add leaves them to the map and the Passport list. One that
 * was already marked still appears through `alsoShow`, so it can be reviewed or unticked.
 */
internal val QUICK_ADD_SEARCH_SKIP: Set<String> = setOf("XN", "XS")

/**
 * The 15 states that clear roughly 29 million international arrivals a year (UN Tourism
 * basis, 2024/2025, read off regional tables, so approximate). Quick add opens on these
 * only: the dialog is a fast way to tick the obvious ones, and the rest of the world is
 * meant to be found through the Passport list or the map. The cut below 15 is blurry
 * (Poland, Croatia, Hungary, Czechia sit nearby and were not confirmed), which is why
 * the list stops where the evidence is firm. Hong Kong and Macau are territories, not
 * states, and are not here.
 */
internal val QUICK_ADD_TOP_CODES: Set<String> = setOf(
    "FR", "ES", "IT", "TR", "US", "MX", "CN", "JP", "GB", "DE", "GR", "AT", "TH", "PT", "SA",
)

/**
 * The rows Quick add lists, continent by continent, filtered by [query] with the same
 * folding the Passport search uses. With an empty query that is [QUICK_ADD_TOP_CODES]
 * plus [alsoShow], the places the user had already marked when the dialog opened, so a
 * Peru ticked last week is still there to review or untick. The caller fixes [alsoShow]
 * at open: reading live statuses would make a row jump or vanish under the finger.
 * Once the user types, it widens to every sovereign state — the UN members plus the
 * places that are their own sovereign (Taiwan, Kosovo...), a place whose
 * [Place.englishSovereign] is itself, which leaves out dependencies such as Greenland,
 * and the curated [QUICK_ADD_SEARCH_SKIP] pair (a skipped place already in [alsoShow] stays) —
 * so searching for "Peru" finds it instead of an empty list that looks broken. Statuses
 * are deliberately not an input: the order depends on the places and the query only, so
 * a tick does not re-sort the list. Each row reads its status when it is drawn; the
 * [PlaceRow.status] here is a placeholder.
 */
internal fun quickAddRows(
    places: List<Place>,
    query: String,
    alsoShow: Set<String> = emptySet(),
): List<PlaceRow> =
    buildRows(
        places.filter {
            val sovereign = it.unMember || it.englishSovereign == it.englishName
            // The same needle buildRows uses: a query that folds to nothing (a lone combining
            // mark) must not widen the set while buildRows treats it as no search at all.
            val widenedTo = query.trim().foldForSearch().isNotEmpty() && it.code !in QUICK_ADD_SEARCH_SKIP
            sovereign && (widenedTo || it.code in QUICK_ADD_TOP_CODES || it.code in alsoShow)
        },
        emptyMap(),
        query,
        StatusFilter.ALL,
        Grouping.CONTINENT,
    )

/** [rows] under their continent key, in the order given — one section per continent. */
internal fun quickAddSections(rows: List<PlaceRow>): List<Pair<String, List<PlaceRow>>> =
    rows.groupBy { it.place.continent }.toList()

/**
 * Lived is a stronger answer than "Been", so Quick add leaves it alone: the row shows
 * the status and is inert, since toggling it would downgrade or erase it on a stray
 * tap in a fast list. Want is not locked: Want to Been is the commonest transition
 * there is, so ticking it writes Been (and unticking returns it to unmarked, which
 * does drop the wish). Lived is changed from the Passport list or the map.
 */
internal fun isQuickAddLocked(status: PlaceStatus): Boolean = status == PlaceStatus.LIVED

/** What a tap on a row writes: null when the row is locked, otherwise Been or clear. */
internal fun quickAddTarget(current: PlaceStatus): PlaceStatus? = when {
    isQuickAddLocked(current) -> null
    current == PlaceStatus.VISITED -> PlaceStatus.NONE
    else -> PlaceStatus.VISITED
}

/** Whether the checkbox shows ticked: Lived counts as been, Want does not. */
internal fun quickAddChecked(status: PlaceStatus): Boolean = status.isBeen
