package com.riedel.beyondborders.ui.passport

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.settings.MapSlot
import com.riedel.beyondborders.ui.theme.LocalMapPalette

/** The three statuses a Passport row's options offer. */
internal enum class StatusAction { BEEN, LIVED, WANT }

/** The status an entry sets. */
internal fun StatusAction.status(): PlaceStatus = when (this) {
    StatusAction.BEEN -> PlaceStatus.VISITED
    StatusAction.LIVED -> PlaceStatus.LIVED
    StatusAction.WANT -> PlaceStatus.WISHLIST
}

/**
 * The status to write for [action] on a row currently showing [current]. Absolute, never
 * relative to what is stored: picking the marked entry again writes NONE (that is the only
 * way to clear), anything else writes exactly that entry's status. Only the row's own
 * status changes.
 */
internal fun statusTargetFor(action: StatusAction, current: PlaceStatus): PlaceStatus =
    if (action.status() == current) PlaceStatus.NONE else action.status()

/** Whether [action]'s entry is the row's current status (highlighted). */
internal fun isCurrent(action: StatusAction, current: PlaceStatus): Boolean = action.status() == current

/** Chip text for a status; null for NONE, which shows a "+" instead. */
@StringRes
internal fun statusLabelRes(status: PlaceStatus): Int? = when (status) {
    PlaceStatus.VISITED -> R.string.passport_chip_been
    PlaceStatus.LIVED -> R.string.passport_chip_lived
    PlaceStatus.WISHLIST -> R.string.passport_chip_want
    PlaceStatus.NONE -> null
}

/** Which user-chosen map hue colours the chip; null for NONE (muted). */
internal fun statusSlot(status: PlaceStatus): MapSlot? = when (status) {
    PlaceStatus.VISITED -> MapSlot.VISITED
    PlaceStatus.LIVED -> MapSlot.LIVED
    PlaceStatus.WISHLIST -> MapSlot.WISHLIST
    PlaceStatus.NONE -> null
}

/**
 * Label colour for a chip filled with [fillArgb]: black or white, whichever contrasts more.
 * Pure black rather than the theme's near-black because teal at 0xFF0F8A7E only reaches
 * 4.38:1 against near-black, under the 4.5:1 AA line.
 */
internal fun textColorForFill(fillArgb: Int): Int {
    val black = 0xFF000000.toInt()
    val white = 0xFFFFFFFF.toInt()
    return if (contrastRatio(fillArgb, black) >= contrastRatio(fillArgb, white)) black else white
}

@StringRes
private fun actionLabelRes(action: StatusAction): Int = when (action) {
    StatusAction.BEEN -> R.string.passport_chip_been
    StatusAction.LIVED -> R.string.passport_chip_lived
    StatusAction.WANT -> R.string.passport_chip_want
}

/** Fixed-size flag tile; a neutral tile when the code has no flag file or it is still decoding. */
@Composable
internal fun FlagThumb(code: String, modifier: Modifier = Modifier) {
    val thumb = rememberFlagThumb(code, 40, 28)
    Box(
        modifier
            .size(width = 40.dp, height = 28.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(width = 40.dp, height = 28.dp),
            )
        }
    }
}

/**
 * Width the three options need side by side, measured with the real labels (bold, the widest
 * state) so a longer language or a larger font moves the row to the stacked layout instead of
 * squeezing the name. Mirrors the chip's own padding, minimum size and 4 dp gaps.
 */
@Composable
internal fun statusGroupWidth(): androidx.compose.ui.unit.Dp {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
    val labels = StatusAction.entries.map { stringResource(actionLabelRes(it)) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    return remember(labels, style, density) {
        val chips = labels.sumOf { label ->
            val textPx = measurer.measure(label, style, maxLines = 1, softWrap = false).size.width
            maxOf(48f, with(density) { textPx.toDp().value + 20f }).toDouble()
        }
        (chips + 4.0 * (labels.size - 1)).toFloat().dp
    }
}

/**
 * The row's three status options, always visible: one tap on Been / Lived / Want sets it, and
 * tapping the marked one clears it (see [statusTargetFor]), so no menu is needed. Each option is
 * its own 48 dp radio-style target with a click label naming the row's place ("Mark X as been" /
 * "Clear status of X"); the selected state is announced by the radio semantics.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StatusChipGroup(
    status: PlaceStatus,
    placeName: String,
    onAction: (StatusAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMapPalette.current
    val clear = stringResource(R.string.passport_clear_status, placeName)
    // A FlowRow, not a Row: at 1.3x font on a 360 dp phone the longer labels (de, ru, es) do not
    // fit side by side, and wrapping to a second line keeps all three reachable.
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (action in StatusAction.entries) {
            val current = isCurrent(action, status)
            val fill: Color? = if (current) when (statusSlot(action.status())) {
                MapSlot.VISITED -> palette.visited
                MapSlot.LIVED -> palette.lived
                MapSlot.WISHLIST -> palette.wishlist
                null -> null
            } else null
            val mark = stringResource(markLabelRes(action), placeName)
            val named = stringResource(R.string.passport_status_chip_desc, placeName, stringResource(actionLabelRes(action)))
            val shape = RoundedCornerShape(16.dp)
            Box(
                Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(
                        role = Role.RadioButton,
                        onClickLabel = if (current) clear else mark,
                        onClick = { onAction(action) },
                    )
                    .semantics { selected = current; contentDescription = named },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .defaultMinSize(minWidth = 44.dp, minHeight = 32.dp)
                        .clip(shape)
                        .background(fill ?: Color.Transparent)
                        .then(if (fill == null) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape) else Modifier)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(actionLabelRes(action)),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (current) FontWeight.Bold else null,
                        color = if (fill != null) Color(textColorForFill(fill.toArgb())) else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
            }
        }
    }
}

@StringRes
private fun markLabelRes(action: StatusAction): Int = when (action) {
    StatusAction.BEEN -> R.string.passport_mark_been
    StatusAction.LIVED -> R.string.passport_mark_lived
    StatusAction.WANT -> R.string.passport_mark_want
}
