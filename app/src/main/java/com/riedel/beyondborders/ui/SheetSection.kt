package com.riedel.beyondborders.ui

import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
 * One block of the expanded country sheet: a heading with its one-line answer, the content, and
 * a single source line for the as-of date and the "check the official source" wording that used
 * to be repeated under every block.
 *
 * TalkBack gets the title and summary as one heading stop and the age note plus source line as
 * one stop; the content slot keeps its own semantics (it holds links). A size change animates,
 * so a block that arrives late eases the sheet's height rather than snapping it, and [loadingHeight]
 * holds its place until then. Nothing here is gated on a measured value.
 */
@Composable
internal fun SheetSection(
    title: String,
    state: SheetState,
    modifier: Modifier = Modifier,
    summary: String? = null,
    sourceLine: String? = null,
    loadingHeight: Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().padding(top = 8.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(Modifier.semantics(mergeDescendants = true) { heading() }) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
            if (summary != null) {
                Text(summary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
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
            SheetState.Available, is SheetState.Stale -> {
                content()
                val note = (state as? SheetState.Stale)?.note?.let { stringResource(it) }
                if (note != null || sourceLine != null) {
                    // Newlines inside one Text keep it a single TalkBack stop.
                    Text(
                        listOfNotNull(sourceLine, note).joinToString("\n"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}
