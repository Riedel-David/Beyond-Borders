package com.riedel.beyondborders.ui.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.BounceFilterChip
import com.riedel.beyondborders.data.place.Place
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.data.visa.VisaConfidence
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.data.visa.VisaRequirement
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.ui.visaAsOfOf
import com.riedel.beyondborders.ui.places.geoNameText
import com.riedel.beyondborders.ui.theme.AppShapes
import com.riedel.beyondborders.ui.theme.AppTypography
import com.riedel.beyondborders.ui.theme.BeyondBordersDark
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
import com.riedel.beyondborders.ui.LocalSheetPanel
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
import com.riedel.beyondborders.ui.visa.PartnerRows
import com.riedel.beyondborders.ui.places.PartnerComparison
import com.riedel.beyondborders.ui.visa.requirementSummaryText
import kotlinx.coroutines.launch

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
internal fun SelectedPlaceCard(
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
        // card pins them last. The collapsed card shows them under either lens (marking a
        // place is one tap); under the visa lens the visa answer sits above them.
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
            // Collapsed, the status chips are pinned below the scrolling part so a tall visa
            // answer can never push them off the card; expanded, they lead the scrolling list.
            val pinned = !open && SheetSectionId.STATUS in sections
            Column(
                Modifier
                    .then(if (active) Modifier else Modifier.clearAndSetSemantics {})
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            ) {
              Column(Modifier.weight(1f, fill = false).verticalScroll(bodyScroll)) {
                CompositionLocalProvider(LocalSheetPanel provides open) {
                    sections.forEach { id ->
                        if (pinned && id == SheetSectionId.STATUS) return@forEach
                        when (id) {
                            SheetSectionId.VISA -> VisaBlock(open)
                            SheetSectionId.ADVISORY -> AdvisorySection(place.code, showAsOf = false)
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
                if (pinned) StatusChips()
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
