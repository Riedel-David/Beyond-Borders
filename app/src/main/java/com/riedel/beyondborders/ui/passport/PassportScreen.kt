package com.riedel.beyondborders.ui.passport

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.animation.core.animateFloatAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.Motion
import com.riedel.beyondborders.ui.ExpandChevron
import com.riedel.beyondborders.data.visa.VisaCategory
import com.riedel.beyondborders.ui.visa.PassportPickerButton
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.places.UNINHABITED_HEADER
import com.riedel.beyondborders.ui.places.geoNameRes
import com.riedel.beyondborders.ui.places.geoNameText
import com.riedel.beyondborders.ui.places.VisaRow
import com.riedel.beyondborders.ui.places.sortSectionsByLabel
import kotlinx.coroutines.delay
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.ui.places.Grouping
import com.riedel.beyondborders.ui.places.expiryAlerts
import java.time.LocalDate
import com.riedel.beyondborders.ui.places.PlaceRow
import com.riedel.beyondborders.ui.places.PassportMode
import com.riedel.beyondborders.ui.places.PlacesViewModel
import com.riedel.beyondborders.ui.places.StatusFilter
import com.riedel.beyondborders.ui.places.TravelStats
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
                            text = { Text(option.text.asString()) },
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
        onDismiss = { showNextTrip = false },
    )
    }
}

/**
 * The one search box both modes use.
 *
 * Shared state, not just a shared look: typing "greenland" and then asking what it
 * wants should not mean typing it again. Only the label changes, because the two modes
 * are searching the same 252 places for different reasons.
 *
 * The trailing controls vary: the travel mode gets a sort button (grouping choice),
 * the visa mode stays plain with only the clear-query X.
 */
@Composable
internal fun SearchField(
    query: String,
    onQuery: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    grouping: Grouping? = null,
    onGrouping: ((Grouping) -> Unit)? = null,
) {
    // A filled pill rather than an outlined field: it reads as "search" at a glance and
    // sits quietly above the list. Built from BasicTextField so the 48 dp height is real
    // (TextField carries a 56 dp minimum), with the label as placeholder and a11y label.
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var dropdownExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            // Highest, not High: the map's search Card is surfaceContainerHigh, and a
            // pill in the same colour would be invisible there.
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            // Tap anywhere on the pill, not just on the text, focuses the field.
            .clickable(interactionSource = null, indication = null) { focusRequester.requestFocus() }
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Filled.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                // Cleared semantics: the placeholder is only a visual hint; the field's
                // own label (below) is what TalkBack reads, so it is not announced twice.
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focusManager.clearFocus()
                    keyboard?.hide()
                }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        }
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQuery("") }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.search_clear))
            }
        }
        // The sort button: only present in travel mode, where [grouping] and [onGrouping]
        // are both provided. Opens a dropdown menu with the three grouping options.
        if (grouping != null && onGrouping != null) {
            Box {
                val groupingName = stringResource(
                    when (grouping) {
                        Grouping.CONTINENT -> R.string.passport_group_continent
                        Grouping.REGION -> R.string.passport_group_region
                        Grouping.ALPHABETICAL -> R.string.passport_group_alphabetical
                    }
                )
                IconButton(
                    onClick = { dropdownExpanded = true },
                    // "Group list, Continent": the button's name alone does not say what the list is grouped by now.
                    modifier = Modifier.semantics { stateDescription = groupingName },
                ) {
                    Icon(SortIcon, contentDescription = stringResource(R.string.passport_group_list))
                }
                DropdownMenu(
                    expanded = dropdownExpanded,
                    onDismissRequest = { dropdownExpanded = false },
                ) {
                    val groupings = listOf(
                        Grouping.CONTINENT to R.string.passport_group_continent,
                        Grouping.REGION to R.string.passport_group_region,
                        Grouping.ALPHABETICAL to R.string.passport_group_alphabetical,
                    )
                    groupings.forEach { (option, labelRes) ->
                        DropdownMenuItem(
                            text = { Text(stringResource(labelRes)) },
                            onClick = {
                                onGrouping(option)
                                dropdownExpanded = false
                            },
                            leadingIcon = if (option == grouping) {
                                { Icon(Icons.Filled.Check, contentDescription = null) }
                            } else null,
                        )
                    }
                }
            }
        } else if (query.isEmpty()) {
            // No sort button and no clear X: pad the end to keep the field's content
            // centred where it was.
            Spacer(Modifier.width(16.dp))
        }
    }
}


