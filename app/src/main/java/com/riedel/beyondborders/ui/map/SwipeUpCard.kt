package com.riedel.beyondborders.ui.map

import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.MAX_CONTENT_WIDTH_DP
import com.riedel.beyondborders.ui.places.SHEET_DISMISS_FRACTION
import com.riedel.beyondborders.ui.places.cardMaxHeightFraction
import com.riedel.beyondborders.ui.places.sheetBodyAlpha
import com.riedel.beyondborders.ui.places.sheetDismissOffsetAfterDrag
import com.riedel.beyondborders.ui.places.sheetDismissOnRelease
import com.riedel.beyondborders.ui.places.sheetFractionAfterDrag
import com.riedel.beyondborders.ui.places.sheetNestedFraction
import com.riedel.beyondborders.ui.places.sheetSettleExpanded
import com.riedel.beyondborders.ui.places.sheetTravelPx
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The bottom card the map opens: collapsed by default, dragged up to the full sheet, and pulled
 * down from collapsed to dismiss. The country card and the region card are both this, so the two
 * cannot drift apart in how they answer a finger.
 *
 * [key] names what the card is about: a new one starts collapsed. [background] paints the card
 * inside its rounded corners. [body] is composed for both ends of the sheet (`open`), and `active`
 * says whether that one is the end on show. [backCollapses] makes the back gesture close an
 * expanded card before whatever the screen would do with it.
 */
@Composable
internal fun SwipeUpCard(
    key: String,
    background: Brush,
    handleColor: Color,
    onDismiss: () -> Unit,
    header: @Composable () -> Unit,
    body: @Composable (open: Boolean, active: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    backCollapses: Boolean = false,
) {
    // Heights come from the configuration, never from a measured size: a gate on a measured
    // height can only open after the thing it gates has been composed.
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    val collapsedMax = (screenHeightDp * cardMaxHeightFraction(false)).dp
    val expandedMax = (screenHeightDp * cardMaxHeightFraction(true)).dp
    // How far the sheet is open, 0 (the card as it always was) to 1 (the full sheet). This is
    // the live position: a drag writes it on every move, a release animates it to 0 or 1.
    // Collapsed by default, and again for every [key]: swapping countries should not leave a
    // sheet covering the map the user is tapping on.
    val fractionState = rememberSaveable(key) { mutableStateOf(0f) }
    // Keyed on the state object: it is a new one per key, and the card itself is not keyed on it.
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
    val scope = rememberCoroutineScope()
    val settleJob = remember { arrayOfNulls<Job>(1) }
    // How far a collapsed card has been dragged down on its way to being dismissed; 0 when not
    // dragging. Per key, like the fraction, so a new country never starts displaced. The card
    // composes afresh after its exit animation, so a re-tap of the same country starts at 0 too.
    val dismissOffset = remember(key) { mutableFloatStateOf(0f) }
    val dismissJob = remember { arrayOfNulls<Job>(1) }
    val dismissThresholdPx = with(density) { (collapsedMax * SHEET_DISMISS_FRACTION).toPx() }
    val offScreenPx = with(density) { screenHeightDp.dp.toPx() }
    val cardLeftPx = with(density) { collapsedMax.toPx() }
    // A settle belongs to the key it started on: never let one write the next one's state.
    DisposableEffect(key) { onDispose { settleJob[0]?.cancel(); dismissJob[0]?.cancel() } }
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
    BackHandler(enabled = backCollapses && expanded) { settleTo(0f, 0f) }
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
            .background(background),
    ) {
        SheetLayout(
            fraction = { fractionState.value },
            collapsedMax = collapsedMax,
            expandedMax = expandedMax,
            onTravel = { travelHolder[0] = it },
            header = header,
            collapsed = { body(false, !expanded) },
            expanded = { body(true, expanded) },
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
                    .background(handleColor, CircleShape),
            )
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
