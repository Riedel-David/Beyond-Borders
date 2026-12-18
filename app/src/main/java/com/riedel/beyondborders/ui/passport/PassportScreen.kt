package com.riedel.beyondborders.ui.passport

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.times
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.Motion
import com.riedel.beyondborders.data.visa.VisaCategory
import com.riedel.beyondborders.ui.visa.PassportPickerButton
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.places.UNINHABITED_HEADER
import com.riedel.beyondborders.ui.places.geoNameRes
import com.riedel.beyondborders.ui.places.geoNameText
import com.riedel.beyondborders.ui.places.sortSectionsByLabel
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.ui.places.Grouping
import com.riedel.beyondborders.ui.places.expiryAlerts
import java.time.LocalDate
import com.riedel.beyondborders.ui.places.PassportMode
import com.riedel.beyondborders.ui.places.PlacesViewModel
import com.riedel.beyondborders.ui.places.StatusFilter
import com.riedel.beyondborders.ui.places.sectionHeader
import com.riedel.beyondborders.ui.places.visaFilters

/**
 * The passport: every place, searchable, with the counts that make the tracking
 * feel like it is going somewhere.
 *
 * Each row carries two independent toggles rather than one cycling control. Bulk
 * entry (fifty countries on first run) is the dominant use, and "tap Been on the
 * row" is one unambiguous gesture where a cycling control would need two taps and
 * a moment of thought.
 *
 * Two modes share the screen — where I have been, and where this passport lets me go.
 * They are the same 252 places under two questions, and the search box is shared on
 * purpose: looking up Greenland and then asking what it wants should not mean typing
 * it twice.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PassportScreen(
    viewModel: PlacesViewModel,
    openStats: Boolean? = null,
    onStatsConsumed: () -> Unit = {},
    showCountry: ShowCountryRequest? = null,
    onShowCountryConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val stampedRows by viewModel.rowsStamped.collectAsStateWithLifecycle()
    val rowsByKey = stampedRows.rows
    val stats by viewModel.stats.collectAsStateWithLifecycle()
    // The stats detail popup needs a name and a status per code in a bucket, and
    // neither lives on [ContinentStat]/[RegionStat]/[NamedGroupStat] — just the
    // code set. Looked up against the full registry rather than [rows], which is
    // already filtered by query/status and would drop codes the popup still needs.
    val places by viewModel.places.collectAsStateWithLifecycle()
    val vaccines by viewModel.vaccines.collectAsStateWithLifecycle()
    val statuses by viewModel.statuses.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val partnerAvailable by viewModel.partnerAvailable.collectAsStateWithLifecycle()
    val partnerMode by viewModel.partnerMode.collectAsStateWithLifecycle()
    val partnerSources by viewModel.partnerSources.collectAsStateWithLifecycle()
    val grouping by viewModel.grouping.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val rows = remember(rowsByKey, grouping, locale) {
        sortSectionsByLabel(rowsByKey, grouping) { geoNameText(it).asString(context) }
    }
    val statusFilter by viewModel.statusFilter.collectAsStateWithLifecycle()
    val mode by viewModel.mode.collectAsStateWithLifecycle()
    val visa by viewModel.visa.collectAsStateWithLifecycle()
    val secondVisa by viewModel.secondVisa.collectAsStateWithLifecycle()
    val ownVisa by viewModel.ownVisa.collectAsStateWithLifecycle()
    val ownSecondVisa by viewModel.ownSecondVisa.collectAsStateWithLifecycle()
    val stampedVisaRows by viewModel.visaRowsStamped.collectAsStateWithLifecycle()
    val visaRows = stampedVisaRows.rows
    val visaFilter by viewModel.visaFilter.collectAsStateWithLifecycle()
    val wishlistOnly by viewModel.wishlistOnly.collectAsStateWithLifecycle()
    val selectedCode by viewModel.selectedCode.collectAsStateWithLifecycle()
    val wishlistEasyText by viewModel.wishlistEasyText.collectAsStateWithLifecycle()
    val nationality by viewModel.nationality.collectAsStateWithLifecycle()
    val expiryEntries by viewModel.expiryEntries.collectAsStateWithLifecycle()
    // Read per composition: a screen left open past midnight updates on its next recomposition.
    val expiryAlerts = expiryAlerts(expiryEntries, LocalDate.now())
    val passportNames by viewModel.passportNames.collectAsStateWithLifecycle()
    val englishPassportNames by viewModel.englishPassportNames.collectAsStateWithLifecycle()
    // Same test as the map's nudge pill (see mapLegendKind), so the two prompts for
    // "nothing marked yet" appear and disappear together.
    val noMarks = stats.been == 0 && stats.wishlist == 0
    var showQuickAdd by rememberSaveable { mutableStateOf(false) }
    var showNextTrip by rememberSaveable { mutableStateOf(false) }
    // Derived from an asset that is read once, so a flow would be a subscription to
    // something that never changes twice.
    val filters = remember(visa, secondVisa) { visaFilters(visa, secondVisa) }
    // Persisted, and prefixed with the grouping's name, so a header collapsed by
    // continent survives closing the app but does not carry over, by coincidence
    // of the same string, into region or A-Z grouping.
    val collapsedHeaders by viewModel.collapsedHeaders.collectAsStateWithLifecycle()
    val seenAchievements by viewModel.seenAchievements.collectAsStateWithLifecycle()

    // Transient: which continent/region a place belongs to never needs to survive
    // a process death the way a preference would, so this is rememberSaveable
    // rather than anything in SettingsStore.
    var showStatsDetail by rememberSaveable { mutableStateOf(false) }

    // A widget tap says where to land, not just "open stats": a tap aimed at the list
    // has to close a stats screen the app was left on, so false is a command too. Null
    // means no tap is pending. The LaunchedEffect handles a tap arriving while the
    // screen is already composed; seeding from openStats would conflict.
    LaunchedEffect(openStats) {
        openStats?.let {
            showStatsDetail = it
            onStatsConsumed()
        }
    }

    // A "show this country" request lands on the list, never on a stats screen the app
    // was left on. The scroll itself waits below for the list to exist.
    // A plain guarded write, not an effect: an effect runs after the first frame, which
    // would draw the restored stats screen once before the list.
    // Once per request: the request stays pending for the wait and the scroll (about two
    // seconds), and a stats card tapped after landing must stay open. The holder is not
    // state, so reading it never recomposes; it is cleared when the root consumes the request.
    val closedForRequest = remember { arrayOfNulls<ShowCountryRequest>(1) }
    if (showCountry == null) {
        closedForRequest[0] = null
    } else if (closedForRequest[0] !== showCountry) {
        closedForRequest[0] = showCountry
        if (showStatsDetail) showStatsDetail = false
    }

    // Shared by both modes, since the fast-scroll overlay below reads from whichever
    // one is on screen: a rememberSaveable would restore a scroll offset that no
    // longer matches the rows after a mode switch, so this is deliberately plain.
    // Declared above the stats early return so leaving and re-entering the stats
    // detail does not throw the list's scroll position away with the composition slot.
    val listState = rememberLazyListState()

    // A different mode or filter is a different list, so the old offset points at nothing
    // meaningful. The first run is skipped so a return to this tab (or from the stats detail)
    // keeps its position; the flag is per composition, which is exactly that boundary.
    var scrollResetArmed by remember { mutableStateOf(false) }
    LaunchedEffect(mode, statusFilter, visaFilter, wishlistOnly) {
        if (scrollResetArmed) listState.scrollToItem(0) else scrollResetArmed = true
    }

    if (showStatsDetail) {
        // Not a real back-stack entry — just this boolean — so without this the
        // system back gesture has nothing here to intercept and falls through to
        // exiting the app instead of closing the detail screen.
        BackHandler { showStatsDetail = false }
        // Fades in on entry. The way back stays a cut: the list below is only composed once
        // this early return is gone, so there is nothing to cross-fade it with.
        val enterState = remember { MutableTransitionState(false).apply { targetState = true } }
        AnimatedVisibility(
            visibleState = enterState,
            enter = fadeIn(tween(Motion.DurationShort, easing = Motion.Easing)),
            exit = ExitTransition.None,
        ) {
        StatsScreen(
            stats = stats,
            places = places,
            statuses = statuses,
            seenAchievements = seenAchievements,
            onSeenAchievements = viewModel::setSeenAchievements,
            onBack = { showStatsDetail = false },
            ownVisa = ownVisa,
            ownSecondVisa = ownSecondVisa,
            passportNames = passportNames,
            modifier = modifier,
        )
        }
        return
    }

    // One entry per item this LazyColumn actually emits, in emission order, so a raw
    // firstVisibleItemIndex can be turned back into "which header is this" for the
    // overlay. Built to mirror the two item-emission loops below exactly, including
    // the leading non-header items (which read as null) and, for the travel list,
    // the collapse skip.
    // Remembered, not rebuilt per composition: this walks all 252 rows calling
    // sectionHeader on each, which is not something to redo while a finger is down.
    val headerSlots = remember(mode, visa == null, visaRows, rows, grouping, collapsedHeaders, query, nationality == null, noMarks, partnerAvailable) {
        passportHeaderSlots(
            mode, visa == null, partnerAvailable, nationality == null, noMarks,
            visaRows, rows, grouping, collapsedHeaders, query,
        )
    }

    // Rows fill in asynchronously, so the target index is looked up from live state inside
    // snapshotFlow and waited for, with a timeout so an absent country (no visa data, no
    // passport) can never leave the request pending. Either way it is consumed.
    // Everything here is read live and the rows come from the stamped lists themselves, not
    // from `rows`/`visaRows`/`headerSlots`: those are plain values of the last composition, and
    // the flow can re-run after a stamp flips but before the next recomposition, which would pair
    // a settled verdict with the previous (still filtered) list.
    val rowIndexOf by rememberUpdatedState { request: ShowCountryRequest ->
        showCountryIndex(
            request, mode, stampedRows, stampedVisaRows, grouping, collapsedHeaders, query,
            sortTravel = { sortSectionsByLabel(it, grouping) { place -> geoNameText(place).asString(context) } },
            headerSlotsFor = { travelRows, visaRowList ->
                passportHeaderSlots(
                    mode, visa == null, partnerAvailable, nationality == null,
                    stats.been == 0 && stats.wishlist == 0,
                    visaRowList, travelRows, grouping, collapsedHeaders, query,
                )
            },
        )
    }
    LaunchedEffect(showCountry) {
        val request = showCountry ?: return@LaunchedEffect
        // Consumed in a finally: a cancelled scroll (the user's own touch, leaving the
        // tab) must not leave the request to replay on a later visit.
        try {
            val index = withTimeoutOrNull(2_000) {
                val first = snapshotFlow { rowIndexOf(request) }.filterNotNull().first()
                // The index describes the stamped lists, but the LazyColumn lays out a frame
                // later (a filter reset by the jump changes the item count), so scrolling now
                // could clamp to the old list. Let two frames pass, re-resolve against live
                // state, then wait until the list actually holds that row. The surrounding
                // timeout keeps all of this from hanging.
                withFrameNanos { }
                withFrameNanos { }
                val settled = rowIndexOf(request) ?: first
                snapshotFlow { listState.layoutInfo.totalItemsCount }.first { listHoldsRow(it, settled) }
                settled
            }
            if (index != null) listState.animateScrollToItem(scrollTargetFor(index))
        } finally {
            onShowCountryConsumed()
        }
    }

    Box(modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item("mode") {
            // Only shown when the visa asset is available: with no visa asset the
            // second mode has nothing to say, and tabs that land on an apology
            // are worse than one tab's worth of function.
            if (visa != null) {
                PrimaryTabRow(
                    selectedTabIndex = PassportMode.entries.indexOf(mode),
                ) {
                    PassportMode.entries.forEachIndexed { index, option ->
                        Tab(
                            selected = option == mode,
                            onClick = { viewModel.setMode(option) },
                            text = { ShrinkToFitTabLabel(option.text.asString()) },
                        )
                    }
                }
            }
        }

        if (mode == PassportMode.VISA) {
            visaSection(
                visa = visa,
                secondVisa = secondVisa,
                placesTotal = places.size,
                rows = visaRows,
                filter = visaFilter,
                filters = filters,
                wishlistOnly = wishlistOnly,
                wishlistEmpty = statuses.values.none { it == PlaceStatus.WISHLIST },
                onWishlistOnly = viewModel::setWishlistOnly,
                onNextTrip = { showNextTrip = true },
                query = query,
                // The same selection the map's card uses. Sharing it is what makes a
                // row you opened here the country still selected when you switch to
                // the map, rather than two ideas of "the place I am looking at".
                selectedCode = selectedCode,
                onQuery = viewModel::setQuery,
                onFilter = viewModel::setVisaFilter,
                onSelect = viewModel::selectFromList,
                combinedRequirementOf = viewModel::combinedRequirementOf,
                partnerAvailable = partnerAvailable,
                partnerMode = partnerMode,
                onPartnerMode = viewModel::setPartnerMode,
                partnerSources = partnerSources,
                expiryAlerts = expiryAlerts,
                passportNames = passportNames,
                vaccines = vaccines,
            )
            return@LazyColumn
        }

        // No passport yet (the welcome screen was skipped): the "Where I can go" tab and
        // the map's visa lens are absent without it, so say why instead of leaving
        // them to be hunted for.
        if (nationality == null) {
            item("passport-prompt") {
                InfoCard(
                    title = stringResource(R.string.passport_pick_title),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    PassportPickerButton(
                        selected = null,
                        names = passportNames,
                        englishNames = englishPassportNames,
                        onSelect = viewModel::setNationality,
                    )
                }
            }
        }

        if (noMarks) {
            item("start") {
                InfoCard(
                    title = stringResource(R.string.passport_start_title),
                    body = stringResource(R.string.passport_start_body),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Button(onClick = { showQuickAdd = true }) {
                        Text(stringResource(R.string.map_quick_add))
                    }
                }
            }
        }

        item("stats") {
            StatsCard(
                stats = stats,
                wishlistEasyText = wishlistEasyText,
                onClick = { showStatsDetail = true },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }

        item("controls") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                SearchField(
                    query = query,
                    onQuery = viewModel::setQuery,
                    label = stringResource(R.string.passport_search_places),
                    grouping = grouping,
                    onGrouping = viewModel::setGrouping,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                // Five filters do not fit across a 360 dp phone, so this row
                // scrolls, as the visa mode's does: the chips are a single flat set
                // where a second wrapped line would imply a grouping that isn't
                // there, and "All" staying put on the left is what makes the
                // overflow discoverable.
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = filter == statusFilter,
                            onClick = { viewModel.setStatusFilter(filter) },
                            label = { Text(filter.text.asString()) },
                        )
                    }
                }
            }
        }

        if (rows.isEmpty()) {
            item("empty") {
                // The registry loads once, asynchronously, into an initially-empty
                // flow (see PlacesViewModel.allPlaces): an empty [places] is that
                // startup window, not a real zero, so it reads as "loading" rather
                // than the flat "nothing matches" a query or filter earns.
                val loading = places.isEmpty()
                EmptyPlacesState(
                    message = passportEmptyMessage(loading, query, statusFilter).asString(),
                    showClear = !loading && canClearPassportFilter(query, statusFilter),
                    onClear = {
                        viewModel.setQuery("")
                        viewModel.setStatusFilter(StatusFilter.ALL)
                    },
                )
            }
        }

        // A search that matches something inside a collapsed section would hide
        // its own result, so a query in progress ignores the collapse state
        // entirely rather than making the user remember to expand first.
        val effectiveCollapsed = if (query.isBlank()) collapsedHeaders else emptySet()
        var lastHeader: String? = null
        rows.forEach { row ->
            // Derived next to the sort rather than here: the header letter and the
            // ordering have to be the same answer, and the key has to stay unique.
            val header = sectionHeader(row.place, grouping)
            val collapseKey = "${grouping.name}:$header"
            if (header != lastHeader) {
                lastHeader = header
                // No animateItem on a pinned header, unlike the rows: a placement
                // animation and the pin both want to own the header's offset, so the
                // two chase each other for the length of every fling. It buys nothing
                // either way — a re-grouping gives the headers new keys, which is a
                // swap rather than the reorder animateItem exists to animate.
                stickyHeader("header-$header", contentType = "header") {
                    SectionHeader(
                        text = sectionHeaderLabel(header),
                        collapsed = collapseKey in effectiveCollapsed,
                        onClick = { viewModel.toggleHeaderCollapsed(grouping, header) },
                    )
                }
            }
            if (collapseKey in effectiveCollapsed) return@forEach
            item(row.place.code, contentType = "row") {
                PlaceListRow(
                    row = row,
                    onSet = { target ->
                        viewModel.vibrate()
                        viewModel.setStatus(row.place.code, target)
                    },
                    modifier = with(Motion) { animateItemMotion() },
                )
            }
        }
    }

    // Continent and Region sections aren't addressable by a letter, so the rail is
    // absent rather than disabled outside A-Z grouping. Visa mode has no grouping of
    // its own at all — its headers are requirement categories, not letters — so this
    // reads as "grouping is ALPHABETICAL" being a travel-list-only state in practice,
    // even though the check below is the same [grouping] both modes share.
    if (mode != PassportMode.VISA && grouping == Grouping.ALPHABETICAL) {
        AzRail(
            listState = listState,
            headerSlots = headerSlots,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
    if (showQuickAdd) QuickAddDialog(viewModel, onDismiss = { showQuickAdd = false })
    if (showNextTrip) NextTripDialog(
        wishlist = places.filter { statuses[it.code] == PlaceStatus.WISHLIST },
        requirementOf = { viewModel.combinedRequirementOf(it)?.winner },
        requirementsKey = listOf(visa, secondVisa),
        onDismiss = { showNextTrip = false },
    )
    }
}

/**
 * What the travel list's empty state should say.
 *
 * [loading] stands in for "the registry has not populated [PlacesViewModel.places]
 * yet" — a real zero at this screen only ever happens for a moment on cold start,
 * so an empty backing list is read as loading rather than as "no places exist".
 * A query names itself because "Nothing matches" is the same string whether the
 * cause is a typo or day-one before the asset has loaded, and only one of those
 * is worth a "Clear" button.
 */
