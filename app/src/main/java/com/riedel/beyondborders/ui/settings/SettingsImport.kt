package com.riedel.beyondborders.ui.settings

import android.icu.text.ListFormatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.riedel.beyondborders.R
import com.riedel.beyondborders.data.backup.BackupMerge
import com.riedel.beyondborders.ui.UiText
import com.riedel.beyondborders.ui.asString

/**
 * The import confirmation's counts, as three label/value rows rather than one
 * sentence: same numbers, same source ([plan]), but a row scans where a sentence
 * has to be read start to end.
 */
@Composable
internal fun ImportPreviewSummary(plan: BackupMerge.Plan, sampleNames: List<String>) {
    Column {
        PreviewCountRow(stringResource(R.string.settings_preview_added), plan.added)
        PreviewCountRow(stringResource(R.string.settings_preview_updated), plan.updated)
        // "Skipped" here is [plan.unchanged]: entries the file also has, but not
        // newer than what is already on this phone — the plan is built against
        // the rows as they stand right now, so this is also why a "nothing to
        // change" import can still happen.
        PreviewCountRow(stringResource(R.string.settings_preview_skipped), plan.unchanged)
        importPreviewSampleLine(plan, sampleNames)?.let { sample ->
            Text(
                sample.asString(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        importPreviewCaveat(plan).takeIf { it.isNotEmpty() }?.let { issues ->
            Text(
                caveatSentence(issues),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

@Composable
private fun PreviewCountRow(label: String, value: Int) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            value.toString(),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * Which places the added/updated counts actually mean, since a count alone does
 * not say *which* rows would be overwritten — the one thing worth knowing before
 * confirming an import. [sampleNames] is already capped and resolved to names by
 * the view model; this only decides whether there is a "and N more" tail.
 */
internal fun importPreviewSampleLine(plan: BackupMerge.Plan, sampleNames: List<String>): UiText? {
    val changed = plan.added + plan.updated
    if (changed == 0 || sampleNames.isEmpty()) return null
    val more = changed - sampleNames.size
    val names = sampleNames.joinToString(", ")
    return if (more > 0) {
        UiText.Res(R.string.settings_preview_sample_more, names, more)
    } else {
        UiText.Res(R.string.settings_preview_sample, names)
    }
}

/**
 * The nuances [ImportPreviewSummary]'s three rows cannot carry: unrecognised place
 * codes, statuses this build does not know, or rows that could not be read at all.
 * Rare in practice — a file from this app's own export never has any of them — but
 * dropping them silently would hide the reason a file did not import in full.
 *
 * Returns the individual issues, not one sentence: [caveatSentence] joins them, so
 * the join happens where the language is known.
 */
internal fun importPreviewCaveat(plan: BackupMerge.Plan): List<UiText> = buildList {
    val codes = plan.unknownCodes.size
    if (codes > 0) add(UiText.Plural(R.plurals.settings_caveat_codes, codes, codes))
    val statuses = plan.unknownStatuses.size
    if (statuses > 0) add(UiText.Plural(R.plurals.settings_caveat_statuses, statuses, statuses))
    val rows = plan.unreadableRows
    if (rows > 0) add(UiText.Plural(R.plurals.settings_caveat_unreadable, rows, rows))
}

@Composable
private fun caveatSentence(issues: List<UiText>): String {
    // The locale's own list wording ("A, B and C" / "A, B und C"); every issue starts with a
    // count, so there is no first letter to capitalise.
    val locale = LocalConfiguration.current.locales[0]
    val joined = ListFormatter.getInstance(locale).format(issues.map { it.asString() })
    return stringResource(R.string.settings_preview_caveat, joined)
}
