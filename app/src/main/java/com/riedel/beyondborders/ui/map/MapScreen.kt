package com.riedel.beyondborders.ui.map

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.PointF
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.TextButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.places.PassportMode
import com.riedel.beyondborders.ui.BounceFilterChip
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.riedel.beyondborders.data.place.Bounds
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.place.foldForSearch
import com.riedel.beyondborders.data.visa.VisaBand
import com.riedel.beyondborders.data.visa.VisaConfidence
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.ui.Motion
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.VisaAgeNote
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.visaAsOfOf
import com.riedel.beyondborders.ui.passport.QuickAddDialog
import com.riedel.beyondborders.ui.passport.SearchField
import com.riedel.beyondborders.ui.places.MapCamera
import com.riedel.beyondborders.ui.places.PlacesViewModel
import com.riedel.beyondborders.ui.places.homeCamera
import com.riedel.beyondborders.ui.places.shouldCentreOnHome
import com.riedel.beyondborders.ui.places.shouldFlyToSelection
import com.riedel.beyondborders.ui.places.RegionBand
import com.riedel.beyondborders.ui.places.RegionMode
import com.riedel.beyondborders.ui.places.RegionStyleKey
import com.riedel.beyondborders.ui.places.TravelStats
import com.riedel.beyondborders.ui.places.combinedBandCounts
import com.riedel.beyondborders.ui.places.geoNameText
import com.riedel.beyondborders.ui.places.nextRegionMode
import com.riedel.beyondborders.ui.theme.AppShapes
import com.riedel.beyondborders.ui.theme.AppTypography
import com.riedel.beyondborders.ui.theme.BeyondBordersDark
import com.riedel.beyondborders.ui.theme.LocalMapPalette
import com.riedel.beyondborders.ui.theme.MapPalette
import com.riedel.beyondborders.ui.theme.RegionRamp
import com.riedel.beyondborders.ui.theme.RegionSlots
import com.riedel.beyondborders.ui.theme.VisaRamp
import com.riedel.beyondborders.ui.passport.FlagThumb
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.unit.Velocity
import com.riedel.beyondborders.ui.MAX_CONTENT_WIDTH_DP
import com.riedel.beyondborders.ui.passport.AdvisorySection
import com.riedel.beyondborders.ui.passport.VisaDetail
import com.riedel.beyondborders.ui.passport.visaAsOfNotice
import com.riedel.beyondborders.ui.SheetSection
import com.riedel.beyondborders.ui.SheetState
import com.riedel.beyondborders.ui.BasicsBlock
import com.riedel.beyondborders.ui.PlugsBlock
import com.riedel.beyondborders.ui.HolidaysBlock
import com.riedel.beyondborders.ui.SheetFooter
import com.riedel.beyondborders.ui.EmergencyBlock
import com.riedel.beyondborders.ui.SummaryBlock
import com.riedel.beyondborders.ui.WeatherBlock
import com.riedel.beyondborders.ui.VaccineSection
import com.riedel.beyondborders.ui.vaccineCreditText
import com.riedel.beyondborders.data.info.CountryInfoRepository
import com.riedel.beyondborders.ui.passport.formatAdvisoryDate
import com.riedel.beyondborders.ui.passport.rememberAdvisoryAsOfDay
import com.riedel.beyondborders.ui.places.currencyLabels
import com.riedel.beyondborders.ui.places.emergencyRows
import com.riedel.beyondborders.ui.places.sheetFooterLines
import com.riedel.beyondborders.ui.places.sheetInfoFor
import com.riedel.beyondborders.ui.sheetStateFor
import com.riedel.beyondborders.ui.visaAsOfOf
import com.riedel.beyondborders.ui.visaFreshness
import java.time.Instant
import java.time.LocalDate
import com.riedel.beyondborders.ui.passport.ownPassportCodes
import com.riedel.beyondborders.ui.passport.showsAdvisory
import com.riedel.beyondborders.ui.places.PartnerSources
import com.riedel.beyondborders.ui.places.VisaRow
import com.riedel.beyondborders.ui.places.cardMaxHeightFraction
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import com.riedel.beyondborders.ui.places.sheetBodyAlpha
import com.riedel.beyondborders.ui.places.SHEET_DISMISS_FRACTION
import com.riedel.beyondborders.ui.places.sheetDismissOffsetAfterDrag
import com.riedel.beyondborders.ui.places.sheetDismissOnRelease
import com.riedel.beyondborders.ui.places.sheetFractionAfterDrag
import com.riedel.beyondborders.ui.places.sheetNestedFraction
import com.riedel.beyondborders.ui.places.sheetSettleExpanded
import com.riedel.beyondborders.ui.places.sheetTravelPx
import kotlinx.coroutines.Job
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.riedel.beyondborders.ui.places.SheetSectionId
import com.riedel.beyondborders.ui.places.countryCardSections
import com.riedel.beyondborders.ui.places.lacksVisaAnswer
import com.riedel.beyondborders.ui.visa.PartnerRows
import com.riedel.beyondborders.ui.visa.asOfNoticeText
import com.riedel.beyondborders.ui.visa.partnerAsOfNoticeText
import com.riedel.beyondborders.ui.places.PartnerComparison
import com.riedel.beyondborders.ui.visa.requirementSummaryText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer

/**
 * Where the camera sits on a cold start.
 *
 * Zoom 0 is MapLibre's floor and puts the world at 512 dp across, which is wider
 * than a phone — so the far edges of the Pacific are still off-screen and the
 * empty strips above Greenland and below Antarctica are painted by the ocean
 * background layer, which is why they look like sea rather than like a bug.
 */
private val WORLD = CameraPosition.Builder()
    .target(LatLng(18.0, 10.0))
    .zoom(0.0)
    .build()

private fun MapCamera.toCameraPosition(): CameraPosition = CameraPosition.Builder()
    .target(LatLng(latitude, longitude))
    .zoom(zoom)
    .build()

/**
 * How forgiving a tap is, in dp. Tapping Monaco or Singapore at world zoom means
 * hitting a two-pixel shape, so a miss falls back to a square of this radius
 * around the finger.
 */
private const val TAP_SLOP_DP = 16f

