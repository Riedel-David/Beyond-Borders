package com.riedel.beyondborders.ui.map

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.places.PassportMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.ui.Motion
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.passport.QuickAddDialog
import com.riedel.beyondborders.ui.passport.SearchField
import com.riedel.beyondborders.ui.places.PlacesViewModel
import com.riedel.beyondborders.ui.places.homeCamera
import com.riedel.beyondborders.ui.places.shouldCentreOnHome
import com.riedel.beyondborders.ui.places.shouldFlyToSelection
import com.riedel.beyondborders.ui.places.RegionMode
import com.riedel.beyondborders.ui.places.regionContent
import com.riedel.beyondborders.ui.places.combinedBandCounts
import com.riedel.beyondborders.ui.places.nextRegionMode
import com.riedel.beyondborders.ui.theme.LocalMapPalette
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.launch
import com.riedel.beyondborders.ui.places.countryCardSections
import com.riedel.beyondborders.ui.places.lacksVisaAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre

// The banner's background for a place without a flag, and the selected chip's label.
internal val BANNER_FALLBACK_COLOR = Color(0xFF1B1B1F)

/** Outlives the Map tab; see the share functions in [MapScreen]. */
// lazy: Dispatchers.Main throws on the host JVM, and a top-level initialiser would
// take every host test of this file's pure functions down with it.
private val shareScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

/**
 * The world map: one tap marks exactly one place.
 *
 * That sentence is the whole product. Other trackers key their map off a
 * country's parent, so tapping Denmark paints Greenland too. Here the map is
 * driven by [PlacesMapStyle]'s per-code filters over a registry that has no parent
 * links at all (see [Place]), so painting a neighbour is not something the code
 * could do even by accident.
 */
