package com.riedel.beyondborders.ui.passport

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.ui.Motion
import com.riedel.beyondborders.ui.places.VisaRow
import kotlinx.coroutines.delay
import com.riedel.beyondborders.ui.places.Grouping
import com.riedel.beyondborders.ui.places.PlaceRow
import com.riedel.beyondborders.ui.places.PassportMode
import com.riedel.beyondborders.ui.places.sectionHeader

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
internal fun AzRail(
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