// The banner's background for a place without a flag, and the selected chip's label.
private val BANNER_FALLBACK_COLOR = Color(0xFF1B1B1F)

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
    var regionInfo by remember { mutableStateOf<RegionTapInfo?>(null) }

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
            regionInfo = code?.let { regionInfoFor(it, liveMode, viewModel.stats.value, viewModel::placeOf) }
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
    BackHandler(enabled = selectedCode != null || regionInfo != null) {
        viewModel.select(null)
        regionInfo = null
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
        regionInfo = null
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
            regionOutline = regionInfo?.codes.orEmpty(),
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
        var lastRegionInfo by remember { mutableStateOf(regionInfo) }
        if (regionInfo != null) lastRegionInfo = regionInfo
        var lastSelected by remember { mutableStateOf(selected) }
        if (selected != null) lastSelected = selected

        AnimatedVisibility(
            visible = regionActive && regionInfo != null,
            enter = Motion.cardEnter(cardSlidePx),
            exit = Motion.cardExit(cardSlidePx),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(contentPadding)
                // The share FAB sits at BottomEnd over this same row; without a
                // matching end inset this card's fillMaxWidth() runs full-width
                // straight under it.
                .padding(start = 12.dp, top = 12.dp, end = 88.dp, bottom = 12.dp),
        ) {
            (regionInfo ?: lastRegionInfo)?.let { info -> RegionInfoCard(info = info) }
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
                // Looked up whichever lens is on: the collapsed card hides it again (see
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

        // The region card reserves an end inset for this button. The selection banner is
        // full-width, so the share button is hidden while a place is selected and only
        // fades back in after the banner has finished fading out (delay = the banner's
        // 140 ms exit).
        AnimatedVisibility(
            visible = selected == null,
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

/** Which region/grouping a tapped place belongs to, in the mode that was active. */
private data class RegionTapInfo(
    val place: Place,
    val name: String,
    val been: Int,
    val total: Int,
    val codes: Set<String>,
)

private fun regionInfoFor(
    code: String,
    mode: RegionMode,
    stats: TravelStats,
    placeOf: (String) -> Place?,
): RegionTapInfo? {
    val place = placeOf(code) ?: return null
    return when (mode) {
        RegionMode.OFF -> null
        RegionMode.OFFICIAL -> stats.regions.firstOrNull { code in it.codes }
            ?.let { RegionTapInfo(place, it.region, it.been, it.total, it.codes) }
        RegionMode.INFORMAL -> stats.informalRegions.firstOrNull { code in it.codes }
            ?.let { RegionTapInfo(place, it.name, it.been, it.total, it.codes) }
    }
}

private const val SNAPSHOT_SETTLE_MS = 1200L
private const val SNAPSHOT_GIVE_UP_MS = 4000L

/**
 * Holds the live [MapLibreMap] and [Style] so Compose can push state into a view
 * that finishes loading long after the first composition.
 *
 * Every mutation is a no-op until the style is ready, and everything is re-applied
 * in [onStyleLoaded]; that keeps the ordering problem out of the composables.
 */
private class PlacesMapController {
    private var map: MapLibreMap? = null
    private var mapView: MapView? = null
    private var snapshotPending = false
    // The wish list filter was put back by a snapshot, and no frame has shown it yet.
    private var lastRestoreAt: Long? = null
    private var lastSnapshotEndAt: Long? = null
    private var cancelSnapshot: (() -> Unit)? = null
    val snapshotBusy: Boolean get() = snapshotPending
    private var style: Style? = null

    private var appliedVisited: Set<String> = emptySet()
    private var appliedLived: Set<String> = emptySet()
    private var appliedWishlist: Set<String> = emptySet()
    private var lastEffective: Map<String, PlaceStatus>? = null
    private var appliedMarkedForLabels: Set<String> = emptySet()
    private var appliedBands: Map<VisaBand, Set<String>> = emptyMap()
    private var appliedNoData: Set<String> = emptySet()
    private var appliedRegionBands: Map<RegionStyleKey, Set<String>> = emptyMap()
    private var appliedSelection: String? = null
    private var appliedLens = false
    private var appliedRegionActive = false
    private var appliedRegionOutline: Set<String> = emptySet()
    private var appliedLabelNames: Map<String, String> = emptyMap()
    private var appliedPlaces: List<Place>? = null

    /**
     * Labels come from the bundled English GeoJSON; a different language is a
     * layout-property swap on the one label layer, not a style rebuild.
     */
    fun applyLabels(places: List<Place>) {
        val style = style ?: return
        if (places === appliedPlaces) return
        appliedPlaces = places
        val names = places.filter { it.name != it.englishName }.associate { it.code to it.name }
        if (names == appliedLabelNames) return
        appliedLabelNames = names
        // Both layers: a marked country's label lives on the on-marked layer, which would
        // otherwise keep the English name.
        val textField = PropertyFactory.textField(PlacesMapStyle.labelText(names))
        style.getLayerAs<SymbolLayer>(PlacesMapStyle.LAYER_LABELS)?.setProperties(textField)
        style.getLayerAs<SymbolLayer>(PlacesMapStyle.LAYER_LABELS_ON_MARKED)?.setProperties(textField)
    }

    /** Compose state, so an effect waiting for the map to exist re-runs when it does. */
    var mapReady by mutableStateOf(false)
        private set

    fun animateTo(camera: MapCamera) {
        map?.animateCamera(CameraUpdateFactory.newCameraPosition(camera.toCameraPosition()), 600)
    }

    fun attach(map: MapLibreMap, view: MapView) {
        this.map = map
        this.mapView = view
        mapReady = true
        // A new style is about to load (first load or a palette change); until it
        // lands, the old one belongs to layers the map is discarding.
        style = null
    }

    fun onStyleLoaded(style: Style) {
        this.style = style
        // Force a re-apply: this style object has fresh layers with empty filters.
        appliedVisited = emptySet()
        appliedLived = emptySet()
        appliedWishlist = emptySet()
        lastEffective = null
        appliedMarkedForLabels = emptySet()
        appliedBands = emptyMap()
        appliedNoData = emptySet()
        appliedRegionBands = emptyMap()
        appliedSelection = null
        appliedLens = false
        appliedRegionOutline = emptySet()
        appliedRegionActive = false
        appliedLabelNames = emptyMap()
        appliedPlaces = null
    }

    fun detach() {
        map = null
        // Ends a pending snapshot now: its posted callbacks must not touch the map
        // that is being destroyed, and the busy flag must not outlive it.
        cancelSnapshot?.invoke()
        mapView = null
        mapReady = false
        style = null
    }

    /**
     * While [lens] or [regionActive] is on the travel colours are cleared rather
     * than merely covered — a place the asset has no answer for would otherwise
     * show its travel colour under a visa legend, and "I have been here" reading
     * as a visa band is the one thing this map must never say. [applyVisa]'s own
     * grey no-data layer is what actually covers those places once cleared. The
     * region heatmap has the same property for any place outside every named
     * grouping.
     */
    fun applyStatuses(statuses: Map<String, PlaceStatus>, lens: Boolean, regionActive: Boolean) {
        val style = style ?: return
        val effective = if (lens || regionActive) emptyMap() else statuses
        // update{} runs every recomposition; skip the three filterValues passes
        // when nothing they read has changed.
        if (effective === lastEffective || effective == lastEffective) return
        lastEffective = effective
        val visited = effective.filterValues { it == PlaceStatus.VISITED }.keys
        val lived = effective.filterValues { it == PlaceStatus.LIVED }.keys
        val wishlist = effective.filterValues { it == PlaceStatus.WISHLIST }.keys
        if (visited != appliedVisited) {
            style.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_VISITED)
                ?.setFilter(PlacesMapStyle.onlyPlaces(visited))
            appliedVisited = visited.toSet()
        }
        if (lived != appliedLived) {
            style.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_LIVED)
                ?.setFilter(PlacesMapStyle.onlyPlaces(lived))
            appliedLived = lived.toSet()
        }
        if (wishlist != appliedWishlist) {
            style.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_WISHLIST)
                ?.setFilter(PlacesMapStyle.onlyPlaces(wishlist))
            appliedWishlist = wishlist.toSet()
        }

        // Update label layers: in dark mode, labels on marked places use dark text.
        // LAYER_LABELS_ON_MARKED shows only marked codes; LAYER_LABELS shows the rest.
        val marked = visited + lived + wishlist
        if (marked != appliedMarkedForLabels) {
            appliedMarkedForLabels = marked.toSet()
            // Marked labels: show only these codes, respecting zoom.
            val markedFilter = if (marked.isEmpty()) {
                PlacesMapStyle.noPlaces()
            } else {
                Expression.all(
                    Expression.gte(Expression.zoom(), Expression.get("minLabelZoom")),
                    PlacesMapStyle.onlyPlaces(marked)
                )
            }
            style.getLayerAs<SymbolLayer>(PlacesMapStyle.LAYER_LABELS_ON_MARKED)
                ?.setFilter(markedFilter)

            // Unmarked labels: show everything except marked codes, respecting zoom.
            val unmarkedFilter = if (marked.isEmpty()) {
                Expression.gte(Expression.zoom(), Expression.get("minLabelZoom"))
            } else {
                Expression.all(
                    Expression.gte(Expression.zoom(), Expression.get("minLabelZoom")),
                    Expression.not(PlacesMapStyle.onlyPlaces(marked))
                )
            }
            style.getLayerAs<SymbolLayer>(PlacesMapStyle.LAYER_LABELS)
                ?.setFilter(unmarkedFilter)
        }
    }

    /**
     * Which codes each visa band paints, plus [noData]: places this passport's
     * dataset has no answer for, painted grey instead of falling through to
     * unmarked land. Empty means the lens is off.
     */
    fun applyVisa(bands: Map<VisaBand, Set<String>>, noData: Set<String>) {
        val style = style ?: return
        if (bands != appliedBands) {
            appliedBands = bands
            VisaBand.entries.forEach { band ->
                style.getLayerAs<FillLayer>(PlacesMapStyle.visaLayerId(band))
                    ?.setFilter(PlacesMapStyle.onlyPlaces(bands[band].orEmpty()))
            }
        }
        if (noData != appliedNoData) {
            appliedNoData = noData
            style.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_VISA_NO_DATA)
                ?.setFilter(PlacesMapStyle.onlyPlaces(noData))
        }
    }

    /** Which codes each (slot, band) layer paints. Empty map means the heatmap is off. */
    fun applyRegion(bands: Map<RegionStyleKey, Set<String>>) {
        val style = style ?: return
        if (bands == appliedRegionBands) return
        // A key that vanished from [bands] is in the changed set and gets an empty filter.
        val changed = changedRegionKeys(appliedRegionBands, bands)
        appliedRegionBands = bands
        for (key in changed) {
            style.getLayerAs<FillLayer>(PlacesMapStyle.regionLayerId(key.slot, key.band))
                ?.setFilter(PlacesMapStyle.onlyPlaces(bands[key].orEmpty()))
        }
    }

    fun applySelection(code: String?, lens: Boolean, regionActive: Boolean, regionOutline: Set<String>) {
        val style = style ?: return
        if (code == appliedSelection && lens == appliedLens && regionActive == appliedRegionActive &&
            regionOutline == appliedRegionOutline
        ) return
        appliedSelection = code
        appliedLens = lens
        appliedRegionActive = regionActive
        appliedRegionOutline = regionOutline
        val outline =
            if (code == null) PlacesMapStyle.noPlaces() else PlacesMapStyle.onlyPlace(code)
        // Exactly one of the three outlines is armed, so no two of the travel,
        // visa and region views can ever draw over each other.
        val travelFilter = if (lens || regionActive) PlacesMapStyle.noPlaces() else outline
        val visaFilter = if (lens) outline else PlacesMapStyle.noPlaces()
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_SELECTED_CASING)?.setFilter(travelFilter)
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_SELECTED)?.setFilter(travelFilter)
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_VISA_SELECTED_CASING)?.setFilter(visaFilter)
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_VISA_SELECTED)?.setFilter(visaFilter)
        val regionFilter =
            if (regionActive) PlacesMapStyle.onlyPlaces(regionOutline) else PlacesMapStyle.noPlaces()
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_REGION_SELECTED_CASING)?.setFilter(regionFilter)
        style.getLayerAs<LineLayer>(PlacesMapStyle.LAYER_REGION_SELECTED)?.setFilter(regionFilter)
    }

    /** Where the camera goes when search picks a place — its own bounding box,
     * padded so the outline is not flush against the screen edge. */
    fun flyTo(bounds: Bounds) {
        val latLngBounds = LatLngBounds.from(bounds.north, bounds.east, bounds.south, bounds.west)
        map?.animateCamera(CameraUpdateFactory.newLatLngBounds(latLngBounds, 80), 500)
    }

    /**
     * Hit-test a tap, precise first and forgiving second.
     *
     * Queries the label layer alongside the fill: a long country name can
     * overflow past its own polygon (small country, long name), so a tap that
     * lands on the label glyphs rather than the shape must still resolve.
     * Both layers key on the same `code` property, so it doesn't matter which
     * one supplied the hit.
     */
    fun placeCodeAt(point: PointF, slopPx: Float): String? {
        val map = map ?: return null
        val exact = map.queryRenderedFeatures(point, PlacesMapStyle.LAYER_FILL, PlacesMapStyle.LAYER_LABELS, PlacesMapStyle.LAYER_LABELS_ON_MARKED)
        val hit = exact.firstOrNull()
            ?: map.queryRenderedFeatures(
                RectF(
                    point.x - slopPx,
                    point.y - slopPx,
                    point.x + slopPx,
                    point.y + slopPx,
                ),
                PlacesMapStyle.LAYER_FILL,
                PlacesMapStyle.LAYER_LABELS,
                PlacesMapStyle.LAYER_LABELS_ON_MARKED,
            ).firstOrNull()
        return hit?.getStringProperty("code")
    }

    fun screenLocationOf(latLng: LatLng): PointF? = map?.projection?.toScreenLocation(latLng)

    /**
     * The rendered frame, exactly as the user is currently looking at it.
     *
     * Returns false without calling [onReady] if the map hasn't attached yet — a
     * snapshot taken then would never call back at all, rather than fail visibly.
     * A single null-check here (instead of a separate isReady() the caller checks
     * first) closes the gap where the map could detach between the check and the
     * call.
     */
    fun snapshot(hideWishlist: Boolean = false, onDone: (android.graphics.Bitmap?) -> Unit): Boolean {
        val map = map ?: return false
        // One at a time: a second request while the wish list is hidden would capture
        // (or restore) against the first one's state.
        if (snapshotPending) return false
        snapshotPending = true
        val handler = Handler(Looper.getMainLooper())
        // The share card's "Show wishlist countries" switch: the wish list fill layer is
        // emptied for the snapshot and always put back in [finish], whichever way it ends.
        val layer = if (hideWishlist && appliedWishlist.isNotEmpty()) {
            style?.getLayerAs<FillLayer>(PlacesMapStyle.LAYER_WISHLIST)
        } else {
            null
        }
        // A snapshot straight after a restore would still capture the hidden state, so it
        // waits for a rendered frame too, whatever it asks for itself.
        val startedAt = SystemClock.uptimeMillis()
        val needsWait = snapshotNeedsWait(layer != null, lastRestoreAt?.let { startedAt - it })
        val framesRequired = snapshotFramesRequired(lastSnapshotEndAt?.let { startedAt - it })
        var finished = false
        val cleanups = mutableListOf<() -> Unit>()
        fun finish(bitmap: android.graphics.Bitmap?) {
            if (finished) return
            finished = true
            handler.removeCallbacksAndMessages(null)
            cancelSnapshot = null
            cleanups.forEach { runCatching(it) }
            // Not on a map that has been detached since: its style may be gone.
            if (this.map === map && layer != null) {
                layer.setFilter(PlacesMapStyle.onlyPlaces(appliedWishlist))
                lastRestoreAt = SystemClock.uptimeMillis()
            }
            snapshotPending = false
            if (bitmap != null) lastSnapshotEndAt = SystemClock.uptimeMillis()
            onDone(bitmap)
        }
        fun capture() {
            if (finished) return
            runCatching { map.snapshot { bitmap -> finish(bitmap) } }.onFailure { finish(null) }
        }
        cancelSnapshot = { finish(null) }
        // Never leave the layer hidden: if the snapshot callback does not come, give up.
        handler.postDelayed({ finish(null) }, SNAPSHOT_GIVE_UP_MS)
        val view = mapView
        if (!needsWait || view == null) {
            capture()
            return true
        }
        layer?.setFilter(PlacesMapStyle.noPlaces())
        // setFilter only schedules the change: the fill is re-built on a worker thread
        // and a snapshot taken at once still shows the old colour. Wait for a frame that
        // started after the change and then for idle, with a timeout as the fallback.
        val gate = SnapshotGate(framesRequired)
        val willStart = MapView.OnWillStartRenderingFrameListener { gate.onFrameStart() }
        val idle = MapView.OnDidBecomeIdleListener { if (gate.onIdle()) capture() }
        view.addOnWillStartRenderingFrameListener(willStart)
        view.addOnDidBecomeIdleListener(idle)
        cleanups.add {
            view.removeOnWillStartRenderingFrameListener(willStart)
            view.removeOnDidBecomeIdleListener(idle)
        }
        handler.postDelayed({ if (gate.onTimeout()) capture() }, SNAPSHOT_SETTLE_MS)
        return true
    }
}

