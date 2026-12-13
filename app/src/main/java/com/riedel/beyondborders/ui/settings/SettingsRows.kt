package com.riedel.beyondborders.ui.settings

import com.riedel.beyondborders.ui.NavRow
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.settings.MapBase
import com.riedel.beyondborders.settings.MapHue
import com.riedel.beyondborders.ui.theme.LocalIsDarkTheme
import java.time.LocalDate

/** One of the four top-level headings (Me, Look, Data, About) the cards beneath it belong to. */
@Composable
internal fun GroupHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 20.dp, bottom = 2.dp).semantics { heading() },
    )
}

@Composable
internal fun Section(
    title: String,
    detail: String?,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    border: BorderStroke? = null,
    showTitle: Boolean = true,
    content: @Composable () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = border,
    ) {
        Column(Modifier.padding(16.dp)) {
            if (showTitle) Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = titleColor,
            )
            if (!showTitle) {
                // the caller draws its own header
            } else if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
                )
            } else {
                Spacer(Modifier.height(10.dp))
            }
            content()
        }
    }
}

/**
 * A one-line picker: the current choice with a caret, the rest in a menu. For options
 * whose labels can run long (German at a large font scale) where a segmented row
 * would wrap onto two lines.
 */
@Composable
private fun <T> DropdownRow(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        ) {
            Text(label(selected), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    onClick = {
                        open = false
                        if (option != selected) onSelect(option)
                    },
                )
            }
        }
    }
}

/**
 * One status and the colours it can take.
 *
 * The label sits above the swatches rather than beside them so that all six get the
 * card's full width and a 44 dp touch target each. Beside the label they would be
 * 28 dp — small enough to mis-tap, which on a swapping control means undoing
 * someone else's colour by accident.
 */
@Composable
internal fun HueRow(label: String, selected: MapHue, onSelect: (MapHue) -> Unit) {
    // Read here rather than passed in: the swatch has to show what the map will
    // actually look like right now, and each hue is a light/dark pair.
    val dark = LocalIsDarkTheme.current
    Column(Modifier.padding(bottom = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            MapHue.entries.forEach { hue ->
                Swatch(
                    color = Color(hue.argb(dark)),
                    isSelected = hue == selected,
                    name = stringResource(R.string.settings_swatch_description, label, stringResource(hue.displayName)),
                    onClick = { onSelect(hue) },
                )
            }
        }
    }
}

/**
 * The three background choices, each shown as its own ocean/land pair rather than
 * one dot, since a single colour could not stand in for two.
 */
@Composable
internal fun BaseRow(selected: MapBase, onSelect: (MapBase) -> Unit) {
    val dark = LocalIsDarkTheme.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        MapBase.entries.forEach { base ->
            BaseSwatch(
                ocean = Color(base.oceanArgb(dark)),
                land = Color(base.landArgb(dark)),
                isSelected = base == selected,
                name = stringResource(base.displayName),
                onClick = { onSelect(base) },
            )
        }
    }
}

@Composable
private fun BaseSwatch(ocean: Color, land: Color, isSelected: Boolean, name: String, onClick: () -> Unit) {
    Column(
        Modifier
            .selectable(selected = isSelected, onClick = onClick)
            .semantics { contentDescription = name }
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(44.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isSelected) {
                Box(
                    Modifier
                        .size(40.dp)
                        .border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                )
            }
            Row(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            ) {
                Box(Modifier.weight(1f).fillMaxSize().background(ocean))
                Box(Modifier.weight(1f).fillMaxSize().background(land))
            }
        }
        Text(
            name,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/**
 * Display names, kept here with the other user-facing strings rather than on the
 * enum, for the same reason as [MapHue.displayName].
 */
private val MapBase.displayName: Int
    @StringRes get() = when (this) {
        MapBase.DEFAULT -> R.string.settings_base_default
        MapBase.SLATE -> R.string.settings_base_slate
        MapBase.SAND -> R.string.settings_base_sand
    }

@Composable
private fun Swatch(color: Color, isSelected: Boolean, name: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            // selectable rather than clickable: it announces the swatch as a radio
            // button and carries the selected state, which a colour alone cannot.
            .selectable(selected = isSelected, onClick = onClick)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        // A ring around the dot rather than a tick inside it: a tick needs a colour
        // of its own, and there is no single one that stays legible on all six.
        if (isSelected) {
            Box(
                Modifier
                    .size(36.dp)
                    .border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
            )
        }
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(color)
                // A hairline so the palest swatch still has an edge on a pale card.
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
        )
    }
}

/**
 * Display names, kept here with the other user-facing strings rather than on the
 * enum, which stays a data type the settings layer can persist without knowing
 * anything about words on a screen.
 */
private val MapHue.displayName: Int
    @StringRes get() = when (this) {
        MapHue.AZURE -> R.string.settings_hue_azure
        MapHue.TEAL -> R.string.settings_hue_teal
        MapHue.GREEN -> R.string.settings_hue_green
        MapHue.ROSE -> R.string.settings_hue_rose
        MapHue.VIOLET -> R.string.settings_hue_violet
        MapHue.AMBER -> R.string.settings_hue_amber
    }

/**
 * One passport's expiry line: the date with its status word (All good, Watch out, Renew) coloured
 * as on the Passport tab, or "Not set". Opens a Material 3 date picker, which is drawn locally and
 * works in airplane mode. The picker's timestamps are UTC midnight, so they are converted in UTC
 * (see [toPickerMillis]) to get the date the user tapped.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ExpiryRow(passportName: String, date: LocalDate?, today: LocalDate, onPick: (LocalDate?) -> Unit) {
    var showPicker by remember { mutableStateOf(false) }
    val value = if (date == null) {
        stringResource(R.string.settings_expiry_unset)
    } else {
        formatExpiryDate(date, LocalConfiguration.current.locales[0])
    }
    val status = date?.let { expiryStatus(it, today) }
    NavRow(
        title = passportName,
        value = value,
        status = status?.let {
            stringResource(
                when (it) {
                    ExpiryStatus.GOOD -> R.string.settings_expiry_good
                    ExpiryStatus.WATCH -> R.string.settings_expiry_watch
                    ExpiryStatus.RENEW -> R.string.settings_expiry_renew
                },
            )
        },
        statusColor = when (status) {
            ExpiryStatus.RENEW -> MaterialTheme.colorScheme.error
            ExpiryStatus.WATCH -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        onClick = { showPicker = true },
    )
    if (showPicker) {
        // Keyed on nothing: the state is created when the dialog opens, from the saved date. With
        // none saved nothing is selected, so OK stays disabled until the user actually picks.
        val state = rememberDatePickerState(initialSelectedDateMillis = date?.let(::toPickerMillis))
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedDateMillis != null,
                    onClick = {
                        state.selectedDateMillis?.let {
                            onPick(fromPickerMillis(it))
                        }
                        showPicker = false
                    },
                ) { Text(stringResource(R.string.info_button_ok)) }
            },
            dismissButton = {
                Row {
                    if (date != null) {
                        TextButton(onClick = {
                            onPick(null)
                            showPicker = false
                        }) { Text(stringResource(R.string.settings_expiry_clear)) }
                    }
                    TextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.settings_cancel)) }
                }
            },
        ) { DatePicker(state = state) }
    }
}