@Composable
private fun SectionHeader(text: String, collapsed: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val stateText = stringResource(if (collapsed) R.string.passport_state_collapsed else R.string.passport_state_expanded)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            // 48 dp minimum touch target; the content stays centred so the label sits
            // where it did.
            .heightIn(min = 48.dp)
            .semantics { stateDescription = stateText }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        ExpandChevron(!collapsed)
    }
}

@Composable
private fun ScrubPill(text: String, railWidthDp: Dp, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.padding(end = railWidthDp + 12.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shadowElevation = 2.dp,
    ) {
        Box(
            modifier = Modifier.size(ScrubPillSizeDp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text.uppercase(),
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}

// Rail container width, used to position both the container and the scrub pill.
private val RailWidthDp = 28.dp

// Scrub pill size, used for drawing and positioning arithmetic.
private val ScrubPillSizeDp = 48.dp

/**
 * The A-Z index rail: a letter per distinct header the alphabetically-grouped list
 * actually emits (see [railLabels]), tap or drag to jump there. Shared between the
 * travel list and the visa list through [headerSlots] the same way [FastScrollOverlay]
 * is — this composable does not know or care which list is on screen.
 *
 * Scrubbing moves [listState] with [LazyListState.scrollToItem], not the animated
 * version: an animation per finger movement would fight the gesture and lag behind it,
 * where a jump is supposed to read as instant. The letter-under-finger pill is a
 * separate composable to the left of the rail, visible only while a finger is on the
 * rail; [FastScrollOverlay] is suppressed during a scrub so the two never appear at
 * once.
 *
 * Every read of [listState] and every bit of scrub state (the finger's row, the
 * touched letter, the target index) lives in `remember`/`mutableStateOf` local to this
 * composable, not in [PassportScreen]'s scope: a state read up in [PassportScreen] would
 * recompose the whole screen, re-running the `LazyColumn` content lambda over all 252
 * rows, on every frame a finger moves across the rail.
 *
 * Excluded from TalkBack ([clearAndSetSemantics]) on purpose: 26 letters cannot each
 * carry a 48 dp touch target the way the rest of this screen does, and a rail TalkBack
 * can reach only as 26 sub-minimum nodes is worse than one it cannot reach at all. A
 * TalkBack user still has the pinned section headers, which are already announced and
 * already work — don't "fix" this by giving the rail real semantics.
 */
@Composable
private fun AzRail(
    listState: LazyListState,
    headerSlots: List<String?>,
    modifier: Modifier = Modifier,
) {
    val labels = remember(headerSlots) { railLabels(headerSlots) }
    if (labels.isEmpty()) return

    val density = LocalDensity.current
    val verticalPaddingPx = with(density) { 8.dp.toPx() }
    val pillHeightPx = with(density) { ScrubPillSizeDp.roundToPx() }

    // -1 means "no jump pending". The effect below resets it once consumed, so a second
    // jump to the same section (touch, scroll away, touch again) is a real change of
    // value rather than an equal assignment the effect would never see. A finger dwelling
    // inside one letter's band is kept from re-issuing the jump by the label check in
    // the gesture loop.
    var targetIndex by remember { mutableIntStateOf(-1) }
    var touchedLabel by remember { mutableStateOf<String?>(null) }
    var touchY by remember { mutableFloatStateOf(0f) }
    var surfaceTopInBox by remember { mutableFloatStateOf(0f) }
    var boxHeight by remember { mutableIntStateOf(0) }

    // The rail only earns its place over the row content while the list is actually
    // moving (or a finger is on the rail itself) — otherwise it permanently covers the
    // Want chip of whichever row lands under it. 600ms linger after settling, so a tap
    // right after a fling still lands on a visible rail.
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(listState.isScrollInProgress, touchedLabel) {
        if (listState.isScrollInProgress || touchedLabel != null) {
            visible = true
        } else {
            delay(600)
            visible = false
        }
    }

    LaunchedEffect(targetIndex) {
        if (targetIndex >= 0) {
            listState.scrollToItem(targetIndex)
            targetIndex = -1
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(Motion.DurationShort, easing = Motion.Easing)),
        exit = fadeOut(tween(Motion.DurationShort, easing = Motion.Easing)),
        modifier = modifier,
    ) {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .padding(end = 8.dp)
            .onSizeChanged { boxHeight = it.height },
        contentAlignment = Alignment.CenterEnd,
    ) {
        // Scrub pill: visible only while a finger is on the rail, tracks the finger's
        // vertical position, shows the letter under it. Positioned to the left of the
        // rail with a 12 dp gap. No fade-in animation: it must appear instantly.
        // Aligned TopEnd so offset is measured from the Box's top, not from the
        // CenterEnd alignment the Box applies by default.
        if (touchedLabel != null && boxHeight > 0) {
            val pillY = surfaceTopInBox + verticalPaddingPx + touchY - pillHeightPx / 2f
            val clampedPillY = if (boxHeight >= pillHeightPx) {
                pillY.coerceIn(0f, (boxHeight - pillHeightPx).toFloat())
            } else {
                0f
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, clampedPillY.toInt()) }
                    .clearAndSetSemantics {},
            ) {
                ScrubPill(
                    text = sectionHeaderLabel(touchedLabel!!),
                    railWidthDp = RailWidthDp,
                )
            }
        }

        // Rail container: pill-shaped surface, 28 dp wide, 8 dp vertical padding inside.
        // onPlaced measures the Surface's position within the Box (not the Column's
        // position within the Surface), so surfaceTopInBox is in the Box's coordinate space.
        Surface(
            modifier = Modifier
                .width(RailWidthDp)
                .onPlaced { surfaceTopInBox = it.positionInParent().y },
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .clearAndSetSemantics {}
                    .pointerInput(labels, headerSlots) {
                        fun letterAt(y: Float): String {
                            val i = (y / size.height * labels.size)
                                .toInt()
                                .coerceIn(0, labels.size - 1)
                            return labels[i]
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val pointerId = down.id
                            var pressed = true
                            var label = letterAt(down.position.y)
                            touchedLabel = label
                            touchY = down.position.y
                            railTargetIndex(headerSlots, label)?.let { targetIndex = it }
                            while (pressed) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId }
                                if (change == null) break
                                pressed = change.pressed
                                if (pressed) {
                                    val newLabel = letterAt(change.position.y)
                                    touchY = change.position.y
                                    if (newLabel != label) {
                                        label = newLabel
                                        touchedLabel = label
                                        railTargetIndex(headerSlots, label)?.let { targetIndex = it }
                                    }
                                    change.consume()
                                }
                            }
                            touchedLabel = null
                        }
                    },
                verticalArrangement = Arrangement.Center,
            ) {
                labels.forEach { label ->
                    val touched = label == touchedLabel
                    Text(
                        text = sectionHeaderLabel(label).take(1).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (touched) FontWeight.Bold else FontWeight.Normal,
                        color = if (touched) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(16.dp),
                    )
                }
            }
        }
    }
    }
}

