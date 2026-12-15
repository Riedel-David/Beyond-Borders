package com.riedel.beyondborders.ui

import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R

/**
 * Where one block of the country sheet stands. A block never renders as nothing: a missing one
 * says why, because "still loading", "could not be read" and "nothing to show" would otherwise
 * look identical, which is how the advisory block used to behave.
 */
internal sealed interface SheetState {
    /** Not read yet; the block keeps its place with reserved height so the sheet does not jump when it arrives. */
    data object Loading : SheetState

    data object Available : SheetState

    /** Nothing to show, and [reason] says why in one line; the content slot is skipped. */
    data class Unavailable(@StringRes val reason: Int) : SheetState

    /** Shown, but old: the content stays and [note] follows it. Softens, never hides. */
    data class Stale(@StringRes val note: Int) : SheetState
}

/**
 * The one mapping from a data age to what the sheet says about it. Callers name the wording for
 * their own data; [unknown] is null where an undated source is not worth a note.
 */
internal fun sheetStateFor(
    freshness: Freshness,
    @StringRes outdated: Int,
    @StringRes veryOutdated: Int,
    @StringRes unknown: Int? = null,
): SheetState = when (freshness) {
    Freshness.FRESH -> SheetState.Available
    Freshness.OUTDATED -> SheetState.Stale(outdated)
    Freshness.VERY_OUTDATED -> SheetState.Stale(veryOutdated)
    Freshness.UNKNOWN -> unknown?.let { SheetState.Stale(it) } ?: SheetState.Available
}

/**
 * A section the user can fold away. [collapsed] is held by the caller (for vaccinations a setting
 * shared by every screen that shows them), so the section itself keeps no state. Folded, only the
 * title and the toggle remain; the summary, the content and the stale note come back on unfolding.
 */
internal class SheetFold(
    val collapsed: Boolean,
    @StringRes val showLabel: Int,
    @StringRes val hideLabel: Int,
    @StringRes val expandedState: Int,
    @StringRes val collapsedState: Int,
    val onToggle: () -> Unit,
)

/** The chevron-and-label row that folds a section; its state is spoken, not just drawn. Fixed 48 dp, nothing measured. */
@Composable
internal fun SectionToggle(
    expanded: Boolean,
    @StringRes showLabel: Int,
    @StringRes hideLabel: Int,
    @StringRes expandedState: Int,
    @StringRes collapsedState: Int,
    onToggle: () -> Unit,
) {
    val label = stringResource(if (expanded) hideLabel else showLabel)
    val state = stringResource(if (expanded) expandedState else collapsedState)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = SECTION_TOGGLE_HEIGHT)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = state },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        Icon(
            Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.graphicsLayer { rotationZ = if (expanded) 180f else 0f },
        )
    }
}

internal val SECTION_TOGGLE_HEIGHT = 48.dp

/**
 * Whether the sections below sit on a neutral panel. The country sheet turns it on for its stack,
 * so every section there is panelled without each call site saying so; the same sections shown
 * elsewhere (the passport list's advisory) keep their plain look.
 */
internal val LocalSheetPanel = compositionLocalOf { false }

/**
 * Behind each panel: near-black with a hint of the flag showing through at the rim of its alpha.
 * Dark enough that the fixed badge palettes (advisoryPalette, vaccineChipColors) are judged against
 * this and not against whatever colour the flag is: a red pill on a red flag has no edge, on this it does.
 */
internal val SHEET_PANEL_COLOR = Color(0xD912161B)

/** The gap between two panels, and the panel's own padding. */
private val SHEET_PANEL_GAP = 12.dp

/**
 * One block of the expanded country sheet: a heading with its one-line answer, the content, and
 * the stale note when the data is old. The "check the official source" wording and the as-of dates
 * live once in the sheet's footer rather than under every block.
 *
 * On the country sheet ([LocalSheetPanel]) the block is a rounded panel, so where one ends and the
 * next starts is clear and the badges inside are read against the panel, not the flag. TalkBack gets
 * the title and summary as one heading stop and the age note as one stop; the content slot keeps its
 * own semantics (it holds links). A size change animates, so a block that arrives late eases the
 * sheet's height rather than snapping it, and [loadingHeight] holds its place until then. Nothing
 * here is gated on a measured value.
 */
@Composable
internal fun SheetSection(
    title: String,
    state: SheetState,
    modifier: Modifier = Modifier,
    summary: String? = null,
    loadingHeight: Dp = 0.dp,
    fold: SheetFold? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val panel = LocalSheetPanel.current
    val frame = if (panel) {
        Modifier
            .padding(top = SHEET_PANEL_GAP)
            .clip(RoundedCornerShape(12.dp))
            .background(SHEET_PANEL_COLOR)
            .padding(SHEET_PANEL_GAP)
    } else Modifier.padding(top = 8.dp)
    Column(
        modifier.fillMaxWidth().then(frame).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(Modifier.semantics(mergeDescendants = true) { heading() }) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
            if (summary != null && fold?.collapsed != true) {
                Text(summary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
        }
        if (fold != null && (state is SheetState.Available || state is SheetState.Stale)) {
            SectionToggle(!fold.collapsed, fold.showLabel, fold.hideLabel, fold.expandedState, fold.collapsedState, fold.onToggle)
        }
        when (state) {
            SheetState.Loading -> Text(
                stringResource(R.string.sheet_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.heightIn(min = loadingHeight),
            )
            is SheetState.Unavailable -> Text(
                stringResource(state.reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SheetState.Available, is SheetState.Stale -> if (fold?.collapsed != true) {
                content()
                val note = (state as? SheetState.Stale)?.note?.let { stringResource(it) }
                if (note != null) {
                    Text(
                        note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}
