package com.riedel.beyondborders.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.settings.VaccineId

/** The collapsible header: title and count on the left, a caret on the right, one 48dp+ target. */
@Composable
internal fun VaccineHeader(title: String, summary: String?, expanded: Boolean, onToggle: () -> Unit) {
    val stateText = stringResource(if (expanded) R.string.vaccines_state_expanded else R.string.vaccines_state_collapsed)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = null, role = Role.Button, onClick = onToggle)
            .semantics(mergeDescendants = true) { stateDescription = stateText }
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            modifier = Modifier.rotate(if (expanded) 180f else 0f),
        )
    }
}

/** One "I have this" row; the whole row toggles, the checkbox inside is display only. */
@Composable
internal fun VaccineRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}

internal fun vaccineLabelRes(id: VaccineId): Int = when (id) {
    VaccineId.HEPATITIS_A -> R.string.vaccine_hepatitis_a
    VaccineId.HEPATITIS_B -> R.string.vaccine_hepatitis_b
    VaccineId.TYPHOID -> R.string.vaccine_typhoid
    VaccineId.YELLOW_FEVER -> R.string.vaccine_yellow_fever
    VaccineId.RABIES -> R.string.vaccine_rabies
    VaccineId.JAPANESE_ENCEPHALITIS -> R.string.vaccine_japanese_encephalitis
    VaccineId.TICK_BORNE_ENCEPHALITIS -> R.string.vaccine_tick_borne_encephalitis
    VaccineId.MENINGOCOCCAL -> R.string.vaccine_meningococcal
    VaccineId.CHOLERA -> R.string.vaccine_cholera
    VaccineId.DENGUE -> R.string.vaccine_dengue
    VaccineId.CHIKUNGUNYA -> R.string.vaccine_chikungunya
    VaccineId.POLIO -> R.string.vaccine_polio
    VaccineId.TUBERCULOSIS -> R.string.vaccine_tuberculosis
    VaccineId.MMR -> R.string.vaccine_mmr
    VaccineId.TETANUS_DIPHTHERIA_PERTUSSIS -> R.string.vaccine_tdap
    VaccineId.COVID_19 -> R.string.vaccine_covid_19
    VaccineId.INFLUENZA -> R.string.vaccine_influenza
}