/**
 * One entry per item the Passport `LazyColumn` emits, in emission order: the section's header
 * label on a header item, null on every other (the leading mode/search/filter items and the rows).
 * Mirrors the emission loops of `PassportScreen`, so a raw item index can be turned back into
 * "which header is this", and so a country's row index can be found by counting.
 */
internal fun passportHeaderSlots(
    mode: PassportMode,
    visaMissing: Boolean,
    partnerAvailable: Boolean,
    noNationality: Boolean,
    noMarks: Boolean,
    visaRows: List<VisaRow>,
    rows: List<PlaceRow>,
    grouping: Grouping,
    collapsedHeaders: Set<String>,
    query: String,
): List<String?> = if (mode == PassportMode.VISA) {
    buildList {
        add(null) // "mode"
        if (visaMissing) {
            add(null) // "visa-missing"
        } else {
            add(null) // "visa-summary"
            if (partnerAvailable) add(null) // "visa-partner"
            add(null) // "visa-search"
            add(null) // "visa-filters"
            if (visaRows.isEmpty()) add(null) // "visa-empty"
            addAll(visaHeaderCategorySlots(visaRows).map { it?.name })
        }
    }
} else {
    buildList {
        add(null) // "mode"
        if (noNationality) add(null) // "passport-prompt"
        if (noMarks) add(null) // "start"
        add(null) // "stats"
        add(null) // "controls"
        if (rows.isEmpty()) add(null) // "empty"
        addAll(travelHeaderSlots(rows, grouping, collapsedHeaders, query))
    }
}