internal fun passportEmptyMessage(loading: Boolean, query: String, statusFilter: StatusFilter): UiText =
    when {
        loading -> UiText.Res(R.string.passport_loading)
        query.isNotBlank() -> UiText.Res(R.string.passport_no_match_query, query)
        statusFilter != StatusFilter.ALL -> UiText.Res(R.string.passport_no_match_filter, statusFilter.text)
        else -> UiText.Res(R.string.passport_nothing_matches)
    }

/** A "Clear" affordance only makes sense once there is something to clear. */
internal fun canClearPassportFilter(query: String, statusFilter: StatusFilter): Boolean =
    query.isNotBlank() || statusFilter != StatusFilter.ALL

/**
 * A header slot key shown as text. Keys are stable (the uninhabited constant, a
 * [VisaCategory] name, or a letter); only here, at draw time, do they become wording.
 */
@Composable
internal fun sectionHeaderLabel(key: String): String =
    if (key == UNINHABITED_HEADER) stringResource(R.string.places_section_uninhabited)
    else VisaCategory.entries.firstOrNull { it.name == key }?.let { stringResource(it.labelRes) }
        ?: geoNameRes(key)?.let { stringResource(it) } ?: key

/**
 * Material's "sort" glyph (three bars, shortest last), drawn here because the project
 * only depends on the core icon set, which doesn't have it. Lazy so building the vector
 * never runs as part of this file's class initialisation.
 */
