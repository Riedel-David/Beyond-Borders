package com.riedel.beyondborders.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.info.ClimateRegion
import com.riedel.beyondborders.data.info.regionLabel
import com.riedel.beyondborders.data.info.RegionRow
import com.riedel.beyondborders.data.info.filterRegionRows
import com.riedel.beyondborders.data.info.foldForSearch
import com.riedel.beyondborders.data.info.regionRows

/**
 * The field above the weather bars and the searchable dialog behind it. [selected] is null for
 * "Whole country". Everything here is driven by what the caller passes in; nothing is gated on a measured size.
 */
@Composable
internal fun RegionPicker(regions: List<ClimateRegion>, selected: ClimateRegion?, onSelect: (String?) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val rows = remember(regions, locale) { regionRows(regions, locale) }
    var open by remember { mutableStateOf(false) }
    val whole = stringResource(R.string.sheet_region_whole)
    val current = selected?.let { regionLabel(it, locale) } ?: whole
    val label = stringResource(R.string.sheet_region_label)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.DropdownList) { open = true },
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(current, style = MaterialTheme.typography.bodyLarge)
            }
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
        }
    }
    if (open) {
        RegionDialog(rows, selected?.id, whole, onDismiss = { open = false }) { id ->
            open = false
            onSelect(id)
        }
    }
}

@Composable
private fun RegionDialog(rows: List<RegionRow>, selectedId: String?, whole: String, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(rows, query) { filterRegionRows(rows, query) }
    val showWhole = remember(query, whole) { query.isBlank() || foldForSearch(whole).contains(foldForSearch(query)) }
    val focus = remember { FocusRequester() }
    // The dialog opens straight into typing, which also puts the screen reader's focus on the search field.
    LaunchedEffect(Unit) { focus.requestFocus() }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), tonalElevation = 6.dp, modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f)) {
            Column(Modifier.padding(top = 8.dp)) {
                Row(Modifier.padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.sheet_region_dialog_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.sheet_region_close))
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.sheet_region_search)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(focus),
                )
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    if (showWhole) {
                        item(key = "") { RegionItem(whole, null, selectedId == null) { onPick(null) } }
                    }
                    items(filtered, key = { it.id }) { r ->
                        RegionItem(r.label, r.secondary, r.id == selectedId) { onPick(r.id) }
                    }
                    if (filtered.isEmpty() && !showWhole) {
                        item(key = "none") {
                            Text(
                                stringResource(R.string.sheet_region_none),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One row, at least 48dp tall; [selectable] makes the screen reader announce which one is chosen. */
@Composable
private fun RegionItem(label: String, secondary: String?, chosen: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (secondary != null) {
                Text(secondary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (chosen) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}