@Composable
fun MapScreen(
    viewModel: PlacesViewModel,
    // The root passes the Scaffold's own PaddingValues through here rather than
    // relying on WindowInsets.safeDrawing: the Scaffold is what actually knows the
    // navigation bar's height, and safeDrawing alone would not account for it once
    // the map opts out of the Scaffold's content padding to draw full-bleed.
    contentPadding: PaddingValues = PaddingValues(),
    // Tap on the selected-country card's flag: the root switches to the Passport tab in
    // the mode that matches the lens.
    onShowInList: (code: String, mode: PassportMode) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val statuses by viewModel.statuses.collectAsStateWithLifecycle()
    var showQuickAdd by rememberSaveable { mutableStateOf(false) }
    val selectedCode by viewModel.selectedCode.collectAsStateWithLifecycle()
    val stats by viewModel.stats.collectAsStateWithLifecycle()
    val visa by viewModel.visa.collectAsStateWithLifecycle()
    val secondVisa by viewModel.secondVisa.collectAsStateWithLifecycle()
    val visaBands by viewModel.visaBands.collectAsStateWithLifecycle()
    val visaNoData by viewModel.visaNoData.collectAsStateWithLifecycle()
    val lens by viewModel.visaLens.collectAsStateWithLifecycle()
    val partnerMode by viewModel.partnerMode.collectAsStateWithLifecycle()
    val partnerSources by viewModel.partnerSources.collectAsStateWithLifecycle()
    val partnerAvailable by viewModel.partnerAvailable.collectAsStateWithLifecycle()
    val partnerPassport by viewModel.partnerPassport.collectAsStateWithLifecycle()
    val regionMode by viewModel.regionMode.collectAsStateWithLifecycle()
    val regionBands by viewModel.regionBands.collectAsStateWithLifecycle()
    val places by viewModel.places.collectAsStateWithLifecycle()
    val homePassport by viewModel.homePassport.collectAsStateWithLifecycle()
    val unitSystem by viewModel.unitSystem.collectAsStateWithLifecycle()
    val vaccines by viewModel.vaccines.collectAsStateWithLifecycle()
    val palette = LocalMapPalette.current

    val controller = remember { PlacesMapController() }
    // From the configuration, not a measured size: the effect below must not wait on layout.
    val screenWidthDp = LocalConfiguration.current.screenWidthDp

    // Centre on the home country once passport, registry and map are all there. Keyed on all
    // three (mapReady is state the controller flips), never on a measured size, so it cannot
    // wait on something only the thing it gates would write. Whether to act is decided by
    // homeCameraFor, so the re-run after a tab switch rebuilds the map is a no-op.
    LaunchedEffect(homePassport, places, controller.mapReady) {
        val code = homePassport ?: return@LaunchedEffect
        val place = places.firstOrNull { it.code == code } ?: return@LaunchedEffect
        if (!controller.mapReady) return@LaunchedEffect
        val centre = shouldCentreOnHome(viewModel.homeCameraFor, code, viewModel.mapCamera)
        // Remember the passport even when skipping, so a later change in Settings still centres.
        viewModel.homeCameraFor = code
        if (!centre) return@LaunchedEffect
        val target = homeCamera(place.bounds, screenWidthDp.toDouble())
        // Saved now, not when the animation ends: leaving the tab mid-flight destroys the map
        // before its idle callback runs, and the rebuilt one would start back at the world view.
        viewModel.mapCamera = target
        controller.animateTo(target)
    }
    val selected = selectedCode?.let(viewModel::placeOf)
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    // rememberSaveable because the root disposes this screen on a tab switch (the
    // SaveableStateProvider above it restores these on return).
    // Dots and bare counts are the default; a tap expands them to chips with names.
    var counterCompact by rememberSaveable { mutableStateOf(true) }
    var visaLegendLabeled by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // Collapsed by default: Search/Visa/Regions stacking up every time made the
    // top-right corner read as clutter rather than controls. One icon expands the
    // stack on demand instead of a third-and-growing always-visible pill. A "World"
    // pill used to live here too and was dropped: pinching back out is the gesture
    // everyone already knows, so the button only cost space.
    var controlsExpanded by rememberSaveable { mutableStateOf(false) }
    // The map as it was when Share was tapped; non-null means the share sheet is open.
    var shareFrozen by remember { mutableStateOf<ShareFrozen?>(null) }
    var shareResnapping by remember { mutableStateOf(false) }
    // Local to this screen rather than hoisted: a failed share is a map-only
    // concern, and nothing else on this tab needs to post to it.
    val snackbarHostState = remember { SnackbarHostState() }
    val searchMatches = remember(places, searchQuery) { searchMapMatches(places, searchQuery) }
    val regionActive = regionMode != RegionMode.OFF
    // A tap in region mode is asking "which region is this", not "mark this
    // place" — the two questions don't share a card, so this stays local state
    // rather than [PlacesViewModel.selectedCode], which the passport also reads.
    // Only what was tapped is kept, and the card is derived from live state: saveable, so it
    // is still open, and up to date, after a jump to the passport list and back.
    var regionTapped by rememberSaveable { mutableStateOf<String?>(null) }
    var regionTappedMode by rememberSaveable { mutableStateOf(RegionMode.OFF) }
    // A tap made in the other mode shows nothing, already in the frame where the mode changes: the
    // card fading out keeps the region it had instead of switching to the new mode's.
    val regionShown = remember(regionTapped, regionTappedMode, regionMode, stats, statuses, places) {
        regionContent(regionTapped.takeIf { regionTappedMode == regionMode }, regionMode, stats, statuses, places)
    }

    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun collapseControls() {
        controlsExpanded = false
        searchOpen = false
        searchQuery = ""
        focusManager.clearFocus()
        keyboard?.hide()
    }
    val cardSlidePx = with(LocalDensity.current) { 24.dp.roundToPx() }

    // Reads the ViewModel's StateFlow.value rather than the regionMode/stats
    // collected above: this runs from a MapLibre click callback, which can fire
    // from a closure captured several recompositions ago, and .value is always
    // the live answer regardless of which composition captured this closure.
    fun tap(code: String?) {
        // A pick on the map is already in view; drop any pending request from the list.
        viewModel.mapFocusRequest = null
        // Any map tap clears the overflow panel so the map stays unobstructed. Plain
        // assignments, never a read of controlsExpanded: this runs from a MapLibre
        // callback whose closure may be several recompositions old.
        collapseControls()
        val liveMode = viewModel.regionMode.value
        if (liveMode != RegionMode.OFF) {
            regionTapped = code
            regionTappedMode = liveMode
        } else {
            viewModel.select(code)
        }
    }

    fun pickFromSearch(place: Place) {
        viewModel.vibrate()
        // Through the same path as a map tap: while region mode is on, a plain
        // select() would set a place that the region UI hides (no card, no
        // outline, no share button), leaving a selection nobody can see or clear.
        tap(place.code)
        controller.flyTo(place.bounds)
        collapseControls()
    }

    // Declared in order of priority: the last enabled handler wins, so the open panel
    // closes first, then the selection or region card.
    BackHandler(enabled = selectedCode != null || regionShown != null) {
        viewModel.select(null)
        regionTapped = null
    }
    BackHandler(enabled = controlsExpanded) { collapseControls() }

    // Share work runs in a scope that outlives this screen: the snapshot callback
    // and the caption/PNG work finish after the user may have left the Map tab, and
    // a scope cancelled with the composition dropped the share without a word.
    // [onScreen] says whether the snackbar still has a host to show on.
    var onScreen by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { onScreen = false } }

    fun reportShareFailure(retry: () -> Unit) {
        if (!onScreen) {
            Toast.makeText(context.applicationContext, resources.getString(R.string.map_share_failed), Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = resources.getString(R.string.map_share_failed),
                actionLabel = resources.getString(R.string.map_share_retry),
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) retry()
        }
    }

    // What the snapshot shows decides the legend, whichever card style is picked.
    // Only a lens that is really painting (registry loaded, no heatmap on top) counts.
    val shareInfo = remember(palette, lens, visa, secondVisa, visaNoData, regionActive) {
        ShareMapInfo(
            visitedColor = palette.visited.toArgb(),
            livedColor = palette.lived.toArgb(),
            wishlistColor = palette.wishlist.toArgb(),
            lens = if (lens && visa != null && !regionActive) {
                ShareLens(
                    bandCounts = combinedBandCounts(visa, secondVisa),
                    bandColors = VisaBand.entries.associateWith { palette.visa.colorFor(it).toArgb() },
                    noDataCount = visaNoData.size,
                    noDataColor = palette.visa.noData.toArgb(),
                )
            } else {
                null
            },
            regionActive = regionActive,
        )
    }

    fun shareCard(frozen: ShareFrozen, style: ShareCardStyle, options: ShareOptions) {
        shareScope.launch {
            runCatching { shareMapCard(context, frozen.bitmap, frozen.stats, style, options, frozen.info) }
                .onFailure { reportShareFailure { shareCard(frozen, style, options) } }
        }
    }

    fun openShareSheet() {
        // The map's snapshot callback never fires while the style is still
        // loading, which otherwise left a tap doing nothing at all with no sign
        // anything was wrong.
        // A tap while a snapshot is already being taken is that same request again.
        if (controller.snapshotBusy) return
        fun notReady() {
            scope.launch {
                snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.map_not_ready),
                    duration = SnackbarDuration.Short,
                )
            }
        }
        val started = controller.snapshot { bitmap ->
            if (bitmap == null) {
                notReady()
            } else {
                // The wish-list-free twin is captured at once, behind the open sheet, so
                // the switch later flips between two held bitmaps instead of waiting on a
                // snapshot. Without a wish list (or under a lens) the two would be the
                // same picture, so one bitmap serves both.
                val twin = wantVariantNeeded(stats, shareInfo)
                shareFrozen = ShareFrozen(bitmap, stats, shareInfo, hidden = if (twin) null else bitmap, hiddenPending = twin)
                if (twin) {
                    val queued = controller.snapshot(hideWishlist = true) { hiddenBitmap ->
                        val current = shareFrozen
                        if (current == null || current.shown !== bitmap) {
                            hiddenBitmap?.recycle()
                        } else {
                            // A failed twin leaves hidden null: the switch then falls back to a re-snapshot.
                            shareFrozen = current.with(hidden = hiddenBitmap, hiddenPending = false)
                        }
                    }
                    if (!queued) shareFrozen = shareFrozen?.with(hiddenPending = false)
                }
            }
        }
        if (!started) notReady()
    }

    // Switching the heatmap on mid-selection would otherwise leave a marking card
    // showing over a map that no longer means "tap to mark".
    // Keyed on the mode itself, not just on/off: OFFICIAL <-> INFORMAL keeps
    // regionActive true, and the old card and outline described the other mode.
    LaunchedEffect(regionMode) {
        // This also runs when the screen is composed again, which must not drop the card.
        if (regionTappedMode != regionMode) regionTapped = null
        if (regionActive) viewModel.select(null)
    }
    // LaunchedEffect(regionMode) only fires on a change, so a place picked in the
    // Passport tab and then viewed here with region mode already on would stay
    // selected, invisible. Cleared whenever both are true.
    LaunchedEffect(selectedCode, regionActive) {
        if (regionActive && selectedCode != null) viewModel.select(null)
    }

    // A visa row on the Passport tab asks for its place to be centred; the request lives in the
    // ViewModel because the map is destroyed on a tab switch. Consumed once, so coming back to a
    // selection made on the map itself leaves the restored camera alone.
    LaunchedEffect(selectedCode, controller.mapReady, regionActive) {
        if (regionActive) viewModel.mapFocusRequest = null
        if (!shouldFlyToSelection(viewModel.mapFocusRequest, selectedCode, controller.mapReady, regionActive)) {
            return@LaunchedEffect
        }
        viewModel.mapFocusRequest = null
        selectedCode?.let(viewModel::placeOf)?.let { controller.flyTo(it.bounds) }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        // The legend pill (top-left) and the control stack (top-right) share one
        // row; at large font scales or on narrow screens their natural widths
        // overlap, so each gets a fixed share of what is left after the padding.
        val direction = LocalLayoutDirection.current
        val rowWidth = maxWidth - 24.dp -
            contentPadding.calculateStartPadding(direction) - contentPadding.calculateEndPadding(direction)
        val pillMaxWidth = minOf(240.dp, rowWidth * 0.55f)
        val controlsMaxWidth = rowWidth * 0.45f - 8.dp
        PlacesMapView(
            controller = controller,
            palette = palette,
            statuses = statuses,
            visaBands = visaBands,
            visaNoData = visaNoData,
            lens = lens,
            regionBands = regionBands,
            regionActive = regionActive,
            selectedCode = selectedCode,
            regionOutline = regionShown?.codes.orEmpty(),
            places = places,
            onTap = ::tap,
            initialCamera = viewModel.mapCamera,
            onCameraIdle = { viewModel.mapCamera = it },
            modifier = Modifier.fillMaxSize(),
        )

        // Overlays sit on top of the map surface, deliberately compact: the map is
        // the point, and chrome that covers the Mediterranean is chrome too much.
        // The pill and, while nothing is marked, the Quick add chip under it: a chip of
        // its own so a large font scale can't make the pill grow tall over the map.
        Column(
            Modifier
                .align(Alignment.TopStart)
                .padding(contentPadding)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MapPill(
                // Only worth a toggle once there is something to spell out; the empty
                // state's nudge and the region heatmap's own legend both stay static.
                onClick = when {
                    lens -> {
                        {
                            viewModel.vibrate()
                            visaLegendLabeled = !visaLegendLabeled
                        }
                    }
                    !regionActive && (stats.been > 0 || stats.wishlist > 0) -> {
                        {
                            viewModel.vibrate()
                            counterCompact = !counterCompact
                        }
                    }
                    else -> null
                },
                modifier = Modifier
                    // The asOf notice is a full sentence with no line break of its own,
                    // and this pill sits in the same unbounded Box as the ⋮ stack on
                    // the opposite corner — without a cap, a long enough sentence (two
                    // passports named instead of one) renders on one line right across
                    // the screen and under the ⋮ button instead of wrapping under itself.
                    .widthIn(max = pillMaxWidth),
            ) {
                // AnimatedContent, not animateContentSize on the pill: the pill's size
                // animated while its content swapped in a single frame, so expanding read
                // as smooth growth and collapsing read as the labels vanishing instantly.
                // Crossfading the content and animating the size in one transition makes
                // the two directions symmetric. The kind is what the transition keys on,
                // so the outgoing content keeps drawing its own labelled or compact form
                // while it fades out instead of jumping to the incoming one.
                AnimatedContent(
                    targetState = mapLegendKind(
                        lens = lens,
                        visaLabeled = visaLegendLabeled,
                        regionMode = regionMode,
                        counterLabeled = !counterCompact,
                        been = stats.been,
                        wishlist = stats.wishlist,
                    ),
                    label = "legend",
                    transitionSpec = {
                        ContentTransform(
                            targetContentEnter = fadeIn(tween(180)),
                            initialContentExit = fadeOut(tween(120)),
                            sizeTransform = SizeTransform(clip = false) { _, _ -> tween(180) },
                        )
                    },
                ) { kind ->
                    when (kind) {
                        MapLegendKind.VISA_DOTS, MapLegendKind.VISA_LABELED -> VisaLegend(
                            palette.visa,
                            visa,
                            secondVisa,
                            noDataCount = visaNoData.size,
                            labeled = kind == MapLegendKind.VISA_LABELED,
                            partnerMode = partnerMode,
                            partnerSources = partnerSources,
                        )
                        MapLegendKind.REGION_OFFICIAL ->
                            RegionLegend(palette.region, palette.unvisited, RegionMode.OFFICIAL, stats)
                        MapLegendKind.REGION_INFORMAL ->
                            RegionLegend(palette.region, palette.unvisited, RegionMode.INFORMAL, stats)
                        // Nothing marked yet, so the counter would say "0" and teach
                        // nothing. Say what to do instead.
                        MapLegendKind.NUDGE -> Text(
                            stringResource(R.string.map_legend_nudge),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        MapLegendKind.COUNTER_LABELED, MapLegendKind.COUNTER_DOTS -> {
                            val compact = kind == MapLegendKind.COUNTER_DOTS
                            // Resolved here because the semantics block below is not composable.
                            val legendContext = LocalContext.current
                            val legendConfig = LocalConfiguration.current
                            val legendDescription = remember(stats, legendConfig) {
                                travelLegendDescription(stats).asString(legendContext)
                            }
                            // Only the statuses actually on the map get an entry: this is a
                            // legend, so it counts each status strictly rather than showing
                            // the combined "been" total the passport leads with.
                            // Labelled chips stack one under another (they are wide); the
                            // collapsed dot+count form sits in one row (it is narrow).
                            // TalkBack would otherwise read the entries as separate
                            // fragments; one sentence replaces them.
                            val legendSemantics = Modifier.clearAndSetSemantics {
                                contentDescription = legendDescription
                            }
                            val legendChips: @Composable () -> Unit = {
                                legendEntries(stats).forEach { entry ->
                                    LegendChip(
                                        color = when (entry.status) {
                                            LegendStatus.VISITED -> palette.visited
                                            LegendStatus.LIVED -> palette.lived
                                            LegendStatus.WANTED -> palette.wishlist
                                        },
                                        text = if (compact) {
                                            "${entry.count}"
                                        } else {
                                            stringResource(R.string.map_legend_chip, stringResource(entry.status.labelRes), entry.count)
                                        },
                                        compact = compact,
                                    )
                                }
                            }
                            if (compact) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = legendSemantics,
                                ) { legendChips() }
                            } else {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    horizontalAlignment = Alignment.Start,
                                    modifier = legendSemantics,
                                ) { legendChips() }
                            }
                        }
                    }
                }
            }
            if (mapLegendKind(lens, visaLegendLabeled, regionMode, !counterCompact, stats.been, stats.wishlist) == MapLegendKind.NUDGE) {
                SuggestionChip(
                    onClick = { viewModel.vibrate(); showQuickAdd = true },
                    // SuggestionChip already pads its touch target out to 48 dp.
                    label = { Text(stringResource(R.string.map_quick_add)) },
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(contentPadding)
                .padding(12.dp)
                // The stack hangs off the right edge and its pills change width with their
                // labels. No animateContentSize here: it animates width from 0 too, so
                // every right-aligned pill, the ⋮ included, slid sideways. The panels
                // below expand vertically only (Motion.expandEnter) inside an End-aligned
                // column, so nothing moves horizontally.
                .widthIn(max = controlsMaxWidth),
            horizontalAlignment = Alignment.End,
        ) {
            MapOverlayButton(
                icon = if (controlsExpanded) Icons.Filled.Close else Icons.Filled.MoreVert,
                contentDescription = stringResource(
                    if (controlsExpanded) R.string.map_controls_hide else R.string.map_controls_show,
                ),
                onClick = {
                    viewModel.vibrate()
                    // Collapsing hides the search field along with everything else,
                    // so leaving it open underneath would reopen it silently the
                    // next time the stack expands.
                    if (controlsExpanded) collapseControls() else controlsExpanded = true
                },
            )
            AnimatedVisibility(
                visible = controlsExpanded,
                enter = Motion.expandEnter,
                exit = Motion.expandExit,
            ) {
              Column(horizontalAlignment = Alignment.End) {
            // One grouped container for the three map modes, each an icon plus an
            // always-visible label, with the active one highlighted. Search is the
            // passport's own search, on the map: it is not routed through the
            // [PlacesViewModel] query because the map flies the camera on a pick
            // rather than filtering a list.
            val selectedControls = selectedMapControls(searchOpen, lens, visa != null, regionMode)
            Box(Modifier.padding(top = 8.dp)) {
            MapControlGroup {
                MapControlItem(
                    icon = rememberVectorPainter(Icons.Filled.Search),
                    label = stringResource(R.string.map_search_open),
                    selected = MapControl.SEARCH in selectedControls,
                    onClick = { viewModel.vibrate(); searchOpen = !searchOpen },
                )
                // Offered only once the asset is known to have loaded: a toggle that
                // silently paints nothing would be worse than no toggle.
                if (visa != null) {
                    MapControlItem(
                        icon = painterResource(R.drawable.ic_tab_passport),
                        label = stringResource(R.string.map_lens_visa),
                        selected = MapControl.VISA in selectedControls,
                        onClick = {
                            viewModel.vibrate()
                            viewModel.setVisaLens(!lens)
                            collapseControls()
                        },
                    )
                }
                // One item cycles all three states rather than three for one
                // choice: Off/Official/Informal is a single question, not three.
                MapControlItem(
                    icon = rememberVectorPainter(Icons.Filled.Place),
                    label = stringResource(
                        when (regionMode) {
                            RegionMode.OFF -> R.string.map_regions_off
                            RegionMode.OFFICIAL -> R.string.map_regions_official
                            RegionMode.INFORMAL -> R.string.map_regions_informal
                        }
                    ),
                    selected = MapControl.REGIONS in selectedControls,
                    onClick = { viewModel.vibrate(); viewModel.setRegionMode(nextRegionMode(regionMode)) },
                )
            }
            }
            AnimatedVisibility(
                visible = searchOpen,
                enter = Motion.expandEnter,
                exit = Motion.expandExit,
            ) {
                Card(
                    // Same reason as the visa legend's cap: nothing between this
                    // Card and the screen-filling Box constrains its width, and
                    // SearchField's own fillMaxWidth() would otherwise stretch it
                    // to the full screen instead of staying a corner control.
                    modifier = Modifier.padding(top = 8.dp).widthIn(max = 280.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                ) {
                    Column(Modifier.padding(8.dp)) {
                        SearchField(
                            query = searchQuery,
                            onQuery = { searchQuery = it },
                            label = stringResource(R.string.map_search_label),
                        )
                        if (searchQuery.isNotBlank() && searchMatches.isEmpty()) {
                            Text(
                                stringResource(R.string.map_search_no_matches),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                            )
                        } else {
                            // Capped and scrollable rather than trusting
                            // MAP_SEARCH_LIMIT alone: five rows plus the field
                            // above can still outgrow a short phone's screen.
                            Column(
                                Modifier
                                    .heightIn(max = 240.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                searchMatches.forEach { place ->
                                    Text(
                                        place.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { pickFromSearch(place) }
                                            // The row's own padding only gets it to ~36 dp;
                                            // this raises the touch target to 48 dp without
                                            // adding visible space between rows.
                                            .minimumInteractiveComponentSize()
                                            .padding(vertical = 8.dp, horizontal = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
              }
            }
        }

        // AnimatedVisibility keeps rendering its content through the exit fade, so
        // the last non-null place/region is held here a beat after the live state
        // clears — otherwise the card's content would go blank on the same frame
        // the fade starts, and the fade would have nothing to show.
        //
        // Both cards read the live value *first* and fall back to the held one. Held
        // alone was wrong: it is written during composition, so on the frame a place
        // is first selected the card could compose with nothing in it — and an empty
        // surfaceContainerHigh card is a light grey box, which is exactly what showed
        // up on the device for a frame before the name appeared.
        var lastRegion by remember { mutableStateOf(regionShown) }
        if (regionShown != null) lastRegion = regionShown
        var lastSelected by remember { mutableStateOf(selected) }
        if (selected != null) lastSelected = selected

        AnimatedVisibility(
            visible = regionActive && regionShown != null,
            enter = Motion.cardEnter(cardSlidePx),
            exit = Motion.cardExit(cardSlidePx),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(contentPadding),
        ) {
            (regionShown ?: lastRegion)?.let { content ->
                RegionCard(
                    content = content,
                    // The open controls panel closes first, as it does for the card itself.
                    backCollapses = !controlsExpanded,
                    onShowInList = { onShowInList(it, PassportMode.TRAVEL) },
                    onDismiss = { regionTapped = null },
                )
            }
        }
        AnimatedVisibility(
            visible = !regionActive && selected != null,
            enter = Motion.cardEnter(cardSlidePx),
            exit = Motion.cardExit(cardSlidePx),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(contentPadding),
        ) {
            (selected ?: lastSelected)?.let { place ->
                // Carried into the card whenever the lens is on, so a tap answers
                // the question the map is currently asking rather than the other
                // one. Goes through the same combined lookup the map's own paint
                // uses (bandCodes unions both passports), so the card can never
                // show an answer that contradicts the colour the place is drawn in.
                // Looked up whichever lens is on: the collapsed card shows it only under the lens (see
                // countryCardSections), the expanded sheet shows it regardless.
                // Keyed on the collected registries so a passport switch with the card open recomputes it.
                val combined = remember(place.code, visa, secondVisa, partnerSources) {
                    viewModel.combinedRequirementOf(place.code)
                }
                val attributeTo = if (combined?.secondWon == true) secondVisa?.passport else null
                SelectedPlaceCard(
                    place = place,
                    status = statuses[place.code] ?: PlaceStatus.NONE,
                    requirement = combined?.winner,
                    attributeTo = attributeTo,
                    noVisaData = lacksVisaAnswer(place.code, visa, secondVisa),
                    visa = visa,
                    secondVisa = secondVisa,
                    partnerSources = partnerSources,
                    lens = lens,
                    hasSecondPassport = secondVisa != null,
                    partnerComparison = combined?.partner,
                    partnerActive = partnerMode,
                    unitSystem = unitSystem,
                    vaccines = vaccines,
                    onShowInList = {
                        onShowInList(place.code, if (lens) PassportMode.VISA else PassportMode.TRAVEL)
                    },
                    showInListLabel = stringResource(
                        if (lens) R.string.map_show_in_visa_list else R.string.map_show_in_list,
                        place.name,
                    ),
                    onToggle = { target ->
                        viewModel.vibrate()
                        viewModel.toggle(place.code, target)
                    },
                    onDismiss = { viewModel.select(null) },
                )
            }
        }

        // Both bottom cards are full-width, so the share button is hidden while one is open
        // and only fades back in after the card has finished fading out (delay = the card's
        // 140 ms exit).
        AnimatedVisibility(
            visible = selected == null && !(regionActive && regionShown != null),
            enter = fadeIn(tween(120, delayMillis = 140)) +
                slideInVertically(tween(Motion.DurationShort, delayMillis = 140, easing = Motion.Easing)) { cardSlidePx },
            exit = Motion.cardExit(cardSlidePx),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(contentPadding)
                .padding(16.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Above the share button, in the same fade, so it never sits under the
                // full-width selection banner either. Fixed sizes only, nothing measured.
                val partnerCode = partnerPassport
                if (partnerCode != null && partnerToggleVisible(lens, partnerAvailable)) {
                    PartnerToggle(
                        passport = partnerCode,
                        active = partnerMode,
                        onToggle = { viewModel.vibrate(); viewModel.setPartnerMode(!partnerMode) },
                    )
                }
                MapOverlayButton(
                    icon = Icons.Filled.Share,
                    contentDescription = stringResource(R.string.map_share_action),
                    onClick = {
                        viewModel.vibrate()
                        openShareSheet()
                    },
                )
            }
        }

        shareFrozen?.let { frozen ->
            ShareSheet(
                snapshot = frozen.bitmap,
                stats = frozen.stats,
                info = frozen.info,
                wantHidden = frozen.wantHidden,
                resnapping = shareResnapping || frozen.hiddenPending,
                onWantChanged = { show ->
                  val held = pickWantVariant(show, frozen.shown, frozen.hidden)
                  if (held != null) {
                    shareFrozen = shareFrozen?.with(bitmap = held, wantHidden = !show)
                    true
                  } else {
                    // The map's own wish list colour is in the pixels, so the picture
                    // is re-taken rather than recoloured; the sheet renders from
                    // whichever bitmap it currently holds. False: could not start.
                    val started = controller.snapshot(hideWishlist = !show) { bitmap ->
                        shareResnapping = false
                        if (bitmap != null) {
                            shareFrozen = shareFrozen?.with(bitmap = bitmap, wantHidden = !show)
                        }
                    }
                    if (started) {
                        shareResnapping = true
                    } else {
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                message = resources.getString(R.string.map_not_ready),
                                duration = SnackbarDuration.Short,
                            )
                        }
                    }
                    started
                  }
                },
                onDismiss = { shareFrozen?.recycleAll(); shareFrozen = null },
                onShare = { style, options ->
                    shareFrozen = null
                    shareCard(frozen, style, options)
                },
            )
        }

        // Hosted inside this Box, not at the Scaffold level, because the map opts
        // out of the Scaffold's padding — a host placed there would sit under the
        // navigation bar on the map tab. contentPadding keeps it clear the same
        // way the overlay cards above are kept clear.
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(contentPadding),
        )

        if (showQuickAdd) QuickAddDialog(viewModel, onDismiss = { showQuickAdd = false })
    }
}