/**
 * One entry per item [PassportScreen]'s travel-mode `rows.forEach` loop emits into
 * the shared `LazyColumn`, in the same order — including the header/collapse skip —
 * so [PassportScreen] can turn a raw `LazyListState.firstVisibleItemIndex` back into
 * "which section is this" for the fast-scroll overlay, without a second source of
 * truth for what that loop already decides.
 */
internal fun travelHeaderSlots(
    rows: List<PlaceRow>,
    grouping: Grouping,
    collapsedHeaders: Set<String>,
    query: String,
): List<String?> {
    val effectiveCollapsed = if (query.isBlank()) collapsedHeaders else emptySet()
    val slots = mutableListOf<String?>()
    var lastHeader: String? = null
    rows.forEach { row ->
        val header = sectionHeader(row.place, grouping)
        val collapseKey = "${grouping.name}:$header"
        if (header != lastHeader) {
            lastHeader = header
            slots += header
        }
        if (collapseKey in effectiveCollapsed) return@forEach
        slots += header
    }
    return slots
}

@Composable
private fun PlaceListRow(row: PlaceRow, onSet: (PlaceStatus) -> Unit, modifier: Modifier = Modifier) {
    val name = row.place.name
    val status = row.status
    var open by remember { mutableStateOf(false) }
    var menuStatus by remember { mutableStateOf(status) }
    val currentOnSet by rememberUpdatedState(onSet)
    val apply: (StatusAction) -> Unit = { action ->
        currentOnSet(statusTargetFor(action, status))
    }
    val statusText = statusLabelRes(status)?.let { stringResource(it) }
        ?: stringResource(R.string.passport_status_unset)
    val description = stringResource(R.string.passport_status_chip_desc, name, statusText)
    val changeStatus = stringResource(R.string.passport_change_status)
    val markBeen = stringResource(R.string.passport_mark_been, name)
    val markLived = stringResource(R.string.passport_mark_lived, name)
    val markWant = stringResource(R.string.passport_mark_want, name)
    val clear = stringResource(R.string.passport_clear_status, name)
    val actions = remember(status, markBeen, markLived, markWant, clear) {
        StatusAction.entries.map { action ->
            // The marked entry's action is the clear: tapping it again writes NONE.
            val label = when {
                isCurrent(action, status) -> clear
                action == StatusAction.BEEN -> markBeen
                action == StatusAction.LIVED -> markLived
                else -> markWant
            }
            CustomAccessibilityAction(label) { apply(action); true }
        }
    }
    fun openMenu() {
        menuStatus = status
        open = true
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            // One focus stop per row: name + status, the mark/clear actions, and a click
            // that opens the same menu the chip does.
            .clearAndSetSemantics {
                contentDescription = description
                customActions = actions
                onClick(label = changeStatus) { openMenu(); true }
            }
            .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlagThumb(row.place.code)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            // Up to two lines: the chip is one compact control now, so a long name has
            // room to wrap instead of losing its tail at 1.3x font scale.
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // Sovereign is shown only where it adds information: "Greenland
            // (Denmark)" is useful, "France (France)" is noise.
            if (row.place.sovereign != name) {
                Text(
                    row.place.sovereign,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        StatusChip(
            status = status,
            open = open,
            menuStatus = menuStatus,
            onOpen = ::openMenu,
            onDismiss = { open = false },
            onAction = { open = false; apply(it) },
        )
    }
}

@Composable
private fun InfoCard(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    action: @Composable () -> Unit,
) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (body != null) {
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            action()
        }
    }
}

/** The empty state for the travel list: a loading spinner has nothing to spin
 * against here, so this is just the message plus, when a query or filter is the
 * cause, one tap to get back to the full 252. */
@Composable
private fun EmptyPlacesState(
    message: String,
    showClear: Boolean,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(24.dp)) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (showClear) {
            TextButton(onClick = onClear, contentPadding = PaddingValues(vertical = 4.dp)) {
                Text(stringResource(R.string.passport_clear))
            }
        }
    }
}

