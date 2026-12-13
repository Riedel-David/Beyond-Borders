package com.riedel.beyondborders.ui.passport

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.ui.ExpandChevron
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.asString
import com.riedel.beyondborders.data.place.PlaceStatus
import com.riedel.beyondborders.ui.places.Grouping
import com.riedel.beyondborders.ui.places.PlaceRow
import com.riedel.beyondborders.ui.places.TravelStats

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
internal fun SectionHeader(text: String, collapsed: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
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
internal fun PlaceListRow(row: PlaceRow, onSet: (PlaceStatus) -> Unit, modifier: Modifier = Modifier) {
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
internal fun InfoCard(
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    // The card with body text is the first-run card ("start by marking a few places");
    // the passport prompt has none and stays compact.
    illustrated: Boolean = body != null,
    action: @Composable () -> Unit,
) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            if (illustrated) {
                FirstRunIllustration(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp))
            }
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
internal fun EmptyPlacesState(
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
internal fun StatsCard(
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