@Composable
private fun PlacesMapView(
    controller: PlacesMapController,
    palette: MapPalette,
    statuses: Map<String, PlaceStatus>,
    visaBands: Map<VisaBand, Set<String>>,
    visaNoData: Set<String>,
    lens: Boolean,
    regionBands: Map<RegionStyleKey, Set<String>>,
    regionActive: Boolean,
    selectedCode: String?,
    regionOutline: Set<String>,
    places: List<Place>,
    onTap: (String?) -> Unit,
    initialCamera: MapCamera?,
    onCameraIdle: (MapCamera) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val slopPx = with(LocalDensity.current) { TAP_SLOP_DP.dp.toPx() }

    // Style loading is asynchronous and can finish well after this composition —
    // long enough, on a cold start, for the real statuses to have already arrived
    // from Room. Read through rememberUpdatedState so the style-loaded callback
    // below paints whatever is current *when it fires*, not a stale snapshot from
    // whenever the effect was scheduled, which was painting the map blank until
    // some unrelated recomposition came along to correct it.
    val currentStatuses by rememberUpdatedState(statuses)
    val currentVisaBands by rememberUpdatedState(visaBands)
    val currentVisaNoData by rememberUpdatedState(visaNoData)
    val currentLens by rememberUpdatedState(lens)
    val currentRegionBands by rememberUpdatedState(regionBands)
    val currentRegionActive by rememberUpdatedState(regionActive)
    val currentSelectedCode by rememberUpdatedState(selectedCode)
    val currentRegionOutline by rememberUpdatedState(regionOutline)
    val currentPlaces by rememberUpdatedState(places)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnCameraIdle by rememberUpdatedState(onCameraIdle)

    val mapView = remember {
        // Must run before any MapView is constructed. No style URL and no
        // WellKnownTileServer: there is no tile server in this app.
        MapLibre.getInstance(context)
        MapView(
            context,
            MapLibreMapOptions.createFromAttributes(context)
                .camera(initialCamera?.toCameraPosition() ?: WORLD)
                .minZoomPreference(0.0)
                .maxZoomPreference(9.0)
                // A flat political map gains nothing from pitch or bearing, and
                // both make it easy to lose your place with a stray two-finger
                // gesture.
                .rotateGesturesEnabled(false)
                .tiltGesturesEnabled(false)
                .compassEnabled(false)
                // Natural Earth is public domain, so there is nothing to attribute
                // and no reason to spend screen space on a logo.
                .logoEnabled(false)
                .attributionEnabled(false),
        ).apply { onCreate(null) }
    }

    // MapView is a plain Android view with its own lifecycle contract; Compose
    // does not know about it, so the events are forwarded by hand.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.detach()
            if (!mapView.isDestroyed) {
                // The observer may never have seen ON_PAUSE for this view (the
                // owner is still RESUMED when the tab is left), so pause first to
                // keep the order MapView expects: pause, stop, destroy.
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
                mapView.onStop()
                mapView.onDestroy()
            }
        }
    }

    // onLowMemory is the one call MapLibre needs that no lifecycle event carries — it
    // drops cached glyph atlases and rasterised tiles. Without it the app held all of
    // that under memory pressure and made itself a fatter target for the low-memory
    // killer than it needed to be. Registered only while the map is composed, since
    // that is the only time there is anything to drop.
    DisposableEffect(mapView) {
        val app = context.applicationContext
        val callbacks = object : ComponentCallbacks2 {
            // The RUNNING_* levels are deprecated because newer releases stop sending
            // them, but minSdk 30 phones still do, and this is the one that matters there.
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && !mapView.isDestroyed) {
                    mapView.onLowMemory()
                }
            }

            override fun onLowMemory() {
                if (!mapView.isDestroyed) mapView.onLowMemory()
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        app.registerComponentCallbacks(callbacks)
        onDispose { app.unregisterComponentCallbacks(callbacks) }
    }

    // The style is rebuilt when the palette changes so that switching to dark mode
    // recolours the map instead of leaving a light ocean under a dark UI.
    DisposableEffect(mapView, palette) {
        // Style loading is asynchronous and nothing cancels it, so a tab switch or a
        // dark-mode toggle mid-load used to let this callback land after detach() had
        // already nulled the controller's style — repopulating it, and then running
        // setFilter against a style belonging to a map that no longer exists.
        var disposed = false
        mapView.getMapAsync { map ->
            if (disposed) return@getMapAsync
            controller.attach(map, mapView)
            map.setStyle(PlacesMapStyle.builder(palette)) { style ->
                if (disposed) return@setStyle
                controller.onStyleLoaded(style)
                controller.applyStatuses(currentStatuses, currentLens, currentRegionActive)
                controller.applyVisa(currentVisaBands, currentVisaNoData)
                controller.applyRegion(currentRegionBands)
                controller.applyLabels(currentPlaces)
                controller.applySelection(currentSelectedCode, currentLens, currentRegionActive, currentRegionOutline)
            }
        }
        onDispose { disposed = true }
    }

    // Keyed on mapView alone, through rememberUpdatedState like every other
    // callback above: the listener is native (MapLibre), long-lived, and can
    // fire minutes after it was registered, so it must always read whatever
    // onTap is current *now* rather than whatever closure it happened to
    // capture at registration time.
    DisposableEffect(mapView) {
        val listener = MapLibreMap.OnMapClickListener { latLng ->
            val point = controller.screenLocationOf(latLng)
            val code = point?.let { controller.placeCodeAt(it, slopPx) }
            // A tap on open ocean clears the selection rather than doing nothing,
            // which is the cheapest possible way to dismiss the detail card.
            currentOnTap(code)
            true
        }
        mapView.getMapAsync { it.addOnMapClickListener(listener) }
        onDispose {
            if (!mapView.isDestroyed) {
                mapView.getMapAsync { it.removeOnMapClickListener(listener) }
            }
        }
    }

    // Saved as the camera settles rather than on dispose: by the time this composable
    // is disposed the MapView may already have been destroyed by the lifecycle
    // observer above, and reading cameraPosition off a destroyed map is not something
    // to rely on the two effects' teardown order to avoid.
    DisposableEffect(mapView) {
        var registered: MapLibreMap.OnCameraIdleListener? = null
        mapView.getMapAsync { map ->
            val listener = MapLibreMap.OnCameraIdleListener {
                val position = map.cameraPosition
                val target = position.target ?: return@OnCameraIdleListener
                currentOnCameraIdle(MapCamera(target.latitude, target.longitude, position.zoom))
            }
            registered = listener
            map.addOnCameraIdleListener(listener)
        }
        onDispose {
            val listener = registered
            if (listener != null && !mapView.isDestroyed) {
                mapView.getMapAsync { it.removeOnCameraIdleListener(listener) }
            }
        }
    }

    val mapDescription = stringResource(R.string.map_description)
    // The map is a canvas to TalkBack: the description also says where the same actions live.
    val mapAlternative = stringResource(R.string.map_a11y_alternative)
    val mapSpoken = "$mapDescription $mapAlternative"
    AndroidView(
        factory = { mapView },
        modifier = modifier.semantics {
            contentDescription = mapSpoken
        },
        update = {
            controller.applyStatuses(statuses, lens, regionActive)
            controller.applyVisa(visaBands, visaNoData)
            controller.applyRegion(regionBands)
            controller.applyLabels(places)
            controller.applySelection(selectedCode, lens, regionActive, regionOutline)
        },
    )
}

