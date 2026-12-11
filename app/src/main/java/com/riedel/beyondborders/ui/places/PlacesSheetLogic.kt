package com.riedel.beyondborders.ui.places

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * A derived row list with the filters it was built under. The fields a list does not use
 * keep their defaults, which the settle check for the other mode ignores.
 */
data class StampedRows<T>(
    val rows: List<T>,
    val query: String = "",
    val statusFilter: StatusFilter = StatusFilter.ALL,
    val visaFilter: VisaFilter = VisaFilter.All,
    val wishlistOnly: Boolean = false,
)

/** What [PlacesViewModel.showInList] changes to make a country's row reachable. */
internal data class ShowInListPlan(
    val present: Boolean,
    val resetStatusFilter: Boolean,
    val resetVisaFilters: Boolean,
    val collapseKeyToDrop: String?,
)

/**
 * Nothing is reset for a country with no row to show ([present] false): wiping the user's
 * filters for a jump that cannot land helps no one. The collapse key is dropped only in
 * the travel list, the only one with collapsible sections, and only if it is collapsed.
 */
internal fun showInListPlan(
    mode: PassportMode,
    present: Boolean,
    collapseKey: String?,
    collapsed: Set<String>,
): ShowInListPlan = when {
    !present -> ShowInListPlan(false, false, false, null)
    mode == PassportMode.VISA -> ShowInListPlan(true, false, true, null)
    else -> ShowInListPlan(true, true, false, collapseKey?.takeIf { it in collapsed })
}

/** One block of the map's selected-country card; the list [countryCardSections] returns is its order, top to bottom. */
internal enum class SheetSectionId { VISA, ADVISORY, STATUS, VACCINES, WEATHER, EMERGENCY, PLUGS, MONEY, BASICS, HOLIDAYS, FOOTER }

/**
 * Which blocks of the map's selected-country card are on screen, in order. Collapsed, the card
 * carries the status chips always, preceded by the visa answer under the visa lens. Expanded
 * into the sheet it carries everything about the country whichever lens is on: the user's own
 * status chips first, then the visa answer, then the advisory. A new block is one more id here
 * and one more branch where the sheet renders the list. The advisory is left out for the user's
 * own country, where advice about going home is not for them. [info] is the data-driven
 * blocks this place has (see [SheetInfo.sections]); a place without data for one simply lacks it.
 * The expanded sheet ends in one footer for every source line, which draws nothing if it has none.
 */
internal fun countryCardSections(
    lens: Boolean,
    expanded: Boolean,
    advisoryApplies: Boolean,
    info: List<SheetSectionId> = emptyList(),
): List<SheetSectionId> = buildList {
    // Collapsed, the status chips are always there (marking a place is one tap); under the lens
    // the visa answer leads, since that is the question the lens asks. Expanded, the chips lead.
    if (expanded) {
        add(SheetSectionId.STATUS)
        add(SheetSectionId.VISA)
    } else {
        if (lens) add(SheetSectionId.VISA)
        add(SheetSectionId.STATUS)
    }
    if (expanded && advisoryApplies) add(SheetSectionId.ADVISORY)
    if (expanded) {
        addAll(info)
        add(SheetSectionId.FOOTER)
    }
}

/** Fraction of the screen height the card may take: more when expanded, the old cap when not. */
internal fun cardMaxHeightFraction(expanded: Boolean): Float = if (expanded) 0.8f else 0.6f

/** The sheet's openness (0 collapsed, 1 expanded) after the finger moved [dyPx] down; the travel is the card's full range in px. */
internal fun sheetFractionAfterDrag(fraction: Float, dyPx: Float, travelPx: Float): Float =
    (fraction - dyPx / travelPx.coerceAtLeast(1f)).coerceIn(0f, 1f)

/** The distance one full open is spread over: the measured height difference once reported, else [fallbackPx], never under [minPx]. */
internal fun sheetTravelPx(measuredPx: Float, fallbackPx: Float, minPx: Float): Float =
    (if (measuredPx > 0f) measuredPx else fallbackPx).coerceAtLeast(minPx)

/** Release speed (px/s) at which a flick decides the direction regardless of where the card is. */
internal const val SHEET_FLING_PX_PER_SEC = 700f

/** Where the sheet settles on release: a flick wins, otherwise the nearer end. [velocityPxPerSec] is positive downward. */
internal fun sheetSettleExpanded(fraction: Float, velocityPxPerSec: Float): Boolean = when {
    velocityPxPerSec <= -SHEET_FLING_PX_PER_SEC -> true
    velocityPxPerSec >= SHEET_FLING_PX_PER_SEC -> false
    else -> fraction >= 0.5f
}

/** Share of the collapsed card's height a downward drag must pass to dismiss it on release. */
internal const val SHEET_DISMISS_FRACTION = 0.3f

/** How far a collapsed card sits pulled down after the finger moved [dy] (down positive); only ever collapsed, never above rest. */
internal fun sheetDismissOffsetAfterDrag(fraction: Float, offsetPx: Float, dy: Float): Float =
    if (fraction > 0f) offsetPx else (offsetPx + dy).coerceAtLeast(0f)

/** Whether releasing a collapsed card pulled down by [offsetPx] dismisses it: past [thresholdPx], or a downward flick of any length. */
internal fun sheetDismissOnRelease(fraction: Float, offsetPx: Float, velocityPxPerSec: Float, thresholdPx: Float): Boolean =
    fraction == 0f && offsetPx > 0f && (offsetPx >= thresholdPx || velocityPxPerSec >= SHEET_FLING_PX_PER_SEC)

/**
 * The sheet's openness after the nested-scroll connection saw [dy] pixels of drag, or [fraction]
 * unchanged when it takes none. Only a finger counts ([userInput]): a fling is for settling. In
 * the pre-scroll phase the card moves first while it is not fully open (upward) or part-way
 * (downward, so a reversal mid-drag shrinks it before the body scrolls). In the post phase it
 * takes the downward overshoot left when an expanded body is already at its top.
 */
internal fun sheetNestedFraction(fraction: Float, dy: Float, userInput: Boolean, pre: Boolean, travelPx: Float): Float {
    if (!userInput || dy == 0f) return fraction
    val takes = if (pre) (dy < 0f && fraction < 1f) || (dy > 0f && fraction > 0f && fraction < 1f)
    else dy > 0f && fraction > 0f
    return if (takes) sheetFractionAfterDrag(fraction, dy, travelPx) else fraction
}

/**
 * Opacity of the collapsed or expanded body. The expanded text starts to show as soon as the
 * finger moves and is solid by a quarter of the travel, and on the way back it stays solid until the
 * card is nearly small, so the card is never empty mid-drag. The collapsed body cross-fades in
 * the same first quarter, so the total opacity never drops below one.
 */
internal fun sheetBodyAlpha(fraction: Float, expandedBody: Boolean): Float =
    if (expandedBody) (fraction / 0.25f).coerceIn(0f, 1f)
    else ((0.25f - fraction) / 0.25f).coerceIn(0f, 1f)
