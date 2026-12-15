package com.riedel.beyondborders.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.AppContainer
import com.riedel.beyondborders.BeyondBordersApp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.info.CountryInfoRepository
import com.riedel.beyondborders.data.visa.VisaRegistry
import com.riedel.beyondborders.ui.oldestVisaAsOf
import com.riedel.beyondborders.ui.passport.asOfDate
import com.riedel.beyondborders.ui.passport.formatAdvisoryDate
import java.time.LocalDate

/**
 * What the app's answers run on: one row per dataset with its date, age, source, whether the bundled or an
 * over-the-air copy is in use, a status and what the app does once the data is old. Everything it reads is
 * already on the phone, so it works offline. The classification is [dataStatusOf]; this only draws it.
 */
@Composable
internal fun DataStatusDialog(container: AppContainer, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val rows by produceState<List<DatasetStatusRow>?>(null, container) {
        value = loadDataStatusRows(context, container, LocalDate.now())
    }
    val today = LocalDate.now()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.data_status_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.data_status_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                rows?.forEach { row ->
                    HorizontalDivider()
                    DataStatusRowView(row, today)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_licences_close)) } },
    )
}

@Composable
private fun DataStatusRowView(row: DatasetStatusRow, today: LocalDate) {
    val locale = LocalConfiguration.current.locales[0]
    val name = stringResource(nameRes(row.kind))
    val statusText = stringResource(statusRes(row.status))
    val asOfText = row.asOf?.let { stringResource(R.string.data_status_asof, formatAdvisoryDate(it, locale)) }
        ?: stringResource(R.string.data_status_asof_unknown)
    val ageText = row.asOf?.let { ageText(dataAge(it, today)) }
    val origin = stringResource(if (row.downloaded) R.string.data_status_origin_downloaded else R.string.data_status_origin_bundled)
    val source = stringResource(sourceRes(row.kind))
    val whenOld = whenOldText(row.kind)
    val dateLine = listOfNotNull(asOfText, ageText).joinToString(", ")
    // One sentence per row for TalkBack; the visible texts below are cleared so nothing is read twice.
    val spoken = listOfNotNull(name, statusText, dateLine, origin, source, whenOld).joinToString(". ")
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
        // Icon and word together: the status is never carried by colour alone.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(statusIcon(row.status), contentDescription = null, modifier = Modifier.size(18.dp))
            Text(statusText, style = MaterialTheme.typography.labelLarge)
        }
        Text(dateLine, style = MaterialTheme.typography.bodyMedium)
        Text(origin, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(whenOld, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun ageText(age: DataAge): String = when (age.unit) {
    AgeUnit.TODAY -> stringResource(R.string.data_status_age_today)
    AgeUnit.DAYS -> pluralStringResource(R.plurals.data_status_age_days, age.count, age.count)
    AgeUnit.WEEKS -> pluralStringResource(R.plurals.data_status_age_weeks, age.count, age.count)
    AgeUnit.MONTHS -> pluralStringResource(R.plurals.data_status_age_months, age.count, age.count)
    AgeUnit.YEARS -> pluralStringResource(R.plurals.data_status_age_years, age.count, age.count)
}

/** The numbers come from the same constants the sheet uses, so the sentence cannot drift from the rule. */
@Composable
private fun whenOldText(kind: DatasetKind): String = when (kind) {
    DatasetKind.VISA -> stringResource(R.string.data_status_old_visa, VISA_LIMITS.first, VISA_LIMITS.second)
    DatasetKind.ADVISORY -> stringResource(R.string.data_status_old_advisory, ADVISORY_LIMITS.first, ADVISORY_LIMITS.second)
    DatasetKind.ENTRY -> stringResource(R.string.data_status_old_entry, ENTRY_LIMIT_DAYS)
    DatasetKind.VACCINES -> stringResource(R.string.data_status_old_vaccines, VACCINE_LIMIT_DAYS)
    DatasetKind.FACTS -> stringResource(R.string.data_status_old_facts, FACT_LIMIT_MONTHS)
    DatasetKind.CLIMATE -> stringResource(R.string.data_status_old_climate)
}

private fun nameRes(kind: DatasetKind) = when (kind) {
    DatasetKind.VISA -> R.string.data_status_name_visa
    DatasetKind.ADVISORY -> R.string.data_status_name_advisory
    DatasetKind.ENTRY -> R.string.data_status_name_entry
    DatasetKind.VACCINES -> R.string.data_status_name_vaccines
    DatasetKind.FACTS -> R.string.data_status_name_facts
    DatasetKind.CLIMATE -> R.string.data_status_name_climate
}

private fun sourceRes(kind: DatasetKind) = when (kind) {
    DatasetKind.VISA -> R.string.data_status_source_visa
    DatasetKind.ADVISORY -> R.string.data_status_source_advisory
    DatasetKind.ENTRY -> R.string.data_status_source_entry
    DatasetKind.VACCINES -> R.string.data_status_source_vaccines
    DatasetKind.FACTS -> R.string.data_status_source_facts
    DatasetKind.CLIMATE -> R.string.data_status_source_climate
}

private fun statusRes(status: DataStatus) = when (status) {
    DataStatus.CURRENT -> R.string.data_status_current
    DataStatus.GETTING_OLD -> R.string.data_status_getting_old
    DataStatus.OUT_OF_DATE -> R.string.data_status_out_of_date
    DataStatus.UNKNOWN -> R.string.data_status_unknown
    DataStatus.NO_LIMIT -> R.string.data_status_no_limit
}

private fun statusIcon(status: DataStatus) = when (status) {
    DataStatus.CURRENT, DataStatus.NO_LIMIT -> Icons.Filled.Check
    DataStatus.GETTING_OLD -> Icons.Filled.Warning
    DataStatus.OUT_OF_DATE -> Icons.Filled.Close
    DataStatus.UNKNOWN -> Icons.Outlined.Info
}

/**
 * Reads what is in use right now: the reference files and the advisory feed through their repositories (so a
 * downloaded copy that lost to the bundled one is reported as bundled), and the visa dataset of every passport the
 * user has set (the oldest date, as every visa surface shows; the default passport when none is set).
 */
private suspend fun loadDataStatusRows(context: android.content.Context, container: AppContainer, today: LocalDate): List<DatasetStatusRow> {
    val origins = runCatching { CountryInfoRepository.shared(context).datasetOrigins() }.getOrDefault(emptyMap())
    fun info(id: String, kind: DatasetKind) =
        datasetStatusRow(kind, parseDataDay(origins[id]?.day), origins[id]?.downloaded == true, today)

    val advisoryData = runCatching { container.advisory.current() }.getOrNull()
    val advisoryDownloaded = runCatching { container.advisory.downloadedInUse() }.getOrDefault(false)

    val settings = container.settings
    val passports = listOfNotNull(settings.nationality.value, settings.secondNationality.value, settings.partnerNationality.value)
        .distinct().ifEmpty { listOf(VisaRegistry.DEFAULT_PASSPORT) }
    val registries = passports.mapNotNull { runCatching { container.visa.registry(it) }.getOrNull() }
    val visaDownloaded = registries.any { active ->
        runCatching { VisaRegistry.load(context.assets, active.passport).asOf != active.asOf }.getOrDefault(false)
    }

    return listOf(
        datasetStatusRow(DatasetKind.VISA, parseDataDay(oldestVisaAsOf(registries.map { it.asOf })), visaDownloaded, today),
        datasetStatusRow(DatasetKind.ADVISORY, advisoryData?.let(::asOfDate), advisoryDownloaded, today),
        info("entry", DatasetKind.ENTRY),
        info("vaccines", DatasetKind.VACCINES),
        info("facts", DatasetKind.FACTS),
        info("climate", DatasetKind.CLIMATE),
    )
}