internal val SortIcon: ImageVector by lazy {
    ImageVector.Builder("Sort", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 18f); horizontalLineToRelative(6f); verticalLineToRelative(-2f); horizontalLineTo(3f); close()
            moveTo(3f, 6f); verticalLineToRelative(2f); horizontalLineToRelative(18f); verticalLineTo(6f); close()
            moveTo(3f, 13f); horizontalLineToRelative(12f); verticalLineToRelative(-2f); horizontalLineTo(3f); close()
        }
    }.build()
}

/**
 * A tab label that stays on one line: when the text is wider than the tab it is shrunk in steps
 * (down to [TabLabelMinScale]) until it fits. Below that floor, which only happens at very large
 * system font sizes, it wraps to two centred lines instead of becoming unreadable. The shrink is
 * driven by the layout result of this same Text (didOverflowWidth), and the Text is always composed,
 * so there is no gate that could wait on a measurement.
 */
@androidx.compose.runtime.Composable
private fun ShrinkToFitTabLabel(text: String) {
    var scale by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableFloatStateOf(1f) }
    val base = androidx.compose.material3.LocalTextStyle.current.fontSize
    // Wrap only once the label has overflowed AT the floor; reaching the floor alone proves nothing.
    var wrap by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.material3.Text(
        text,
        fontSize = if (base.isSpecified) base * scale else base,
        maxLines = if (wrap) 2 else 1,
        softWrap = wrap,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        onTextLayout = {
            if (!wrap && it.didOverflowWidth) {
                if (scale <= TabLabelMinScale) wrap = true else scale = maxOf(TabLabelMinScale, scale * 0.92f)
            }
        },
    )
}

private const val TabLabelMinScale = 0.75f