@Composable
private fun StatsCard(
    stats: TravelStats,
    wishlistEasyText: UiText?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardAction = stringResource(R.string.passport_card_action)
    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            // A click label rather than a contentDescription override: the card's
            // own lines (the continent count, coverage, nudge...) still need to be
            // heard, this only names what the tap does, in place of the removed
            // "Tap for continents..." caption.
            .semantics {
                // action = null: the Card's own click stays the action, this only names it.
                onClick(label = cardAction, action = null)
            },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.weight(1f)) {
                    Text(
                        // been, not visited: a place you have lived in is a place you
                        // have been, so promoting one must never shrink this number.
                        "${stats.been}",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "  " + pluralStringResource(R.plurals.passport_card_total, stats.total, stats.total, stats.percent),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                // An affordance nobody reads is not an affordance — a trailing
                // chevron instead of the old "Tap for continents..." caption.
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                buildString {
                    append(pluralStringResource(R.plurals.passport_card_continents, stats.continents.size, stats.continentsTouched, stats.continents.size))
                    // Each clause appears only when it has something to say, so the
                    // line stays short for someone who only ever taps "Been".
                    if (stats.lived > 0) append(" · ").append(stringResource(R.string.passport_card_lived, stats.lived))
                    if (stats.wishlist > 0) append(" · ").append(stringResource(R.string.passport_card_wishlist, stats.wishlist))
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Two lines that only appear once they have something worth saying:
            // the nudge needs a continent partway done, the join needs a wishlist.
            if (stats.coverageText != null) {
                Text(
                    stats.coverageText.asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (stats.nudgeText != null) {
                Text(
                    stats.nudgeText.asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (wishlistEasyText != null) {
                Text(
                    wishlistEasyText.asString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            // A labelled way in to the Statistics screen, so the card does not read as
            // the passport's own summary. Not a button of its own: the whole card is the
            // click target and this row only names where it leads (48 dp tall to match).
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.passport_card_stats_link),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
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
 * The [AzRail]'s own letters: every distinct, non-null header in [headerSlots], in
 * the order the list emits them. Read back out of the same slots [FastScrollOverlay]
 * already builds rather than a hardcoded A-Z, so a letter with no places — there are
 * none among the 252, but a filtered-down list could still leave one empty — never
 * appears on the rail with nowhere to jump to.
 */
internal fun railLabels(headerSlots: List<String?>): List<String> =
    headerSlots.filterNotNull().distinct()

/**
 * The row [listState] should land on for a tap or a scrub over [label] — the first
 * slot in [headerSlots] carrying that header, which is the sticky header's own item,
 * not one of its rows. `null` when [label] names a section the list no longer has
 * (a stale label mid-recomposition, or one that was never really there).
 */
internal fun railTargetIndex(headerSlots: List<String?>, label: String): Int? =
    headerSlots.indexOf(label).takeIf { it >= 0 }

/**
 * A header slot key shown as text. Keys are stable (the uninhabited constant, a
 * [VisaCategory] name, or a letter); only here, at draw time, do they become wording.
 */
@Composable
private fun sectionHeaderLabel(key: String): String =
    if (key == UNINHABITED_HEADER) stringResource(R.string.places_section_uninhabited)
    else VisaCategory.entries.firstOrNull { it.name == key }?.let { stringResource(it.labelRes) }
        ?: geoNameRes(key)?.let { stringResource(it) } ?: key


/**
 * Material's "sort" glyph (three bars, shortest last), drawn here because the project
 * only depends on the core icon set, which doesn't have it. Lazy so building the vector
 * never runs as part of this file's class initialisation.
 */
private val SortIcon: ImageVector by lazy {
    ImageVector.Builder("Sort", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 18f); horizontalLineToRelative(6f); verticalLineToRelative(-2f); horizontalLineTo(3f); close()
            moveTo(3f, 6f); verticalLineToRelative(2f); horizontalLineToRelative(18f); verticalLineTo(6f); close()
            moveTo(3f, 13f); horizontalLineToRelative(12f); verticalLineToRelative(-2f); horizontalLineTo(3f); close()
        }
    }.build()
}