/**
 * A floating chip over the map. Semi-transparent so it reads as an overlay rather
 * than as part of the geography underneath it. Uses surfaceContainerHigh to ensure
 * separation from the map background in all themes, including pure black.
 */
@Composable
private fun MapPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    // Explicit pill shape: not dependent on the theme's large shape scale.
    val shape = RoundedCornerShape(16.dp)
    val color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)
    if (onClick == null) {
        Surface(modifier = modifier, shape = shape, color = color, shadowElevation = 2.dp) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { content() }
        }
    } else {
        // Surface's own onClick, not Modifier.clickable wrapped around it. Clickable
        // sat above the Surface, so its ripple was drawn against the 48 dp touch box
        // rather than inside the pill's rounded shape — a light grey rectangle
        // flashing around the legend and the ⋮ on every tap. Surface clips the ripple
        // to its own shape and keeps the touch target, which is what these pills
        // needed: they float over the map, so the drawn chip stays ~40 dp while the
        // hit box is 48.
        Surface(
            onClick = onClick,
            modifier = modifier.minimumInteractiveComponentSize(),
            shape = shape,
            color = color,
            shadowElevation = 2.dp,
        ) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { content() }
        }
    }
}

/**
 * A map overlay button: icon-only, same surface and elevation as the legend pills.
 * Both the ⋮ menu button and the share button use this. Circle shape, not tied to
 * the theme's large shape scale.
 */
