package com.riedel.beyondborders.ui.places

import androidx.lifecycle.ViewModel
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.place.INFORMAL_REGIONS
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.visa.VisaCategory
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.data.visa.band
import com.riedel.beyondborders.ui.UiText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** How the passport list is ordered. */
enum class Grouping { CONTINENT, REGION, ALPHABETICAL }

/** Off, or which grouping the map's region heatmap should paint by. */
enum class RegionMode { OFF, OFFICIAL, INFORMAL }

/**
 * A region's own completion, bucketed for the map heatmap.
 *
 * Four bands rather than a continuous shade for the same reason the visa lens is
 * four bands and not a gradient: MapLibre bakes a layer's colour in at style-build
 * time, so painting has to be "one pre-built layer per discrete value plus a
 * setFilter", and that only stays cheap if the number of values stays small and
 * fixed regardless of how many regions exist.
 */
enum class RegionBand { NONE, SOME, MOST, DONE }

/** One pre-built heatmap layer: a hue slot (which region) at a band (how done). */
data class RegionStyleKey(val slot: Int, val band: RegionBand)

/** Off -> Informal -> Official -> Off, one tap at a time: the named groupings people
 * think in come first, the UN's list one tap later. */
fun nextRegionMode(mode: RegionMode): RegionMode = when (mode) {
    RegionMode.OFF -> RegionMode.INFORMAL
    RegionMode.INFORMAL -> RegionMode.OFFICIAL
    RegionMode.OFFICIAL -> RegionMode.OFF
}

/**
 * Which rows the passport list shows.
 *
 * [BEEN] is the superset — visited *and* lived, matching what the stats card counts
 * — and [LIVED] narrows to the handful inside it. A "Been" filter that hid the
 * places you have lived in would contradict the number at the top of the screen.
 */
enum class StatusFilter(val text: UiText) {
    ALL(UiText.Res(R.string.places_filter_all)),
    BEEN(UiText.Res(R.string.places_filter_been)),
    LIVED(UiText.Res(R.string.places_filter_lived)),
    WISHLIST(UiText.Res(R.string.places_filter_want)),
    NONE(UiText.Res(R.string.places_filter_none)),
}

/**
 * Which question the passport tab is answering.
 *
 * One screen with two modes rather than a fifth tab: both are the same 252 rows
 * with the same search field, and the interesting move — "I have been to 40
 * places; where else can I go without paperwork?" — is a mode switch away rather
 * than a navigation.
 */
enum class PassportMode(val text: UiText) {
    TRAVEL(UiText.Res(R.string.places_mode_travel)),
    VISA(UiText.Res(R.string.places_mode_visa)),
}

/**
 * Which requirement the visa list shows.
 *
 * [EASY] is the useful default view of a passport: everything that needs no
 * embassy appointment, which is [VisaCategory.VISA_FREE], [VisaCategory.ETA] and
 * [VisaCategory.VISA_ON_ARRIVAL] together. [Category] narrows to exactly one.
 */
sealed interface VisaFilter {
    val text: UiText

    data object All : VisaFilter {
        override val text = UiText.Res(R.string.places_visa_filter_all)
    }

    data object Easy : VisaFilter {
        override val text = UiText.Res(R.string.places_visa_filter_easy)
    }

    /** Visa-free with a stay of 90 days or more — long enough to actually live somewhere. */
    data object LongStay : VisaFilter {
        override val text = UiText.Res(R.string.places_visa_filter_long_stay)
    }

    data class Category(val category: VisaCategory) : VisaFilter {
        override val text get() = UiText.Res(category.labelRes)
    }
}

data class PlaceRow(val place: Place, val status: PlaceStatus)

/**
 * One row of the visa list: the place, what it wants, and whether you have been —
 * because "visa-free and I've never been" is the row worth acting on.
 */
data class VisaRow(
    val place: Place,
    val requirement: VisaRequirement,
    val status: PlaceStatus,
)

/** [been] counts visited and lived together; see [PlaceStatus.isBeen]. [codes] is
 * every member place, for the "where have I been / still need to go" detail popup —
 * default empty so the many existing call sites that only care about the count
 * did not need to change. */
data class ContinentStat(val continent: String, val been: Int, val total: Int, val codes: Set<String> = emptySet())

/** Same shape as [ContinentStat], one per UN M49 region ("Northern Europe",
 * "Western Africa") rather than per continent. */
data class RegionStat(val region: String, val been: Int, val total: Int, val codes: Set<String> = emptySet())

/** One of [INFORMAL_REGIONS] — "Balkans", "Benelux" — with how many of its member
 * codes are been vs. how many exist in this build's 252, after the denominator. */
data class NamedGroupStat(val name: String, val been: Int, val total: Int, val codes: Set<String> = emptySet())

data class TravelStats(
    /** Strictly [PlaceStatus.VISITED]; for the map legend, which has a dot per colour. */
    val visited: Int,
    val lived: Int,
    val wishlist: Int,
    val total: Int,
    val continents: List<ContinentStat>,
    val regions: List<RegionStat> = emptyList(),
    val informalRegions: List<NamedGroupStat> = emptyList(),
    /** "11% of the world's land area, 47% of its population" — null while
     * nothing is marked. See [worldCoverageText]. */
    val coverageText: UiText? = null,
    /** The same figures worded for the passport stats chip; [coverageText] stays the full sentence (share footer). */
    val coverageChipText: UiText? = null,
) {
    /** Places you have set foot in. The headline number, and never smaller than [visited]. */
    val been: Int = visited + lived

    val percent: Int = if (total == 0) 0 else (been * 100) / total

    /** Continents with at least one visit — the "6 of 8 continents" headline. */
    val continentsTouched: Int = continents.count { it.been > 0 }

    /** "2 places from finishing Europe" — null once every continent is either
     * untouched or already finished. See [almostFinishedNudgeText]. */
    val nudgeText: UiText? = almostFinishedNudgeText(continents)

    companion object {
        val EMPTY = TravelStats(0, 0, 0, 0, emptyList())
    }
}

/**
 * Where the map was last looking.
 *
 * Plain numbers rather than MapLibre's `CameraPosition`: this file is host-tested,
 * and the ViewModel has no other reason to know which map SDK draws the thing.
 */
data class MapCamera(val latitude: Double, val longitude: Double, val zoom: Double)