@Composable
private fun MapOverlayButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.minimumInteractiveComponentSize(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        shadowElevation = 2.dp,
    ) {
        Box(
            modifier = Modifier.padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * The lens' legend: the ramp itself, the headline count, and the dataset date.
 *
 * The date is not optional decoration. Visa rules change without notice and this asset
 * is a snapshot, so every visa surface is required to say how old it is and to
 * point at an official source — the map's share of that is this line.
 *
 * A tap expands the dot row into one labelled chip per band. The travel legend toggles
 * the other way round (named chips by default, a tap collapses them to dots and bare
 * counts); here the compact glance is the default and the words are one tap away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisaLegend(
    ramp: VisaRamp,
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    noDataCount: Int,
    labeled: Boolean,
    partnerMode: Boolean = false,
    partnerSources: PartnerSources? = null,
) {
    // The combined bands, as painted: with two passports the primary's own counts
    // would leave a drawn band without a legend entry.
    val counts = remember(visa, secondVisa) { combinedBandCounts(visa, secondVisa) }
    Column {
        if (labeled && visa != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                VisaBand.entries.forEach { band ->
                    val count = counts[band] ?: 0
                    if (count > 0) {
                        LegendChip(
                            ramp.colorFor(band),
                            stringResource(R.string.map_legend_count_labeled, count, stringResource(band.labelRes)),
                        )
                    }
                }
                // Only shown when it paints something: DE's dataset has no gaps, so
                // a row for a colour this passport never uses would be a riddle.
                if (noDataCount > 0) LegendChip(ramp.noData, stringResource(R.string.map_legend_no_data, noDataCount))
            }
        } else {
            val context = LocalContext.current
            // MainActivity handles locale changes itself, so the context survives a
            // language switch; the configuration is what changes.
            val config = LocalConfiguration.current
            val collapsedSummary = remember(visa, secondVisa, noDataCount, config) {
                visaLegendSummary(visa, noDataCount, secondVisa).asString(context)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                // The band dots carry no number here, only colour, so without this
                // TalkBack would skip straight past them to the aggregate count and
                // never say a visa lens is even showing. The expanded, tap-labelled
                // rows already speak for themselves via the chips' own text.
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = collapsedSummary
                },
            ) {
                // Separated dots, like the travel legend: the bands are a
                // categorical set now, not an ordered scale, so nothing here should
                // read as a sequence of adjacent steps. Empty bands get no dot, as in
                // the expanded legend and visaLegendSummary: a dot matching no place
                // (DE has no CHECK rows) would be a riddle.
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    VisaBand.entries.forEach { band ->
                        if ((counts[band] ?: 0) > 0) {
                            Box(
                                Modifier
                                    .size(10.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(ramp.colorFor(band))
                                    .border(Dp.Hairline, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), MaterialTheme.shapes.extraSmall)
                            )
                        }
                    }
                    if (noDataCount > 0) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(ramp.noData)
                        )
                    }
                }
                Text(
                    if (visa == null) {
                        stringResource(R.string.map_visa_legend_none)
                    } else {
                        stringResource(R.string.map_visa_legend_free, counts[VisaBand.VISA_FREE] ?: 0)
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        if (partnerMode) {
            Text(
                stringResource(R.string.map_legend_partner),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (visa != null) {
            val asOf = visaAsOfOf(visa, secondVisa, partnerSources)
            Text(
                (when {
                    partnerMode -> partnerAsOfNoticeText(visa, asOf)
                    secondVisa != null -> asOfNoticeText(visa, secondVisa)
                    else -> asOfNoticeText(visa)
                }).asString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            VisaAgeNote(asOf)
        }
    }
}

/**
 * The heatmap's legend: how to read the encoding, and how many of the groupings it
 * is currently painting are fully done.
 *
 * Each region is its own colour, so the swatches are one neutral hue at the four
 * strengths the map uses (drawn over the land colour, as the map does) rather than
 * any region's colour: what they teach is "stronger = more visited".
 *
 * No date line, unlike [VisaLegend] — this is derived entirely from [Place.region]
 * and the hand-curated informal sets already bundled with the app, not from a
 * dated external asset, so there is nothing here that goes stale.
 */
@Composable
private fun RegionLegend(ramp: RegionRamp, land: Color, mode: RegionMode, stats: TravelStats) {
    val totals = if (mode == RegionMode.OFFICIAL) {
        stats.regions.map { it.been to it.total }
    } else {
        stats.informalRegions.map { it.been to it.total }
    }
    val done = totals.count { (been, total) -> been == total && total > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.clip(MaterialTheme.shapes.extraSmall)) {
                RegionBand.entries.forEach { band ->
                    Box(
                        Modifier
                            .size(width = 14.dp, height = 10.dp)
                            .background(
                                ramp.legendHue
                                    .copy(alpha = RegionRamp.BAND_ALPHA.getValue(band))
                                    .compositeOver(land)
                            )
                    )
                }
            }
            Text(
                stringResource(
                    if (mode == RegionMode.OFFICIAL) R.string.map_region_legend_official
                    else R.string.map_region_legend_informal
                ),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Text(
            stringResource(
                if (mode == RegionMode.OFFICIAL) R.string.map_region_done_official
                else R.string.map_region_done_informal,
                done,
                totals.size,
            ),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** The grouped container for the map's mode controls (search, visa lens, regions). */
@Composable
private fun MapControlGroup(content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        shadowElevation = 2.dp,
    ) {
        // IntrinsicSize.Max + fillMaxWidth items: every plate as wide as the widest label.
        Column(
            Modifier.padding(4.dp).width(IntrinsicSize.Max),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) { content() }
    }
}

/**
 * One control: icon plus label (the control's name, never the action), 48 dp tall, with the active one on a
 * secondaryContainer plate. The label is the accessible name, so the icon is
 * decorative; [selected] is exposed to TalkBack as well as drawn.
 */
@Composable
private fun MapControlItem(icon: Painter, label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onSecondaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        modifier = Modifier.fillMaxWidth().semantics { this.selected = selected },
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * A legend entry: colour swatch plus text. [compact] drops the chip plate so a bare
 * count sits next to its dot.
 */
@Composable
private fun LegendChip(color: Color, text: String, compact: Boolean = false) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (compact) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            if (compact) Modifier else Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LegendDot(color)
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun LegendDot(color: Color) {
    Box(
        Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(color)
            // Hairline so the pale visa bands (lavender, light grey) still show on
            // the light plate; the same ring is drawn on the visa legend squares.
            .border(Dp.Hairline, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), CircleShape)
    )
}

/**
 * What a tap opens in region mode, in place of [SelectedPlaceCard].
 *
 * The heatmap is answering "how done is this region", not "mark this place" —
 * so a tap here has nothing to toggle, only the region's name and completion
 * for the place that was tapped.
 */
@Composable
private fun RegionInfoCard(info: RegionTapInfo, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                info.place.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                geoNameText(info.name).asString(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.map_region_card_done, info.been, info.total),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * What a tap opens: a full-width banner over the bottom edge. The flag sits beside the
 * name as a crisp thumbnail at its true aspect ratio, and the background is a diagonal
 * gradient of the flag's own dominant colours, darkened until white text reads on it
 * (plain dark for places without a flag). Deliberately not a modal sheet: the map stays
 * visible and interactive, so tapping a second country just swaps the banner
 * instead of forcing a dismiss first.
 *
 * It carries no Close button either, for the same reason: a tap on open ocean
 * already clears the selection, so a button would only occupy the one thing this
 * screen cannot spare — space over the map — to duplicate a gesture the card
 * itself is proof of.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedPlaceCard(
    place: Place,
    status: PlaceStatus,
    requirement: VisaRequirement?,
    attributeTo: String?,
    noVisaData: Boolean,
    visa: VisaRegistry?,
    secondVisa: VisaRegistry?,
    partnerSources: PartnerSources?,
    lens: Boolean,
    hasSecondPassport: Boolean,
    partnerComparison: PartnerComparison?,
    partnerActive: Boolean,
    unitSystem: com.riedel.beyondborders.settings.UnitSystem,
    vaccines: Set<com.riedel.beyondborders.settings.VaccineId>,
    onToggle: (PlaceStatus) -> Unit,
    onShowInList: () -> Unit,
    showInListLabel: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val flag = rememberPlaceFlag(place.code)
    // Heights come from the configuration, never from a measured size: a gate on a measured
    // height can only open after the thing it gates has been composed.
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val collapsedMax = (screenHeightDp * cardMaxHeightFraction(false)).dp
    val expandedMax = (screenHeightDp * cardMaxHeightFraction(true)).dp
    // How far the sheet is open, 0 (the card as it always was) to 1 (the full sheet). This is
    // the live position: a drag writes it on every move, a release animates it to 0 or 1.
    // Collapsed by default, and again for every place: swapping countries should not leave a
    // sheet covering the map the user is tapping on.
    val fractionState = rememberSaveable(place.code) { mutableStateOf(0f) }
    // Keyed on the state object: it is a new one per place, and the card itself is not keyed on the place.
    val expanded by remember(fractionState) { derivedStateOf { fractionState.value >= 0.5f } }
    // The distance the card's top edge travels between the two ends, as measured by the sheet's
    // layout. Only converts finger movement to a fraction, so it gates nothing; until the first
    // layout has reported, a dp-derived guess stands in, and a minimum keeps a tiny height
    // difference from turning a pixel of drag into a full open. One holder for the card's life,
    // updated in place, so no closure can keep a copy that a rotation has replaced.
    val density = LocalDensity.current
    val travelHolder = remember { floatArrayOf(0f, 0f, 0f) }
    travelHolder[1] = with(density) { (screenHeightDp * (cardMaxHeightFraction(true) - cardMaxHeightFraction(false))).dp.toPx() }
    travelHolder[2] = with(density) { SHEET_MIN_TRAVEL.toPx() }
    fun travel(): Float = sheetTravelPx(travelHolder[0], travelHolder[1], travelHolder[2])
    // One scroll position for both bodies, so a drag that started on the collapsed one and runs on
    // after the card has opened scrolls what is now on show.
    val bodyScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val settleJob = remember { arrayOfNulls<Job>(1) }
    // How far a collapsed card has been dragged down on its way to being dismissed; 0 when not
    // dragging. Per place, like the fraction, so a new country never starts displaced. The card
    // composes afresh after its exit animation, so a re-tap of the same country starts at 0 too.
    val dismissOffset = remember(place.code) { mutableFloatStateOf(0f) }
    val dismissJob = remember { arrayOfNulls<Job>(1) }
    val dismissThresholdPx = with(density) { (collapsedMax * SHEET_DISMISS_FRACTION).toPx() }
    val offScreenPx = with(density) { screenHeightDp.dp.toPx() }
    val cardLeftPx = with(density) { collapsedMax.toPx() }
    // A settle belongs to the place it started on: never let one write the next place's state.
    DisposableEffect(place.code) { onDispose { settleJob[0]?.cancel(); dismissJob[0]?.cancel() } }
    fun animateDismissOffset(target: Float, velocityPxPerSec: Float, then: () -> Unit = {}) {
        dismissJob[0]?.cancel()
        dismissJob[0] = scope.launch {
            var done = false
            animate(
                initialValue = dismissOffset.floatValue,
                targetValue = target,
                initialVelocity = velocityPxPerSec,
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
            ) { v, _ ->
                dismissOffset.floatValue = v
                // Dismiss only starts from the collapsed card, whose height is capped at
                // collapsedMax, so that cap is never less than the card's real height.
                // Deselect as soon as the card has left the screen's visible part, not when the
                // spring finishes: it travels a whole screen height, the card is a fraction of
                // that, so waiting left the outline up for the long invisible tail.
                if (!done && target > 0f && v >= cardLeftPx) { done = true; then() }
            }
            if (!done) then()
        }
    }
    /** Finger lifted with the collapsed card pulled down: off the screen and deselected, or back. */
    fun releaseDismiss(velocityPxPerSec: Float) {
        if (sheetDismissOnRelease(fractionState.value, dismissOffset.floatValue, velocityPxPerSec, dismissThresholdPx)) {
            animateDismissOffset(offScreenPx, velocityPxPerSec) { onDismiss() }
        } else if (dismissOffset.floatValue > 0f) {
            animateDismissOffset(0f, velocityPxPerSec)
        }
    }
    /** Moves the card down (or back up) while collapsed; returns the part of [dy] it did not take. */
    fun dragDismiss(dy: Float): Float {
        val before = dismissOffset.floatValue
        val after = sheetDismissOffsetAfterDrag(fractionState.value, before, dy)
        if (after == before) return dy
        dismissJob[0]?.cancel()
        dismissOffset.floatValue = after
        return dy - (after - before)
    }
    fun settleTo(target: Float, velocityPxPerSec: Float) {
        settleJob[0]?.cancel()
        // A spring that does not overshoot, started with the finger's own speed so a fling
        // carries on in the direction it was going.
        settleJob[0] = scope.launch {
            animate(
                initialValue = fractionState.value,
                targetValue = target,
                initialVelocity = -velocityPxPerSec / travel(),
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
            ) { v, _ -> fractionState.value = v }
        }
    }
    fun settleAfter(velocityPxPerSec: Float) {
        val open = sheetSettleExpanded(fractionState.value, velocityPxPerSec)
        settleTo(if (open) 1f else 0f, velocityPxPerSec)
    }
    // Whose own country this is decides whether the advisory applies (advice about going home is not for you).
    val advisoryApplies = showsAdvisory(
        place.code,
        if (visa == null) emptyList()
        else ownPassportCodes(visa.passport, secondVisa?.passport, partnerSources?.own?.map { it.passport }),
    )
    // The body scrolls, so it takes a drag before the card's own draggable sees one. This moves the
    // card first while it is not fully open (upward) or not fully closed (the overshoot at the top
    // of the body, downward), from a finger only: a fling is for settling, not for moving.
    val nested = remember(fractionState) {
        object : NestedScrollConnection {
            fun move(dy: Float, source: NestedScrollSource, pre: Boolean): Offset {
                val before = fractionState.value
                val after = sheetNestedFraction(before, dy, source == NestedScrollSource.UserInput, pre, travel())
                if (after == before) return Offset.Zero
                settleJob[0]?.cancel()
                fractionState.value = after
                return Offset(0f, (before - after) * travel())
            }
            // A pulled-down collapsed card is given back before the body scrolls up, and takes the
            // downward overshoot once the body is at its top.
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && dismissOffset.floatValue > 0f) {
                    return Offset(0f, available.y - dragDismiss(available.y))
                }
                return move(available.y, source, pre = true)
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f && fractionState.value == 0f) {
                    return Offset(0f, available.y - dragDismiss(available.y))
                }
                return move(available.y, source, pre = false)
            }
            // The finger lifted (or the gesture was cancelled) with the card part-way: settle it.
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dismissOffset.floatValue > 0f) {
                    releaseDismiss(available.y)
                    return Velocity(0f, available.y)
                }
                val f = fractionState.value
                if (f <= 0f || f >= 1f) return Velocity.Zero
                settleAfter(available.y)
                return Velocity(0f, available.y)
            }
        }
    }
    val expandLabel = stringResource(R.string.sheet_expand)
    val collapseLabel = stringResource(R.string.sheet_collapse)
    val stateText = stringResource(if (expanded) R.string.sheet_state_expanded else R.string.sheet_state_collapsed)
    val handleDescription = stringResource(R.string.sheet_handle)
    // The colours are always darkened for light text, so the content is themed dark
    // (the app's own dark scheme, which the contrast maths is sized for) whatever the
    // app theme is: chips and secondary text would otherwise be near-invisible over a
    // flag in light mode. LocalContentColor is reset because the outer theme's dark ink
    // would otherwise reach texts that name no colour.
    MaterialTheme(colorScheme = BeyondBordersDark, typography = AppTypography, shapes = AppShapes) {
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
    val colors = flag?.colors.orEmpty().map { Color(it) }
    // The gestures sit on this outer box and the translation on the inner one: a touch target that
    // moves with the finger would see no movement at all.
    Box(
        modifier = modifier
            .widthIn(max = MAX_CONTENT_WIDTH_DP.dp)
            .fillMaxWidth()
            // A plain Box, unlike the Card it replaced, does not consume touches: without
            // this, taps on its empty areas fall through to the map beneath.
            .pointerInput(Unit) {}
            .nestedScroll(nested)
            // The header and handle, which do not scroll: the card follows the finger here too.
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { dy ->
                    val rest = dragDismiss(dy)
                    if (rest != 0f) fractionState.value = sheetFractionAfterDrag(fractionState.value, rest, travel())
                },
                onDragStarted = { settleJob[0]?.cancel(); dismissJob[0]?.cancel() },
                onDragStopped = { velocity ->
                    if (dismissOffset.floatValue > 0f) releaseDismiss(velocity)
                    settleAfter(velocity)
                },
            ),
    ) {
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { translationY = dismissOffset.floatValue }
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .then(
                if (colors.size >= 2) Modifier.background(Brush.linearGradient(colors))
                else Modifier.background(colors.firstOrNull() ?: BANNER_FALLBACK_COLOR)
            ),
    ) {

        // Declared ahead of the bodies so the sheet can lead with them while the collapsed
        // card keeps them last, as it always did. The visa lens is answering "can I go", not
        // "have I been", so the collapsed card shows one question or the other; the expanded
        // sheet is where everything about the country lives and shows both.
        @Composable
        fun StatusChips() {
            FlowRow(
                Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Short labels, matching the passport rows. Three chips reading
                // "Been here / Lived here / Want to go" overflow a 360 dp phone
                // once the card's padding is taken off, and a wrapped or
                // scrolling row of three would hide one of the three answers
                // behind a gesture.
                //
                // Own colours rather than the theme's: the theme's grey outline
                // vanishes into a saturated flag red. A dark wash with a light rim
                // reads on any flag colour, and the selected chip inverts to white.
                val chipColors = FilterChipDefaults.filterChipColors(
                    containerColor = Color.Black.copy(alpha = 0.3f),
                    labelColor = Color.White,
                    selectedContainerColor = Color.White,
                    selectedLabelColor = BANNER_FALLBACK_COLOR,
                )
                @Composable
                fun StatusChip(target: PlaceStatus, label: String) = BounceFilterChip(
                    selected = status == target,
                    label = label,
                    onClick = { onToggle(target) },
                    colors = chipColors,
                    border = if (status == target) null
                        else BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                )
                StatusChip(PlaceStatus.VISITED, stringResource(R.string.map_chip_been))
                StatusChip(PlaceStatus.LIVED, stringResource(R.string.map_chip_lived))
                StatusChip(PlaceStatus.WISHLIST, stringResource(R.string.map_chip_want))
            }
        }
        // Climate and facts: read once per process, off the main thread. Until they arrive the
        // data blocks are simply absent, so the first expansion may grow a little as they appear.
        val infoRepo = CountryInfoRepository.shared(LocalContext.current)
        var infoData by remember { mutableStateOf(infoRepo.cached()) }
        LaunchedEffect(infoRepo) { infoData = infoRepo.current() }
        val sheetInfo = remember(place.code, infoData, visa?.passport, requirement?.category) {
            sheetInfoFor(place.code, infoData, LocalDate.now(), Instant.now(), homeCode = visa?.passport, visaCategory = requirement?.category)
        }
        // The one footer of the expanded sheet. The visa notice already says "check official
        // government sources", so the standalone wording only appears when there is no visa notice.
        // Whether the weather block shows a region's numbers, which come from CRU TS rather than CRU-CY.
        var regionPicked by remember(place.code) { mutableStateOf(false) }
        @Composable
        fun FooterBlock(hasAdvisory: Boolean) {
            val locale = LocalConfiguration.current.locales[0]
            val visaNotice = if (requirement != null && visa != null) {
                visaAsOfNotice(visa, secondVisa, partnerComparison, partnerSources).asString()
            } else null
            val advisoryDay = rememberAdvisoryAsOfDay(hasAdvisory)
            val advisoryLine = advisoryDay?.let { stringResource(R.string.sheet_footer_advisory, formatAdvisoryDate(it, locale)) }
            SheetFooter(
                sheetFooterLines(
                    visaNotice = visaNotice,
                    advisoryAsOf = advisoryLine,
                    climateCredit = if (sheetInfo.weather != null) {
                        stringResource(if (regionPicked) R.string.sheet_footer_climate_regions else R.string.sheet_footer_climate)
                    } else null,
                    hasFacts = sheetInfo.hasFacts,
                    checkOfficial = stringResource(R.string.advisory_check_official),
                    entryCredit = if (sheetInfo.entry != null) stringResource(R.string.sheet_footer_entry) else null,
                    vaccineCredit = sheetInfo.vaccines?.let { vaccineCreditText(it) },
                ),
            )
        }
        // The visa answer. Collapsed it is the card's plain summary; expanded it is a section of
        // the sheet with the shared source line, and an unanswered place says why in the section.
        @Composable
        fun VisaBlock(open: Boolean) {
            if (requirement != null) {
                val summary = requirementSummaryText(requirement, attributeTo).asString()
                if (open && visa != null) {
                    val asOf = visaAsOfOf(visa, secondVisa, partnerSources)
                    // The passport screen's own detail, reused whole but for its footer and the
                    // advisory, which the sheet shows as a source line and a block of its own.
                    SheetSection(
                        title = stringResource(R.string.sheet_section_visa),
                        state = sheetStateFor(
                            visaFreshness(asOf, LocalDate.now()),
                            outdated = R.string.visa_outdated_short,
                            veryOutdated = R.string.visa_outdated_short_strong,
                            unknown = R.string.visa_outdated_short_unknown,
                        ),
                        summary = summary,
                    ) {
                        VisaDetail(
                            row = VisaRow(place, requirement, status),
                            visa = visa,
                            secondVisa = secondVisa,
                            partner = partnerComparison,
                            partnerSources = partnerSources,
                            includeFooter = false,
                            includeAdvisory = false,
                            entryLink = sheetInfo.entry,
                        )
                    }
                    return
                }
                Text(
                    summary,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 8.dp),
                )
                // The curated note is the answer for exactly the places this app was
                // built for — Greenland, French Guiana, Sint Maarten — so it is shown
                // here in full rather than being reserved for a detail screen.
                requirement.note?.let { note ->
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                partnerComparison?.let {
                    PartnerRows(it, Modifier.padding(top = 4.dp))
                }
                if (requirement.confidence == VisaConfidence.LOW) {
                    Text(
                        stringResource(VisaConfidence.LOW.labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else if (noVisaData) {
                // The generic-tier honest gap: this passport's dataset has no rule covering
                // this place at all, so there is nothing to summarise, only a nudge to look
                // it up, rather than the silent blank this used to leave on map and card.
                val reason = when {
                    partnerActive -> R.string.map_no_data_partner
                    hasSecondPassport -> R.string.map_no_data_either
                    else -> R.string.map_no_data_this
                }
                if (open) {
                    SheetSection(stringResource(R.string.sheet_section_visa), SheetState.Unavailable(reason)) {}
                } else {
                    Text(
                        stringResource(reason),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        // One body per end of the sheet, both always composed: the layout measures both, so the
        // card's height can be interpolated between them while a finger is on it, and shows the
        // one the sheet is nearer to. The other is hidden from TalkBack and from touch.
        @Composable
        fun Body(open: Boolean, active: Boolean) {
            val sections = countryCardSections(lens, open, advisoryApplies, sheetInfo.sections())
            Column(
                Modifier
                    .then(if (active) Modifier else Modifier.clearAndSetSemantics {})
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    .verticalScroll(bodyScroll),
            ) {
                sections.forEach { id ->
                    when (id) {
                        SheetSectionId.VISA -> VisaBlock(open)
                        SheetSectionId.ADVISORY -> AdvisorySection(place.code)
                        SheetSectionId.STATUS -> StatusChips()
                        SheetSectionId.VACCINES -> sheetInfo.vaccines?.let { VaccineSection(it, vaccines) }
                        SheetSectionId.WEATHER -> sheetInfo.weather?.let { WeatherBlock(it, place.code, unitSystem) { picked -> regionPicked = picked } }
                        SheetSectionId.EMERGENCY -> EmergencyBlock(emergencyRows(sheetInfo.emergency, sheetInfo.emergencyRoles))
                        SheetSectionId.PLUGS -> PlugsBlock(sheetInfo.plugs, sheetInfo.plugHint)
                        SheetSectionId.MONEY -> SummaryBlock(
                            stringResource(R.string.sheet_section_money),
                            currencyLabels(sheetInfo.currencies, LocalConfiguration.current.locales[0]).joinToString("\n"),
                        )
                        SheetSectionId.BASICS -> sheetInfo.basics?.let { BasicsBlock(it, place.code) }
                        SheetSectionId.HOLIDAYS -> sheetInfo.holidays?.let { HolidaysBlock(it, place.code) }
                        SheetSectionId.FOOTER -> FooterBlock(SheetSectionId.ADVISORY in sections)
                    }
                }
            }
        }
        SheetLayout(
            fraction = { fractionState.value },
            collapsedMax = collapsedMax,
            expandedMax = expandedMax,
            onTravel = { travelHolder[0] = it },
            header = {
                Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // The slot is always there, so the jump to the list has a tap target even for a place
                    // with no flag asset or one that has not decoded yet; a neutral box stands in for the
                    // flag. With a flag the slot is a fixed width so the text does not shift between a wide
                    // and a square flag.
                    val shape = RoundedCornerShape(4.dp)
                    // The tap target is the slot itself, 64 dp wide and at least 48 dp tall:
                    // the flag inside is at most 40 dp, so the height is padded by layout
                    // size alone and the header row keeps its look.
                    Box(
                        Modifier
                            .width(64.dp)
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .semantics { contentDescription = showInListLabel }
                            .clickable(role = Role.Button, onClick = onShowInList),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (flag != null) {
                            val (w, h) = flagThumbSize(flag.bitmap.width, flag.bitmap.height, 64f, 40f)
                            Image(
                                bitmap = flag.bitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(w.dp, h.dp)
                                    .clip(shape)
                                    .border(1.dp, Color.White.copy(alpha = 0.25f), shape),
                            )
                        } else {
                            Box(
                                Modifier
                                    .size(40.dp, 28.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), shape),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    // The live region is scoped to the text, not the whole header row: the flag
                    // button's long label would otherwise be announced on every selection.
                    Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(
                        place.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        buildString {
                            append(place.code)
                            append(" · ")
                            append(geoNameText(place.continent).asString())
                            // Shown only where it says something new: "Greenland (Denmark)"
                            // is the point of this app, "France (France)" is noise.
                            if (place.sovereign != place.name) {
                                append(" · ")
                                append(place.sovereign)
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // Two lines, fixed: one line ellipsises the sovereign away, and
                        // the sovereign is the fact this app exists to surface — Sint
                        // Maarten being Dutch is the point, not decoration. minLines
                        // alongside maxLines pins the card's height at two lines
                        // regardless of which place is selected.
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    }
                }
                }
            },
            collapsed = { Body(open = false, active = !expanded) },
            expanded = { Body(open = true, active = expanded) },
        )
        // Drawn over the card's own top padding, so the collapsed card keeps its height and
        // layout. Its size is a constant, never measured. The click and the expand/collapse
        // actions are the non-gesture way in; the state is read out as well.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                // A 48 dp touch target as the guidelines ask; the pill inside stays where it was. It
                // overlays the title's top edge, which is not clickable, and is too narrow to reach
                // the flag slot on any phone.
                .size(width = 64.dp, height = 48.dp)
                .semantics {
                    contentDescription = handleDescription
                    stateDescription = stateText
                    if (expanded) collapse { settleTo(0f, 0f); true }
                    else expand { settleTo(1f, 0f); true }
                }
                .clickable(
                    onClickLabel = if (expanded) collapseLabel else expandLabel,
                    role = Role.Button,
                ) { settleTo(if (expanded) 0f else 1f, 0f) },
            contentAlignment = Alignment.TopCenter,
        ) {
            Spacer(
                Modifier
                    .padding(top = 4.dp)
                    .size(width = 32.dp, height = 4.dp)
                    .background(Color.White.copy(alpha = 0.55f), CircleShape),
            )
        }
    }
    }
    }
    }
}

/** The smallest distance a full open is spread over, so a near-zero height difference cannot make a 1 px drag open it. */
private val SHEET_MIN_TRAVEL = 48.dp

private enum class SheetSlot { Header, Collapsed, Expanded }

/**
 * The card's body: a header, then a body that is either the collapsed or the expanded one. The
 * height is the header's plus a blend of the two bodies' own heights, so it follows [fraction]
 * continuously; the parent clips to it, which is what keeps content from being cut or swapped
 * mid-drag. The bodies cross-fade over the first quarter of the travel (see [sheetBodyAlpha]),
 * and a body with no opacity is not placed, so a touch cannot reach it. Measuring here is layout,
 * not a gate on composition: both bodies are always composed.
 */
@Composable
private fun SheetLayout(
    fraction: () -> Float,
    collapsedMax: Dp,
    expandedMax: Dp,
    onTravel: (Float) -> Unit,
    header: @Composable () -> Unit,
    collapsed: @Composable () -> Unit,
    expanded: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    SubcomposeLayout(modifier) { constraints ->
        val loose = constraints.copy(minWidth = constraints.maxWidth, minHeight = 0, maxHeight = Constraints.Infinity)
        val head = subcompose(SheetSlot.Header, header).map { it.measure(loose) }
        val headH = head.maxOfOrNull { it.height } ?: 0
        fun body(slot: SheetSlot, max: Dp, content: @Composable () -> Unit) =
            subcompose(slot, content).map {
                it.measure(loose.copy(maxHeight = (max.roundToPx() - headH).coerceAtLeast(0)))
            }
        val bodyC = body(SheetSlot.Collapsed, collapsedMax, collapsed)
        val bodyE = body(SheetSlot.Expanded, expandedMax, expanded)
        val hC = bodyC.maxOfOrNull { it.height } ?: 0
        val hE = bodyE.maxOfOrNull { it.height } ?: 0
        onTravel((hE - hC).toFloat())
        val f = fraction().coerceIn(0f, 1f)
        val total = headH + (hC + (hE - hC) * f).roundToInt()
        layout(constraints.maxWidth, total) {
            head.forEach { it.place(0, 0) }
            // A body is placed whenever it has any opacity, never by "which half are we in":
            // placing only the nearer one left the stretch between the collapsed body's fade
            // and the halfway mark with nothing drawn at all. A fully faded body is not placed,
            // so a touch cannot reach it; the expanded one is placed last and sits on top.
            if (sheetBodyAlpha(f, expandedBody = false) > 0f) {
                bodyC.forEach { it.placeWithLayer(0, headH) { alpha = sheetBodyAlpha(f, expandedBody = false) } }
            }
            if (sheetBodyAlpha(f, expandedBody = true) > 0f) {
                bodyE.forEach { it.placeWithLayer(0, headH) { alpha = sheetBodyAlpha(f, expandedBody = true) } }
            }
        }
    }
}

/**
 * The passport's own search, on the map: the same [Place.searchKey] match, capped so
 * the floating card stays a picker rather than becoming a second passport list.
 *
 * Twelve, not the five it started at: five results all fit inside the card's height
 * cap, so the cap and its scroll could never engage and a search for something broad
 * like "island" silently hid everything after the fifth match. Twelve overflows the
 * cap, which is the point — the list scrolls and the card's height stays fixed.
 */
private const val MAP_SEARCH_LIMIT = 12

internal fun searchMapMatches(places: List<Place>, query: String): List<Place> {
    val needle = query.trim().foldForSearch()
    if (needle.isEmpty()) return emptyList()
    return places.filter { it.searchKey.contains(needle) }
        .sortedBy { it.sortKey }
        .take(MAP_SEARCH_LIMIT)
}

/**
 * Which legend the map's top-left pill is currently showing.
 *
 * A named kind rather than the `if/else` chain it replaced, because the pill's
 * transition keys on it: the content fading *out* has to keep drawing its own form
 * while it goes, which it cannot do if it reads the same live flags the incoming
 * content reads.
 */
internal enum class MapLegendKind {
    VISA_DOTS,
    VISA_LABELED,
    REGION_OFFICIAL,
    REGION_INFORMAL,
    NUDGE,
    COUNTER_DOTS,
    COUNTER_LABELED,
}

/**
 * The order is the map's own precedence and is not arbitrary: the visa lens owns the
 * legend whenever it is on, the region heatmap owns it next, and only then does the
 * travel counter get a say — which starts as a nudge while there is nothing to count.
 */
internal fun mapLegendKind(
    lens: Boolean,
    visaLabeled: Boolean,
    regionMode: RegionMode,
    counterLabeled: Boolean,
    been: Int,
    wishlist: Int,
): MapLegendKind = when {
    lens -> if (visaLabeled) MapLegendKind.VISA_LABELED else MapLegendKind.VISA_DOTS
    regionMode == RegionMode.OFFICIAL -> MapLegendKind.REGION_OFFICIAL
    regionMode == RegionMode.INFORMAL -> MapLegendKind.REGION_INFORMAL
    been == 0 && wishlist == 0 -> MapLegendKind.NUDGE
    counterLabeled -> MapLegendKind.COUNTER_LABELED
    else -> MapLegendKind.COUNTER_DOTS
}

/**
 * What the collapsed travel legend's dots and bare counts mean, spoken as one
 * sentence rather than a run of numbers with no label. Only counts the bands the
 * dot row actually draws, so the sentence never mentions a colour that is not on
 * screen.
 */
internal fun travelLegendDescription(stats: TravelStats): UiText {
    val parts = mutableListOf<UiText>(UiText.Res(R.string.map_legend_visited, stats.visited))
    if (stats.lived > 0) parts.add(UiText.Res(R.string.map_legend_lived, stats.lived))
    if (stats.wishlist > 0) parts.add(UiText.Res(R.string.map_legend_wishlisted, stats.wishlist))
    return parts.reduce { joined, part -> UiText.Res(R.string.map_join_comma, joined, part) }
}

/**
 * What the collapsed visa legend's band dots mean: since the dots carry no count
 * of their own in that state, a screen reader would otherwise say nothing about
 * the visa lens beyond the trailing aggregate.
 */
internal fun visaLegendSummary(
    visa: VisaRegistry?,
    noDataCount: Int,
    secondVisa: VisaRegistry? = null,
): UiText {
    if (visa == null) {
        return UiText.Res(
            if (secondVisa != null) R.string.map_visa_summary_none_second else R.string.map_visa_summary_none_single
        )
    }
    val counts = combinedBandCounts(visa, secondVisa)
    val bands = VisaBand.entries.count { (counts[it] ?: 0) > 0 }
    val withNoData = if (noDataCount > 0) bands + 1 else bands
    return UiText.Plural(R.plurals.map_visa_summary, withNoData, withNoData, counts[VisaBand.VISA_FREE] ?: 0)
}

/**
 * The (slot, band) layers whose code set differs between two applied states. A key
 * missing on one side counts as empty, so a key that disappears is reported and gets
 * cleared, while an explicit empty set and an absent key are the same thing.
 */
internal fun changedRegionKeys(
    old: Map<RegionStyleKey, Set<String>>,
    new: Map<RegionStyleKey, Set<String>>,
): Set<RegionStyleKey> =
    (old.keys + new.keys).filterTo(mutableSetOf()) { old[it].orEmpty() != new[it].orEmpty() }

/**
 * Partner mode is not a map view: its control exists only while the Visa lens is shown and
 * a partner passport is loaded. Other lenses hide it without touching the mode itself.
 */
internal fun partnerToggleVisible(lens: Boolean, partnerAvailable: Boolean): Boolean =
    lens && partnerAvailable

/** Small on/off chip with the partner's flag; the 48dp touch target is wider than the box. */
@Composable
private fun PartnerToggle(passport: String, active: Boolean, onToggle: () -> Unit) {
    val label = stringResource(R.string.map_partner_mode)
    val state = stringResource(if (active) R.string.map_partner_state_on else R.string.map_partner_state_off)
    Surface(
        onClick = onToggle,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .widthIn(max = 200.dp)
            .semantics {
                role = Role.Switch
                contentDescription = label
                stateDescription = state
            },
        shape = RoundedCornerShape(16.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurface,
        shadowElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FlagThumb(passport)
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

/** The map's mode controls, in the order they are stacked. */
internal enum class MapControl { SEARCH, VISA, REGIONS }

/** Which controls are currently "on": the search field open, the visa lens, a region heatmap. */
internal fun selectedMapControls(
    searchOpen: Boolean,
    lens: Boolean,
    visaOffered: Boolean,
    regionMode: RegionMode,
): Set<MapControl> =
    buildSet {
        if (searchOpen) add(MapControl.SEARCH)
        // The Visa item exists only when the asset loaded; never highlight one that is not there.
        if (lens && visaOffered) add(MapControl.VISA)
        if (regionMode != RegionMode.OFF) add(MapControl.REGIONS)
    }

internal enum class LegendStatus(@StringRes val labelRes: Int) {
    VISITED(R.string.map_legend_short_visited),
    LIVED(R.string.map_legend_short_lived),
    WANTED(R.string.map_legend_short_wanted),
}

internal data class LegendEntry(val status: LegendStatus, val count: Int)

/** Visited is always listed (even at 0, as before); lived and wanted only once they paint something. */
internal fun legendEntries(stats: TravelStats): List<LegendEntry> = buildList {
    add(LegendEntry(LegendStatus.VISITED, stats.visited))
    if (stats.lived > 0) add(LegendEntry(LegendStatus.LIVED, stats.lived))
    if (stats.wishlist > 0) add(LegendEntry(LegendStatus.WANTED, stats.wishlist))
}
